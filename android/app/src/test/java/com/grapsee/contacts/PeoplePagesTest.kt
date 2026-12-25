package com.grapsee.contacts

import org.junit.Assert.assertEquals
import org.junit.Test

class PeoplePagesTest {
    private val one=Entry(Contact(id="one",name="Synthetic Alpha",phone="+1 202 555 0101",email="sample@invalid.test",
        organization="Workshop",note="Private memo",favorite=true))
    private val two=Entry(Contact(id="two",name="Synthetic Beta",phone="+1 202 555 0102",organization="Other"))
    private val entries=listOf(two,one)
    private val groups:(Entry)->Set<String> = { if(it.person.id=="one")setOf("Workshop team")else emptySet() }
    @Test fun searchMatchesSelectedFieldOnly() {
        assertEquals(listOf(one),filterPeople(entries,"02025550101".drop(1),"Phone",groups))
        assertEquals(listOf(one),filterPeople(entries,"memo","Notes",groups))
        assertEquals(emptyList<Entry>(),filterPeople(entries,"Workshop","Email",groups))
        assertEquals(listOf(one),filterPeople(entries,"Workshop","Company",groups))
        assertEquals(listOf(one),filterPeople(entries,"team","All",groups))
    }
    @Test fun favoritesAndAlphabeticalOrdering() {
        assertEquals(listOf(one),filterPeople(entries,"","Favorites",groups))
        assertEquals(listOf(one,two),filterPeople(entries,"Synthetic","All",groups))
    }
}
