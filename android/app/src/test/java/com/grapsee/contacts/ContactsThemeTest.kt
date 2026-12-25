package com.grapsee.contacts
import org.junit.Assert.*
import org.junit.Test

class ContactsThemeTest {
    @Test fun savedThemeAndSystemFallbackAreMeaningful(){
        assertTrue(ContactsTheme.System.dark(true))
        assertFalse(ContactsTheme.System.dark(false))
        assertTrue(ContactsTheme.Dark.dark(false))
        assertFalse(ContactsTheme.Light.dark(true))
        assertEquals(ContactsTheme.Dark,ContactsTheme.fromStored("Dark"))
        assertEquals(ContactsTheme.System,ContactsTheme.fromStored("invalid"))
    }
}
