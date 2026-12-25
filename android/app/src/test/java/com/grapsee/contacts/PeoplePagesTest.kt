package com.grapsee.contacts

import org.junit.Assert.*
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

    @Test fun allSearchExcludesNotesUnlessExplicitAndHandlesSecondaryFields(){
        val row=Entry(Contact(id="extra",name="Élodie",phone="",secondaryPhone="+880 ১৭১১ ০০০০০১",secondaryEmail="other@invalid.test",note="Secret synthetic memo",title="Engineer",department="Research"))
        val rows=listOf(row)
        assertEquals(rows,filterPeople(rows,"elodie","All",groups))
        assertEquals(rows,filterPeople(rows,"1711000001","Phone",groups))
        assertEquals(rows,filterPeople(rows,"other@invalid.test","Email",groups))
        assertEquals(rows,filterPeople(rows,"research","Company",groups))
        assertTrue(filterPeople(rows,"Secret synthetic memo","All",groups).isEmpty())
        assertEquals(rows,filterPeople(rows,"Secret synthetic memo","Notes",groups))
        assertEquals("+880 ১৭১১ ০০০০০১",row.person.secondaryPhone)
    }
    @Test fun emptyFieldFiltersOnlyShowContactsWithActualFields(){
        val blank=Entry(Contact(id="blank",name="Blank"))
        assertEquals(listOf(one,two),filterPeople(listOf(blank,two,one),"","Phone",groups))
        assertEquals(listOf(one),filterPeople(listOf(blank,two,one),"","Email",groups))
        assertEquals(listOf(one),filterPeople(listOf(blank,two,one),"","Notes",groups))
    }
    @Test fun exactProviderLabelNamesCannotCollideWithBuiltInFilters(){
        val rows=listOf(one,two)
        val customGroups:(Entry)->Set<String> = {entry->if(entry==two)setOf("Favorites","Unlabeled Contacts")else emptySet()}
        assertEquals(listOf(one),groupMembers(rows,GROUP_FAVORITES,customGroups))
        assertEquals(listOf(two),groupMembers(rows,groupLabelKey("Favorites"),customGroups))
        assertEquals(listOf(one),groupMembers(rows,GROUP_UNLABELED,customGroups))
        assertEquals(listOf(two),groupMembers(rows,groupLabelKey("Unlabeled Contacts"),customGroups))
        assertEquals(listOf("family","Work","Friends"),featuredLabels(listOf("family"),listOf("Family","Work","Friends")))
    }
    @Test fun stablePinOrderDeduplicatesAndPrunesUnavailable(){
        assertEquals(listOf("c","a","b"),reconcilePinOrder(listOf("c","missing","a","c","b"),setOf("a","b","c")))
        assertEquals(emptyList<String>(),reconcilePinOrder(listOf("a"),emptySet()))
    }
    @Test fun sameNameCuesAreDistinctAndMaskPhoneEndingsWhenAvailable(){
        val a=Entry(Contact(id="a",name="Synthetic Same",organization="Example",phone="+1 202 555 0101"))
        val b=Entry(Contact(id="b",name="Synthetic Same",organization="Example",phone="+1 202 555 0102"))
        val suffixes=peopleCues(listOf(b,a))
        assertEquals("Phone ends in 0 1 0 1",suffixes["a"]?.spokenHint())
        assertEquals("Phone ends in 0 1 0 2",suffixes["b"]?.spokenHint())
        val identical=peopleCues(listOf(a,b.copy(person=b.person.copy(phone=a.person.phone))))
        assertEquals("Contact 1 of 2",identical["a"]?.hint())
        assertEquals("Contact 2 of 2",identical["b"]?.hint())
        assertEquals(emptyMap<String,PersonCue>(),peopleCues(listOf(a)))
    }
}
