package com.grapsee.contacts

import org.junit.Assert.*
import org.junit.Test

class ContactDocumentTest {
    private val p =
        Contact(
            name = "তারা",
            organization = "Example Desk",
            note = "Notes with quotes: \"example\"\nand a line break.",
            favorite = true,
        )

    @Test
    fun storedRowCanReopen() {
        assertEquals(listOf(p), ContactDocument.decode(ContactDocument.encode(listOf(p))))
    }

    @Test
    fun deleteAllPersistsAsEmpty() {
        assertEquals(
            emptyList<Contact>(),
            ContactDocument.decode(ContactDocument.encode(emptyList())),
        )
    }

    @Test
    fun rejectsBrokenJson() {
        assertThrows(Exception::class.java) { ContactDocument.decode("{broken") }
    }

    @Test
    fun rejectsLaterVersion() {
        assertThrows(Exception::class.java) {
            ContactDocument.decode("""{"version":2,"contacts":[]}""")
        }
    }

    @Test
    fun rejectsNonIntegerVersions() {
        for (version in listOf("\"1\"", "1.0", "1.9")) {
            assertThrows("Unexpected version: $version", IllegalArgumentException::class.java) {
                ContactDocument.decode("""{"version":$version,"contacts":[]}""")
            }
        }
    }

    @Test
    fun rejectsUnexpectedShapes() {
        for (json in
            listOf("""{"contacts":[]}""", """{"version":1,"contacts":[{}]}""")) assertThrows(
            Exception::class.java
        ) {
            ContactDocument.decode(json)
        }
    }

    @Test
    fun rejectsDuplicateIDs() {
        assertThrows(Exception::class.java) {
            ContactDocument.decode(ContactDocument.encode(listOf(p, p)))
        }
    }

    @Test
    fun rejectsInvalidLoadedName() {
        assertThrows(Exception::class.java) {
            ContactDocument.decode(ContactDocument.encode(listOf(p.copy(name = " "))))
        }
    }
}
