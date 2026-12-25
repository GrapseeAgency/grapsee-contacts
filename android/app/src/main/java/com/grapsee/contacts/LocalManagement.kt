package com.grapsee.contacts

import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class TrashedContact(val contact: Contact, val deletedAt: Long)
data class ManagedBook(val rows: List<Contact>, val trash: List<TrashedContact> = emptyList())
data class DuplicateGroup(val rows: List<Contact>, val reason: String) {
    val key get() = rows.map { it.id }.sorted().joinToString("|")
}

object LocalManagement {
    const val DAY = 86400000L
    const val RETENTION = 30 * DAY
    fun activeTrash(trash: List<TrashedContact>, now: Long = System.currentTimeMillis()) =
        trash.filter { it.deletedAt >= 0 && (now < it.deletedAt || now - it.deletedAt < RETENTION) }
    fun daysLeft(item: TrashedContact, now: Long = System.currentTimeMillis()): Long =
        (30 - ((now - item.deletedAt).coerceAtLeast(0) / DAY)).coerceIn(0,30)
    fun withRemoved(previous: List<Contact>, next: List<Contact>, trash: List<TrashedContact>, now: Long = System.currentTimeMillis()): List<TrashedContact> {
        val nextIds = next.mapTo(mutableSetOf()) { it.id }
        val out = activeTrash(trash,now).filterNot { it.contact.id in nextIds }
        return (out + previous.filter { it.id !in nextIds }.map { TrashedContact(it,now) }).distinctBy { it.contact.id }
    }
    fun restore(book: ManagedBook, ids: Set<String>, now: Long = System.currentTimeMillis()): ManagedBook {
        val active = activeTrash(book.trash, now)
        val existing = book.rows.mapTo(mutableSetOf()) { it.id }
        val restored = active.filter { it.contact.id in ids && it.contact.id !in existing }
        return ManagedBook(book.rows + restored.map { it.contact }, active - restored.toSet())
    }
    fun purge(book: ManagedBook, ids: Set<String>): ManagedBook =
        book.copy(trash = activeTrash(book.trash).filterNot { it.contact.id in ids })
    fun scan(rows: List<Contact>): List<DuplicateGroup> {
        // Match same normalized name, exact dial string, or exact email. Components
        // are disjoint, so Merge All can never merge a contact twice.
        val keys = mutableMapOf<String,MutableList<Int>>()
        rows.forEachIndexed { index,c ->
            val values = listOfNotNull(
                c.name.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }?.let { "n:" + it },
                c.dialDigits()?.let { "p:" + it },
                c.mailAddress()?.lowercase(Locale.ROOT)?.let { "e:" + it },
            )
            values.forEach { keys.getOrPut(it) { mutableListOf() }.add(index) }
        }
        val parent = IntArray(rows.size) { it }
        fun root(i: Int): Int { var k=i; while(parent[k]!=k) k=parent[k]; return k }
        keys.values.forEach { group -> group.drop(1).forEach { i -> parent[root(i)] = root(group.first()) } }
        return rows.indices.groupBy { root(it) }.values.filter { it.size > 1 }.map { indexes ->
            val group = indexes.map { rows[it] }
            val nameSame = group.map { it.name.trim().lowercase(Locale.ROOT) }.distinct().size == 1
            val numbers = group.mapNotNull { it.dialDigits() }
            val phoneSame = numbers.size == group.size && numbers.distinct().size == 1
            DuplicateGroup(group, when {
                nameSame && phoneSame -> "Same name & number"
                phoneSame -> "Same phone"
                nameSame -> "Same name — review"
                else -> "Matching fields — review"
            })
        }
    }
    fun mergeCandidate(group: DuplicateGroup): Contact? {
        val rows = group.rows
        if (rows.size < 2 || rows.map { it.name }.distinct().size != 1) return null
        // Names alone do not identify someone. Demand a common nonempty literal phone/email.
        val phones = rows.map { it.phone }
        val emails = rows.map { it.email }
        if (!(phones[0].isNotBlank() && phones.distinct().size==1) &&
            !(emails[0].isNotBlank() && emails.distinct().size==1)) return null
        fun one(values: List<String>): String? = values.filter { it.isNotEmpty() }.distinct().let { if(it.size <= 1) it.firstOrNull().orEmpty() else null }
        return rows.first().copy(
            organization=one(rows.map{it.organization}) ?: return null,
            phone=one(phones) ?: return null,
            email=one(emails) ?: return null,
            note=one(rows.map{it.note}) ?: return null,
            favorite=rows.any{it.favorite},
            title=one(rows.map{it.title}) ?: return null, department=one(rows.map{it.department}) ?: return null,
            birthday=one(rows.map{it.birthday}) ?: return null, website=one(rows.map{it.website}) ?: return null,
            address=one(rows.map{it.address}) ?: return null, secondaryPhone=one(rows.map{it.secondaryPhone}) ?: return null,
            secondaryEmail=one(rows.map{it.secondaryEmail}) ?: return null
        ).takeIf { it.problem()==null }
    }
    fun merge(book: ManagedBook, groups: List<DuplicateGroup>, now: Long = System.currentTimeMillis()): ManagedBook {
        val current = book.rows.associateBy { it.id }
        val selected = groups.map { group ->
            require(group.rows.all { current[it.id] == it })
            mergeCandidate(group) ?: error("Conflicting records must be reviewed separately.")
        }
        val used = groups.flatMap { it.rows.map(Contact::id) }
        require(used.distinct().size == used.size)
        val next = book.rows.filterNot { it.id in used } + selected
        return ManagedBook(next,withRemoved(book.rows,next,book.trash,now))
    }
    fun appendImport(book: ManagedBook, incoming: List<Contact>): ManagedBook {
        val ids = (book.rows.map { it.id } + book.trash.map { it.contact.id }).toMutableSet()
        val contents = book.rows.map { it.copy(id="") }.toMutableSet()
        val added = incoming.mapNotNull { row ->
            require(row.problem()==null)
            if(!contents.add(row.copy(id=""))) null
            else row.copy(id=UUID.randomUUID().toString()).also { require(ids.add(it.id)) }
        }
        return book.copy(rows=book.rows+added)
    }
}

object ManagementDocument {
    fun encode(book: ManagedBook): String {
        val obj = JSONObject(ContactDocument.encode(book.rows))
        val trash = JSONArray()
        book.trash.forEach { entry ->
            val row = JSONObject(ContactDocument.encode(listOf(entry.contact))).getJSONArray("contacts").getJSONObject(0)
            trash.put(JSONObject().put("deletedAt",entry.deletedAt).put("contact",row))
        }
        return obj.put("trash",trash).toString()
    }
    fun decode(input: String): ManagedBook {
        val rows = ContactDocument.decode(input)
        val root = JSONObject(input)
        val deleted = if(root.has("trash")) root.getJSONArray("trash") else JSONArray()
        val trash = (0 until deleted.length()).map { i ->
            val entry=deleted.getJSONObject(i)
            val date=entry.get("deletedAt")
            require(date is Int || date is Long)
            val timestamp=(date as Number).toLong()
            require(timestamp>=0)
            val row=JSONObject().put("version",1).put("contacts",JSONArray().put(entry.getJSONObject("contact")))
            TrashedContact(ContactDocument.decode(row.toString()).single(),timestamp)
        }
        val ids=rows.map{it.id}+trash.map{it.contact.id}
        require(ids.distinct().size==ids.size)
        return ManagedBook(rows,trash)
    }
}

/** A conservative, reversible vCard subset and spreadsheet-safe Grapsee CSV. */
object LocalContactFiles {
    private fun escape(s:String) = s.replace("\\","\\\\").replace("\r\n","\n").replace("\r","\n").replace("\n","\\n").replace(";","\\;").replace(",","\\,")
    private fun unescape(s:String):String = buildString {
        var i=0
        while(i<s.length){val char=s[i++]; if(char=='\\'){require(i<s.length);append(when(val n=s[i++]){'n','N'->'\n';'\\',';',','->n;else->error("Unsupported vCard escape")})}else append(char)}
    }
    fun vcard(rows:List<Contact>):String=buildString{
        rows.forEach { c ->
            append("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:").append(escape(c.name)).append("\r\n")
            append("N:").append(escape(c.name)).append(";;;;\r\n")
            listOf("ORG" to c.organization,"TEL" to c.phone,"EMAIL" to c.email,"NOTE" to c.note,
                "TITLE" to c.title,"X-GRAPSEE-DEPARTMENT" to c.department,"BDAY" to c.birthday,"URL" to c.website,"X-GRAPSEE-ADDRESS" to c.address,
                "X-GRAPSEE-SECONDARYPHONE" to c.secondaryPhone,"X-GRAPSEE-SECONDARYEMAIL" to c.secondaryEmail).forEach{(k,v)->if(v.isNotEmpty())append(k).append(':').append(escape(v)).append("\r\n")}
            append("UID:").append(escape(c.id)).append("\r\nX-GRAPSEE-FAVORITE:").append(c.favorite).append("\r\nEND:VCARD\r\n")
        }
    }
    fun parseVcard(input:String):List<Contact>{
        val lines=input.replace("\r\n","\n").replace(Regex("\n[ \t]"),"").split('\n')
        val out= mutableListOf<Contact>();var fields:MutableMap<String,String>?=null
        for(line in lines){
            if(line.isBlank())continue
            if(line.equals("BEGIN:VCARD",true)){require(fields==null);fields=linkedMapOf();continue}
            if(line.equals("END:VCARD",true)){
                val f=fields?:error("Malformed vCard");require(f["VERSION"] in setOf("3.0","4.0"))
                val c=Contact(id=f["UID"]?.takeIf{it.isNotBlank()}?:UUID.randomUUID().toString(),name=f["FN"].orEmpty(),organization=f["ORG"].orEmpty(),phone=f["TEL"].orEmpty(),email=f["EMAIL"].orEmpty(),note=f["NOTE"].orEmpty(),favorite=f["X-GRAPSEE-FAVORITE"]=="true",title=f["TITLE"].orEmpty(),department=f["X-GRAPSEE-DEPARTMENT"].orEmpty(),birthday=f["BDAY"].orEmpty(),website=f["URL"].orEmpty(),address=f["X-GRAPSEE-ADDRESS"].orEmpty(),secondaryPhone=f["X-GRAPSEE-SECONDARYPHONE"].orEmpty(),secondaryEmail=f["X-GRAPSEE-SECONDARYEMAIL"].orEmpty())
                require(c.problem()==null);out+=c;fields=null;continue
            }
            val f=fields?:error("Malformed vCard");val sep=line.indexOf(':');require(sep>0)
            val rawKey=line.substring(0,sep).uppercase(Locale.ROOT)
            val key=when {
                rawKey=="TEL" && rawKey in f -> "X-GRAPSEE-SECONDARYPHONE"
                rawKey=="EMAIL" && rawKey in f -> "X-GRAPSEE-SECONDARYEMAIL"
                else -> rawKey
            }
            require(key in setOf("VERSION","FN","N","ORG","TEL","EMAIL","NOTE","UID","X-GRAPSEE-FAVORITE","TITLE","X-GRAPSEE-DEPARTMENT","BDAY","URL","X-GRAPSEE-ADDRESS","X-GRAPSEE-SECONDARYPHONE","X-GRAPSEE-SECONDARYEMAIL") && key !in f){"This vCard contains fields or multiple values not supported by the local editor."}
            val value=unescape(line.substring(sep+1))
            if(key=="X-GRAPSEE-FAVORITE")require(value=="true"||value=="false")
            f[key]=value
        }
        require(fields==null && out.isNotEmpty() && out.size<=10000)
        return out
    }
    private val columns=listOf("id","name","organization","phone","email","note","favorite","title","department","birthday","website","address","secondaryPhone","secondaryEmail")
    private fun cell(s:String):String {
        val safe=if(s.trimStart().firstOrNull() in listOf('=','+','-','@','\'') || s.firstOrNull() in listOf('\t','\r','\n')) "'"+s else s
        return "\""+safe.replace("\"","\"\"")+"\""
    }
    fun csv(rows:List<Contact>):String = (listOf(columns)+rows.map{listOf(it.id,it.name,it.organization,it.phone,it.email,it.note,it.favorite.toString(),it.title,it.department,it.birthday,it.website,it.address,it.secondaryPhone,it.secondaryEmail)})
        .joinToString("\r\n"){row->row.joinToString(","){cell(it)}}
    fun parseCsv(text:String):List<Contact>{
        // Our generated CSV always quotes every cell and escapes embedded quotes.
        var i=0;val rows= mutableListOf<List<String>>();var row= mutableListOf<String>()
        while(i<text.length){
            require(text[i++]=='"')
            val value=StringBuilder();var closed=false
            while(i<text.length){val c=text[i++];if(c=='"'){if(i<text.length&&text[i]=='"'){value.append('"');i++}else{closed=true;break}}else value.append(c)}
            require(closed);row+=value.toString().removePrefix("'")
            if(i==text.length){rows+=row;break}
            when(text[i++]){
                ','->Unit
                '\r'->{require(i<text.length&&text[i++]=='\n');rows+=row;row=mutableListOf()}
                '\n'->{rows+=row;row=mutableListOf()}
                else->error("Malformed CSV")
            }
        }
        val count=rows.firstOrNull()?.size ?: 0
        require((rows.firstOrNull()==columns || rows.firstOrNull()==columns.take(7)) && rows.size<=10001)
        return rows.drop(1).map{r->require(r.size==count&&r[0].isNotBlank()&&r[6] in listOf("true","false"));Contact(r[0],r[1],r[2],r[3],r[4],r[5],r[6]=="true",r.getOrNull(7).orEmpty(),r.getOrNull(8).orEmpty(),r.getOrNull(9).orEmpty(),r.getOrNull(10).orEmpty(),r.getOrNull(11).orEmpty(),r.getOrNull(12).orEmpty(),r.getOrNull(13).orEmpty()).also{require(it.problem()==null)}}
    }
    fun parse(input:String):List<Contact> {
        val text=input.removePrefix("\uFEFF").trim()
        return when {
            text.startsWith("{")->ContactDocument.decode(text)
            text.startsWith("BEGIN:VCARD",true)->parseVcard(text)
            else->parseCsv(text)
        }.also { require(it.size<=10000) }
    }
}
