package com.grapsee.contacts

import org.junit.Assert.*
import org.junit.Test

class ContactsHomeTest {
    @Test fun latinAndNonLatinSections() {
        assertEquals("E",contactSection("Élodie"))
        assertEquals("A",contactSection(" alice"))
        assertEquals("#",contactSection("তারা"))
        assertEquals("#",contactSection("123"))
    }
    @Test fun referenceCaptionUsesRealFieldsAndPreservesFormatting() {
        val entry=Contact(name="Fixture",phone="+1 (202) 555-0142",organization="Paper Lab")
        assertEquals("+1 (202) 555-0142 • Paper Lab • Family • Work",contactCaption(entry,setOf("Work","Family"),false))
        assertEquals("Paper Lab",contactCaption(entry,emptySet(),true))
        assertEquals("Contact",contactCaption(Contact(name="Only name"),emptySet(),false))
        assertEquals("sample@example.invalid",contactCaption(Contact(name="Mail",email="sample@example.invalid"),emptySet(),false))
    }
}
