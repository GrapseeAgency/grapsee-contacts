package com.grapsee.contacts

import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityTest {
    @Test fun ordinaryKeysRemainStableAndDuplicateProviderKeysCannotCollide(){
        val keys=mapOf(20L to "key",10L to "key",30L to "key#provider:10",40L to "unique")
        val identities=distinctProviderIdentities(keys)
        assertEquals("unique",identities.getValue(40L))
        assertEquals("key#provider:10",identities.getValue(30L))
        assertEquals(4,identities.values.toSet().size)
        assertNotEquals(identities[10L],identities[20L])
        assertEquals(identities,distinctProviderIdentities(keys.entries.reversed().associate{it.toPair()}))
    }
}
