package com.grapsee.contacts

import org.junit.Assert.*
import org.junit.Test

class DirectoryTest {
    val one =
        Contact(
            id = "0001",
            name = "  Élodie  Ray  ",
            organization = "Paper Lab",
            phone = "+1 (202) 555-0142",
            email = "editor+one@example.invalid",
            note = "Synthetic test only.",
        )
    val two = Contact(id = "0002", name = "তারা", organization = "Archive", favorite = true)

    @Test
    fun createEditRemove() {
        val saved = Directory.put(emptyList(), one)
        assertEquals("Élodie  Ray", saved.single().name)
        val updated = Directory.put(saved, one.copy(name = "Rowan"))
        assertEquals(1, updated.size)
        assertEquals("Rowan", updated.single().name)
        assertTrue(Directory.remove(updated, one.id).isEmpty())
    }

    @Test
    fun duplicateNamesDoNotOverwrite() {
        assertEquals(2, Directory.put(listOf(one), one.copy(id = "0003")).size)
    }

    @Test
    fun searchAcrossNamesAndOrganization() {
        val list = listOf(one, two)
        assertEquals(one, Directory.visible(list, "ELODIE").single())
        assertEquals(two, Directory.visible(list, "archive").single())
        assertEquals(one, Directory.visible(list, "+1 202").single())
        assertEquals(two, Directory.visible(list, "তারা").single())
    }

    @Test
    fun findsPhoneAcrossDecimalDigitScripts() {
        val localized = two.copy(phone = "+১ (২০২) ৫৫৫-০১৪২")
        for (query in listOf("5550142", "৫৫৫০১৪২", "٥٥٥٠١٤٢", "５５５０１４２", "𐒥𐒥𐒥𐒠𐒡𐒤𐒢", "+১\u202f(২০২)")) {
            assertEquals(query, listOf(one, localized), Directory.visible(listOf(one, localized), query))
            assertEquals(query, listOf(localized), Directory.visible(listOf(one, localized), query, true))
        }
    }

    @Test
    fun doesNotTreatNonPhoneQueriesAsDigitSearch() {
        for (query in listOf("desk ০১৪২", "০১", "₀₁₄₂", "০১৪২#", "০১৪৩")) {
            assertTrue(query, Directory.visible(listOf(one), query).isEmpty())
        }
    }

    @Test
    fun localizedSearchPreservesStoredPhoneAndHandoffPolicy() {
        val raw = "+১ (২০২) ৫৫৫-০১৪২"
        val saved = Directory.put(emptyList(), two.copy(phone = raw))
        val reopened = ContactDocument.decode(ContactDocument.encode(saved))
        assertEquals(raw, reopened.single().phone)
        assertEquals(reopened, Directory.visible(reopened, "2025550142"))
        assertNull(reopened.single().dialDigits())
        assertEquals("+12025550142", one.dialDigits())
    }

    @Test
    fun listOnlyReturnsDistinctMaskedSuffixesForCollidingRows() {
        val first = two.copy(organization = "Paper Lab", phone = "+1 (202) 555-0142")
        val second = first.copy(id = "0003", phone = "+১ (২০২) ৫৫৫-০১৪৩")
        val ordinary = second.copy(id = "0004", organization = "Example Desk")
        val rows = listOf(first, second, ordinary)
        assertEquals("Paper Lab", Directory.listCaption(first))
        assertEquals(mapOf(first.id to "0142", second.id to "0143"), Directory.listPhoneSuffixes(rows))
        assertNull(first.copy(phone = second.phone).dialDigits())
    }

    @Test
    fun listKeepsHintsOffDistinguishableOrFilteredRows() {
        val first = two.copy(organization = "Paper Lab", phone = "+1 (202) 555-0142")
        val second = first.copy(id = "0003", phone = "+১ (২০২) ৫৫৫-০১৪৩")
        for (alreadyDistinct in listOf(
            second.copy(name = "রিমা"),
            second.copy(organization = "Example Desk"),
            second.copy(favorite = !first.favorite),
        )) {
            assertTrue(Directory.listPhoneSuffixes(listOf(first, alreadyDistinct)).isEmpty())
        }
        assertTrue(Directory.listPhoneSuffixes(Directory.visible(listOf(first, second), "5550143")).isEmpty())
    }

    @Test
    fun listWithholdsAllHintsWhenSuffixesAreNotSafeOrDistinct() {
        val first = two.copy(organization = "Paper Lab", phone = "+1 (202) 555-0142")
        val second = first.copy(id = "0003", phone = "+১ (২০২) ৫৫৫-০১৪৩")
        for (unsuitable in listOf(
            "+১ ২০২ ৫৫৫-০১৪২", "", "0143", "100143", "2025550143 ext 7",
            "*2025550143#", "202+5550143", "1234567890123456",
            "2025550142 (77)", "2025550142 77", "2025550142 7777",
            "+1 (202 555-0143", "+1 202) 555-0143", "202-555-(0143)",
        )) {
            val third = second.copy(id = "0004", phone = unsuitable)
            assertTrue(unsuitable, Directory.listPhoneSuffixes(listOf(first, second, third)).isEmpty())
        }
    }

    @Test
    fun preservesBanglaVowelSigns() {
        assertTrue(Directory.visible(listOf(two), "তর").isEmpty())
    }

    @Test
    fun privateNotesAreNotSearchMatches() {
        assertTrue(Directory.visible(listOf(one), "Synthetic test only").isEmpty())
    }

    @Test
    fun starsFilterComposesWithSearch() {
        assertEquals(listOf(two), Directory.visible(listOf(one, two), "", true))
        assertTrue(Directory.visible(listOf(one, two), "lab", true).isEmpty())
    }

    @Test
    fun rejectEmptyAndOversize() {
        for (c in
            listOf(
                one.copy(name = "  "),
                one.copy(name = "x".repeat(121)),
                one.copy(note = "x".repeat(2001)),
            )) {
            assertThrows(IllegalArgumentException::class.java) { Directory.put(emptyList(), c) }
        }
    }

    @Test
    fun safeHandoffs() {
        assertEquals("+12025550142", one.dialDigits())
        assertEquals(one.email, one.mailAddress())
        for (s in listOf("*123#", "123;456", "12", "tel:123", "123+456")) assertNull(
            one.copy(phone = s).dialDigits()
        )
        for (s in
            listOf(
                "foo@example.invalid?subject=x",
                "two addresses",
                "a@example.invalid\nBcc:x@y.test",
            )) assertNull(one.copy(email = s).mailAddress())
    }

    @Test
    fun orderingIsStable() {
        val b = one.copy(id = "b", name = "A")
        val a = one.copy(id = "a", name = "á")
        assertEquals(listOf(a, b), Directory.visible(listOf(b, a), ""))
    }
}
