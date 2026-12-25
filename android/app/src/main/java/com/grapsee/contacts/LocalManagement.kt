package com.grapsee.contacts

import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class TrashedContact(val contact: Contact, val deletedAt: Long)
data class ManagedBook(val rows: List<Contact>, val trash: List<TrashedContact> = emptyList())
data class DuplicateGroup(val rows: List<Contact>, val reason: String) {
    val key get() = rows.map { it.id }.sorted().joinToString("|") { "${it.length}:$it" }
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
    private fun identityKeys(c:Contact):Set<String> =
        (listOf(c.phone,c.secondaryPhone).mapNotNull { Contact(phone=it).dialDigits()?.let { n -> "p:$n" } } +
            listOf(c.email,c.secondaryEmail).mapNotNull { Contact(email=it).mailAddress()?.let { e -> "e:${e.substringBefore('@')}@${e.substringAfter('@').lowercase(Locale.ROOT)}" } }).toSet()

    fun scan(rows: List<Contact>): List<DuplicateGroup> {
        // Match same normalized name, exact dial string, or exact email. Components
        // are disjoint, so Merge All can never merge a contact twice.
        val keys = mutableMapOf<String,MutableList<Int>>()
        rows.forEachIndexed { index,c ->
            val values = identityKeys(c) +
                listOfNotNull(c.name.trim().lowercase(Locale.ROOT).takeIf{it.isNotEmpty()}?.let{"n:"+it})
            values.forEach { keys.getOrPut(it) { mutableListOf() }.add(index) }
        }
        val parent = IntArray(rows.size) { it }
        fun root(i: Int): Int { var k=i; while(parent[k]!=k) k=parent[k]; return k }
        keys.values.forEach { group -> group.drop(1).forEach { i -> parent[root(i)] = root(group.first()) } }
        return rows.indices.groupBy { root(it) }.values.filter { it.size > 1 }.map { indexes ->
            val group = indexes.map { rows[it] }
            val nameSame = group.map { it.name.trim().lowercase(Locale.ROOT) }.distinct().size == 1
            val common = group.map(::identityKeys).reduce { a,b -> a.intersect(b) }
            val phoneSame = common.any { it.startsWith("p:") }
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
        // Names alone, shared invalid placeholders or transitive chains do not
        // identify someone. Demand a common valid number/mailbox; raw field
        // conflicts below still require separate manual review.
        val phones = rows.map { it.phone }
        val emails = rows.map { it.email }
        if(rows.map(::identityKeys).reduce { a,b -> a.intersect(b) }.isEmpty()) return null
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
        require(incoming.size<=10000)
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
            require(entry.keys().asSequence().all { it in setOf("deletedAt","contact") })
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
    private fun structured(raw:String):List<String> {
        val fields=mutableListOf<String>();val current=StringBuilder();var escaped=false
        for(ch in raw){
            if(escaped){current.append('\\').append(ch);escaped=false}
            else if(ch=='\\')escaped=true
            else if(ch==';'){fields+=unescape(current.toString());current.setLength(0)}
            else current.append(ch)
        }
        require(!escaped);fields+=unescape(current.toString())
        return fields
    }
    private fun StringBuilder.line(property:String,value:String){
        // Fold at UTF-8 codepoint boundaries, counting the continuation space.
        var bytes=0
        (property+":"+value).codePoints().forEach{cp->
            val chunk=String(Character.toChars(cp))
            val size=chunk.toByteArray(Charsets.UTF_8).size
            if(bytes+size>75){append("\r\n ");bytes=1}
            append(chunk);bytes+=size
        }
        append("\r\n")
    }
    fun vcard(rows:List<Contact>):String=buildString{
        rows.forEach { c ->
            val raw=listOf(c.id,c.name,c.organization,c.phone,c.email,c.note,c.title,c.department,c.birthday,c.website,c.address,c.secondaryPhone,c.secondaryEmail)
            require(raw.none{'\r' in it || '\u0000' in it}){"Use JSON for text that cannot be represented by standard vCard."}
            line("BEGIN","VCARD");line("VERSION","3.0");line("FN",escape(c.name));line("N",escape(c.name)+";;;;")
            if(c.organization.isNotEmpty()||c.department.isNotEmpty()) line("ORG",escape(c.organization)+";"+escape(c.department))
            if(c.phone.isNotEmpty())line("TEL",escape(c.phone))
            if(c.secondaryPhone.isNotEmpty()){line("TEL",escape(c.secondaryPhone));if(c.phone.isEmpty())line("X-GRAPSEE-PHONE-SLOT","secondary")}
            if(c.email.isNotEmpty())line("EMAIL",escape(c.email))
            if(c.secondaryEmail.isNotEmpty()){line("EMAIL",escape(c.secondaryEmail));if(c.email.isEmpty())line("X-GRAPSEE-EMAIL-SLOT","secondary")}
            if(c.address.isNotEmpty())line("ADR",";;"+escape(c.address)+";;;;")
            val standardBirthday=runCatching{java.time.LocalDate.parse(c.birthday).toString()==c.birthday}.getOrDefault(false)
            listOf("NOTE" to c.note,"TITLE" to c.title,(if(standardBirthday)"BDAY" else "X-GRAPSEE-BIRTHDAY") to c.birthday,"URL" to c.website).forEach{(k,v)->if(v.isNotEmpty())line(k,escape(v))}
            line("UID",escape(c.id));line("X-GRAPSEE-FAVORITE",c.favorite.toString());line("END","VCARD")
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
                val name=f["FN"].orEmpty()
                f["N"]?.let{raw->
                    val n=structured(raw);require(n.size<=5)
                    val padded=n+List(5-n.size){""}
                    val display=listOf(padded[3],padded[1],padded[2],padded[0],padded[4]).filter{it.isNotEmpty()}.joinToString(" ")
                    val familyFirst=listOf(padded[3],padded[0],padded[1],padded[2],padded[4]).filter{it.isNotEmpty()}.joinToString(" ")
                    require(display.isBlank()||name==display||name==familyFirst){"Structured name differs from display name; no fields dropped."}
                }
                val org=f["ORG"]?.let(::structured).orEmpty();require(org.size<=2)
                val dep=org.getOrNull(1).orEmpty();val legacyDep=f["X-GRAPSEE-DEPARTMENT"].orEmpty()
                require(dep.isEmpty()||legacyDep.isEmpty()||dep==legacyDep)
                val address=f["ADR"]?.let(::structured).orEmpty()
                require(address.size<=7 && address.withIndex().all{(i,v)->i==2||v.isEmpty()}){"Structured address has extra fields not representable here."}
                val street=address.getOrNull(2).orEmpty();val legacyAddress=f["X-GRAPSEE-ADDRESS"].orEmpty()
                require(street.isEmpty()||legacyAddress.isEmpty()||street==legacyAddress)
                val bday=f["BDAY"].orEmpty();val customBirthday=f["X-GRAPSEE-BIRTHDAY"].orEmpty()
                require(bday.isEmpty()||customBirthday.isEmpty()||bday==customBirthday)
                val phoneSecondaryOnly=f["X-GRAPSEE-PHONE-SLOT"]=="secondary"
                val emailSecondaryOnly=f["X-GRAPSEE-EMAIL-SLOT"]=="secondary"
                require(!phoneSecondaryOnly||(!f["TEL"].isNullOrEmpty()&&f["X-GRAPSEE-SECONDARYPHONE"].isNullOrEmpty()))
                require(!emailSecondaryOnly||(!f["EMAIL"].isNullOrEmpty()&&f["X-GRAPSEE-SECONDARYEMAIL"].isNullOrEmpty()))
                val c=Contact(id=f["UID"]?.takeIf{it.isNotBlank()}?:UUID.randomUUID().toString(),name=name,organization=org.getOrNull(0).orEmpty(),phone=if(phoneSecondaryOnly)"" else f["TEL"].orEmpty(),email=if(emailSecondaryOnly)"" else f["EMAIL"].orEmpty(),note=f["NOTE"].orEmpty(),favorite=f["X-GRAPSEE-FAVORITE"]=="true",title=f["TITLE"].orEmpty(),department=dep.ifEmpty{legacyDep},birthday=bday.ifEmpty{customBirthday},website=f["URL"].orEmpty(),address=street.ifEmpty{legacyAddress},secondaryPhone=if(phoneSecondaryOnly)f["TEL"].orEmpty() else f["X-GRAPSEE-SECONDARYPHONE"].orEmpty(),secondaryEmail=if(emailSecondaryOnly)f["EMAIL"].orEmpty() else f["X-GRAPSEE-SECONDARYEMAIL"].orEmpty())
                require(c.problem()==null);require(out.size<10000);out+=c;fields=null;continue
            }
            val f=fields?:error("Malformed vCard");val sep=line.indexOf(':');require(sep>0)
            val rawKey=line.substring(0,sep).uppercase(Locale.ROOT)
            val key=when {
                rawKey=="TEL" && rawKey in f -> "X-GRAPSEE-SECONDARYPHONE"
                rawKey=="EMAIL" && rawKey in f -> "X-GRAPSEE-SECONDARYEMAIL"
                else -> rawKey
            }
            require(key in setOf("VERSION","FN","N","ORG","TEL","EMAIL","NOTE","UID","X-GRAPSEE-FAVORITE","TITLE","X-GRAPSEE-DEPARTMENT","BDAY","X-GRAPSEE-BIRTHDAY","URL","ADR","X-GRAPSEE-ADDRESS","X-GRAPSEE-SECONDARYPHONE","X-GRAPSEE-SECONDARYEMAIL","X-GRAPSEE-PHONE-SLOT","X-GRAPSEE-EMAIL-SLOT") && key !in f){"Unsupported vCard property or multiple values."}
            val rawValue=line.substring(sep+1)
            val value=if(key in setOf("N","ORG","ADR"))rawValue else unescape(rawValue)
            if(key=="X-GRAPSEE-FAVORITE")require(value=="true"||value=="false")
            if(key=="X-GRAPSEE-PHONE-SLOT"||key=="X-GRAPSEE-EMAIL-SLOT")require(value=="secondary")
            f[key]=value
        }
        require(fields==null && out.isNotEmpty())
        return out
    }
    private val columns=listOf("id","name","organization","phone","email","note","favorite","title","department","birthday","website","address","secondaryPhone","secondaryEmail")
    private fun cell(s:String):String {
        val safe=if(s.trimStart().firstOrNull() in listOf('=','+','-','@','\'') || s.firstOrNull() in listOf('\t','\r','\n')) "'"+s else s
        return "\""+safe.replace("\"","\"\"")+"\""
    }
    fun csv(rows:List<Contact>):String = (listOf(columns)+rows.map{listOf(it.id,it.name,it.organization,it.phone,it.email,it.note,it.favorite.toString(),it.title,it.department,it.birthday,it.website,it.address,it.secondaryPhone,it.secondaryEmail).also{v->require(v.none{'\u0000' in it})}})
        .joinToString("\r\n"){row->row.joinToString(","){cell(it)}}
    fun parseCsv(text:String):List<Contact>{
        // Our generated CSV always quotes every cell and escapes embedded quotes.
        var i=0;val rows= mutableListOf<List<String>>();var row= mutableListOf<String>()
        while(i<text.length){
            require(text[i++]=='"')
            val value=StringBuilder();var closed=false
            while(i<text.length){val c=text[i++];if(c=='"'){if(i<text.length&&text[i]=='"'){value.append('"');i++}else{closed=true;break}}else value.append(c)}
            require(closed)
            val raw=value.toString()
            val unquoted=raw.removePrefix("'")
            val prefixed=raw.startsWith("'")&&(unquoted.trimStart().firstOrNull() in listOf('=','+','-','@','\'')||unquoted.firstOrNull() in listOf('\t','\r','\n'))
            row+=if(prefixed)unquoted else raw
            if(i==text.length){rows+=row;break}
            when(text[i++]){
                ','->require(i<text.length)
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
            text.startsWith("{")->ManagementDocument.decode(text).let{require(it.trash.isEmpty()){ "Only active-contact JSON exports are importable" };it.rows}
            text.startsWith("BEGIN:VCARD",true)->parseVcard(text)
            else->parseCsv(text)
        }.also { require(it.size<=10000) }
    }
}
