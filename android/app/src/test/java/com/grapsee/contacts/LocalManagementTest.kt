package com.grapsee.contacts

import org.junit.Assert.*
import org.junit.Test

class LocalManagementTest {
    private val a=Contact(id="a", name="Example Contact", phone="+12025550142", note="first", title="Artist")
    private val b=Contact(id="b", name="Example Contact", phone="+12025550142", organization="Studio", favorite=true)
    @Test fun previousVersionDecodesWithEmptyTrashAndNewFields(){
        val json="""{"version":1,"contacts":[{"id":"a","name":"Example Contact","organization":"","phone":"","email":"","note":"","favorite":false}]}"""
        val result=ManagementDocument.decode(json)
        assertTrue(result.trash.isEmpty());assertEquals("",result.rows.single().title)
    }
    @Test fun trashRoundTripAndRestoreNeverOverwrites(){
        val now=System.currentTimeMillis()
        val book=ManagedBook(listOf(a),listOf(TrashedContact(b,now)))
        assertEquals(book,ManagementDocument.decode(ManagementDocument.encode(book)))
        assertEquals(listOf(a,b),LocalManagement.restore(book,setOf("b"),now).rows)
        assertEquals(listOf(a),LocalManagement.purge(book,setOf("b")).rows)
        assertTrue(LocalManagement.activeTrash(listOf(TrashedContact(b,now-LocalManagement.RETENTION)),now).isEmpty())
        assertEquals(1,LocalManagement.activeTrash(listOf(TrashedContact(b,now+1000)),now).size)
    }
    @Test fun mergeRequiresSharedIdentityAndPreservesEveryField(){
        val group=LocalManagement.scan(listOf(a,b)).single()
        val candidate=LocalManagement.mergeCandidate(group)!!
        assertEquals("Artist",candidate.title);assertEquals("Studio",candidate.organization);assertEquals("first",candidate.note);assertTrue(candidate.favorite)
        val merged=LocalManagement.merge(ManagedBook(listOf(a,b)),listOf(group))
        assertEquals(listOf(candidate),merged.rows);assertEquals(b,merged.trash.single().contact)
        assertNull(LocalManagement.mergeCandidate(DuplicateGroup(listOf(a,b.copy(title="Different")),"conflict")))
        assertNull(LocalManagement.mergeCandidate(DuplicateGroup(listOf(a.copy(phone=""),b.copy(phone="")),"ambiguous")))
        assertNull(LocalManagement.mergeCandidate(DuplicateGroup(listOf(a,b.copy(name="Another Name")),"ambiguous")))
        assertNull(LocalManagement.mergeCandidate(DuplicateGroup(listOf(a,b.copy(note="conflict")),"conflict")))
    }
    @Test fun importedIdsNeverOverwriteAndExactDuplicateIsSkipped(){
        val book=ManagedBook(listOf(a))
        val update=a.copy(note="new")
        val next=LocalManagement.appendImport(book,listOf(a.copy(id="different"),update))
        assertEquals(2,next.rows.size);assertEquals(a,next.rows.first());assertNotEquals(a.id,next.rows.last().id);assertEquals("new",next.rows.last().note)
    }
    @Test fun supportedFileFormatsRoundTripExtendedFields(){
        val contact=a.copy(name="Comma, \"quote\"",organization="Team; Lab",note="line one\nline two",title="=SUM(A1)",secondaryPhone="12345",secondaryEmail="example@example.invalid",birthday="2000-10-14",department="Design",website="https://example.invalid",address="Address")
        assertEquals(listOf(contact),LocalContactFiles.parseVcard(LocalContactFiles.vcard(listOf(contact))))
        assertEquals(listOf(contact),LocalContactFiles.parseCsv(LocalContactFiles.csv(listOf(contact))))
        assertTrue(LocalContactFiles.csv(listOf(contact)).contains("'=SUM"))
        assertEquals(listOf(contact),ContactDocument.decode(ContactDocument.encode(listOf(contact))))
    }
    @Test fun unsupportedVcardFieldsAreRejectedRatherThanLost(){
        assertThrows(Exception::class.java){
            LocalContactFiles.parseVcard("BEGIN:VCARD\nVERSION:3.0\nFN:Example\nPHOTO:unrepresented\nEND:VCARD")
        }
    }
}
