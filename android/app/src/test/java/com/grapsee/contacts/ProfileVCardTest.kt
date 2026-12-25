package com.grapsee.contacts
import org.junit.Assert.*
import org.junit.Test

class ProfileVCardTest {
    @Test fun escapedNameCannotInjectAnotherField(){
        val raw=ProfileVCard.build("Synthetic\r\nEMAIL:unexpected@example.invalid",listOf("12345"),emptyList(),"")
        assertFalse(raw.contains("\r\nEMAIL:unexpected"))
        assertTrue(raw.contains("FN:Synthetic\\nEMAIL:unexpected"))
    }
    @Test fun twoNumbersAndEmailsImportWithoutOverwrite(){
        val raw=ProfileVCard.build("Sample",listOf("12345","67890"),listOf("a@example.invalid","b@example.invalid"),"Sample org")
        val result=LocalContactFiles.parseVcard(raw).single()
        assertEquals("12345",result.phone)
        assertEquals("67890",result.secondaryPhone)
        assertEquals("a@example.invalid",result.email)
        assertEquals("b@example.invalid",result.secondaryEmail)
    }
}
