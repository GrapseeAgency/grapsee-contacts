package com.grapsee.contacts
import org.junit.Assert.*
import org.junit.Test

class ProfileVCardTest {
    @Test fun escapedNameCannotInjectAnotherField(){
        val raw=ProfileVCard.build("Synthetic\nEMAIL:unexpected@example.invalid",listOf("12345"),emptyList(),"")
        assertFalse(raw.contains("\r\nEMAIL:unexpected"))
        assertTrue(raw.contains("FN:Synthetic\\nEMAIL:unexpected"))
    }
    @Test fun vcardRejectsUnrepresentableCarriageReturnAndFoldsUtf8(){
        assertThrows(IllegalArgumentException::class.java){ProfileVCard.build("Example\rX",emptyList(),emptyList(),"")}
        val value="তারা".repeat(24)
        val raw=ProfileVCard.build(value,emptyList(),emptyList(),"")
        assertTrue(raw.split("\r\n").all{it.toByteArray(Charsets.UTF_8).size<=75})
        assertEquals(value,LocalContactFiles.parseVcard(raw).single().name)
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
