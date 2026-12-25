package com.grapsee.contacts

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.InputStream
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class MgConfirmation(val title:String,val detail:String,val action:String,val run:()->Unit)
private data class MgBackup(val file:File,val count:Int?,val date:Long)
private const val MAX_CONTACT_BYTES=12*1024*1024
private fun InputStream.boundedText():String {
    val buffer=ByteArray(8192); val out=java.io.ByteArrayOutputStream()
    while(true){val count=read(buffer);if(count<0)break;require(out.size()+count<=MAX_CONTACT_BYTES);out.write(buffer,0,count)}
    return Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
}
private fun backupFolder(ctx:Context)=File(ctx.noBackupFilesDir,"contacts-local-backups")
private fun loadBackups(ctx:Context):List<MgBackup> = backupFolder(ctx).listFiles()
    ?.filter{it.isFile && it.name.endsWith(".json")}
    ?.map{file -> MgBackup(file,runCatching{file.inputStream().use{LocalContactFiles.parse(it.boundedText())}.size}.getOrNull(),file.lastModified())}
    ?.sortedByDescending{it.date}.orEmpty()
private fun makeBackup(ctx:Context,rows:List<Contact>){
    val folder=backupFolder(ctx);check(folder.exists()||folder.mkdirs())
    check((folder.listFiles()?.count{it.name.endsWith(".json")}?:0)<20){"Backup limit"}
    val raw=ContactDocument.encode(rows).toByteArray(Charsets.UTF_8);require(raw.size<=MAX_CONTACT_BYTES)
    val file=AtomicFile(File(folder,"grapsee_contacts_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.json"))
    val stream=file.startWrite()
    try{stream.write(raw);file.finishWrite(stream)}catch(e:Exception){file.failWrite(stream);throw e}
}
private data class MgExport(val mime:String,val name:String,val bytes:ByteArray)

/** Page-local review state, retained by the app only for this running session.
 * No selected contact IDs, duplicate keys or review state enter an Android Bundle. */
internal class ManagementPageState {
    val scroll=LazyListState()
    val comparisonScroll=LazyListState()
    var comparisonUnavailable by mutableStateOf(false)
    var comparison by mutableStateOf<String?>(null)
    var ignored by mutableStateOf(setOf<String>())
    var selected by mutableStateOf(setOf<String>())
    val comparisonOpen get()=comparison!=null||comparisonUnavailable
    fun closeComparison(){comparison=null;comparisonUnavailable=false}
    fun clearReview(){closeComparison();ignored=emptySet();selected=emptySet()}
    fun retainCurrent(groupKeys:Set<String>,trashIds:Set<String>){
        ignored=ignored.intersect(groupKeys);selected=selected.intersect(trashIds)
        if(comparison?.let{it !in groupKeys}==true){comparison=null;comparisonUnavailable=true}
    }
}

@Composable
internal fun ContactsManagement(vm:BookModel,page:String,back:()->Unit,navigate:(String)->Unit,edit:(Contact)->Unit,metadata:PeopleMetadata,onSubpageChanged:(Boolean)->Unit={},pageState:ManagementPageState?=null){
    val p=homeColors();val context=LocalContext.current;val scope=rememberCoroutineScope()
    var confirmation by remember(page){mutableStateOf<MgConfirmation?>(null)}
    var info by remember(page){mutableStateOf<String?>(null)}
    val fallback=remember(page){ManagementPageState()}
    val review=pageState?:fallback
    SideEffect{onSubpageChanged(review.comparisonOpen)}
    var backups by remember{mutableStateOf<List<MgBackup>>(emptyList())}
    var backupOptions by remember(page){mutableStateOf<MgBackup?>(null)}
    var fileBusy by remember{mutableStateOf(false)}
    var exporting by remember{mutableStateOf<MgExport?>(null)}
    val busy=vm.loading||fileBusy
    BackHandler(enabled=review.comparisonOpen||busy){if(!busy)review.closeComparison()}
    val refreshBackups:()->Unit={scope.launch{backups=withContext(Dispatchers.IO){loadBackups(context)}};Unit}
    LaunchedEffect(page){if(page=="import")backups=withContext(Dispatchers.IO){loadBackups(context)}}
    fun previewImport(incoming:List<Contact>){
        if(incoming.isEmpty()){info="The chosen file contains no contacts.";return}
        confirmation=MgConfirmation("Import ${incoming.size} contacts?","Entries will be added only to the private Grapsee address book. Existing records are never overwritten; exact duplicates are skipped. Imported copies receive new identifiers and do not overwrite labels or pinned slots.","Import"){
            val latest=ManagedBook(vm.rows,vm.trash)
            val next=LocalManagement.appendImport(latest,incoming)
            vm.commitManaged(next){info="${next.rows.size-latest.rows.size} new contacts added. Existing contacts are unchanged."}
        }
    }
    val importPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null){
            fileBusy=true;scope.launch{
                try{val incoming=withContext(Dispatchers.IO){context.contentResolver.openInputStream(uri)?.use{LocalContactFiles.parse(it.boundedText())}?:error("No file")};previewImport(incoming)}
                catch(_:Exception){info="This file could not be imported safely. Use a supported vCard with at most two phone/email values, Grapsee CSV or Grapsee JSON backup. Unsupported fields, structured details or malformed data are rejected rather than silently discarded."}
                finally{fileBusy=false}
            }
        }
    }
    fun finishExport(uri:Uri?){
        val request=exporting;exporting=null
        if(uri==null)return
        if(request==null){info="Export was interrupted. The selected file may be empty; start the export again.";return}
        fileBusy=true;scope.launch{
            try{withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"w")?.use{it.write(request.bytes)}?:error("No destination")}
                info="File saved to the destination you chose. Keep it private."}
            catch(_:Exception){info="Could not finish writing the file. The selected destination may contain an incomplete file."}
            finally{fileBusy=false}
        }
    }
    val vcardPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vcard"),::finishExport)
    val csvPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv"),::finishExport)
    val jsonPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"),::finishExport)
    fun export(kind:String){
        val rows=vm.rows.toList()
        confirmation=MgConfirmation("Export ${rows.size} contacts?","Your active private contacts will be written as an unencrypted $kind file to a destination you select. Labels, pinned slots, My Card selection, Trash and device contacts are not included. JSON preserves every supported contact field; other apps may not preserve Grapsee's custom vCard fields.","Choose file"){
            fileBusy=true;scope.launch{
                try{
                    val raw=withContext(Dispatchers.IO){
                        when(kind){"CSV"->LocalContactFiles.csv(rows);"JSON"->ContactDocument.encode(rows);else->LocalContactFiles.vcard(rows)}
                            .toByteArray(Charsets.UTF_8).also{require(it.size<=MAX_CONTACT_BYTES)}
                    }
                    val suffix=when(kind){"CSV"->"csv";"JSON"->"json";else->"vcf"}
                    exporting=MgExport(when(kind){"CSV"->"text/csv";"JSON"->"application/json";else->"text/vcard"},"grapsee_contacts.$suffix",raw)
                    when(kind){"CSV"->csvPicker.launch(exporting!!.name);"JSON"->jsonPicker.launch(exporting!!.name);else->vcardPicker.launch(exporting!!.name)}
                }catch(_:Exception){exporting=null;info="Export could not be prepared safely. Try an active-contact JSON export for unsupported vCard text, or reduce the size below 12 MiB."}
                finally{fileBusy=false}
            }
        }
    }
    fun mergeable(g:DuplicateGroup):Boolean = LocalManagement.mergeCandidate(g)!=null &&
        g.rows.none { metadata.localGroups(it.id).isNotEmpty() || it.id in metadata.pins(false) || it.id==vm.device.localCard }
    fun merge(groups:List<DuplicateGroup>){
        val count=groups.sumOf { it.rows.size-1 }
        if(count==0)return
        confirmation=MgConfirmation("Merge ${groups.size} duplicate groups?","Only matching contacts without conflicting fields, labels, pinned slots or My Card assignments will merge. ${count} removed donor records can be restored separately from Recently Deleted for 30 days. Restoring a donor does not undo the merged contact.","Merge"){
            try{require(groups.all(::mergeable));vm.commitManaged(LocalManagement.merge(ManagedBook(vm.rows,vm.trash),groups)){review.closeComparison();info="Duplicates merged."}}
            catch(_:Exception){info="These contacts changed or contain conflicting fields. Review them again."}
        }
    }
    fun restore(ids:Set<String>){
        if(ids.isEmpty())return
        confirmation=MgConfirmation("Restore ${ids.size} contacts?","Restore separate records to your private address book. Existing active contacts are not overwritten. Restoring a previously merged donor does not undo the merge.","Restore"){
            vm.commitManaged(LocalManagement.restore(ManagedBook(vm.rows,vm.trash),ids)){review.selected=emptySet()}
        }
    }
    fun purge(ids:Set<String>){
        if(ids.isEmpty())return
        confirmation=MgConfirmation("Permanently delete ${ids.size} contacts?","These records will be removed from Recently Deleted and cannot be restored in the app. Previously created backups and exported files are not affected.","Delete permanently"){
            val actual=vm.trash.map{it.contact.id}.toSet().intersect(ids)
            vm.commitManaged(LocalManagement.purge(ManagedBook(vm.rows,vm.trash),actual)){metadata.forgetPrivateIds(actual);vm.device.clearLocalCardIf(actual);review.selected=emptySet()}
        }
    }
    val scanned=remember(vm.rows){LocalManagement.scan(vm.rows)}
    val groups=scanned.filterNot{it.key in review.ignored}
    val eligible=groups.filter(::mergeable)
    val currentTrash=LocalManagement.activeTrash(vm.trash).sortedByDescending{it.deletedAt}
    val actualIds=currentTrash.mapTo(mutableSetOf()){it.contact.id};val chosen=review.selected.intersect(actualIds)
    LaunchedEffect(scanned,actualIds,vm.readable){
        if(vm.readable)review.retainCurrent(scanned.mapTo(mutableSetOf()){it.key},actualIds)
        else review.clearReview()
    }
    val title=when(page){"duplicates"->"Merge & Fix Duplicates";"import"->"Import, Export & Backup";else->"Recently Deleted"}
    val compared=review.comparison?.let{key->groups.firstOrNull{it.key==key}}
    if(review.comparisonOpen){
        PeopleToolPage("Compare duplicate contacts","Private Grapsee contacts",p,{if(!busy)review.closeComparison()},"duplicate-comparison-page",scrollState=review.comparisonScroll,backEnabled=!busy){
            if(compared==null)item{MgCard(p){Text("These records are no longer a matching duplicate group. Return to the scan to review the current address book.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
            else{
                item{MgCard(p,p.pill){Column(Modifier.padding(14.dp)){
                    Text(compared.reason,color=p.ink,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                    Text("${compared.rows.size} possible duplicates. Review saved values before merging.",color=p.muted,fontSize=13.sp)
                }}}
                compared.rows.forEachIndexed{i,c->
                    item(key="compare:"+c.id){
                        MgCaption("CONTACT ${i+1}",p)
                        Spacer(Modifier.height(6.dp))
                        MgCard(p){
                            MgPerson(c,p)
                            MgDivider(p)
                            val fields=listOf("Name" to c.name,"Phone" to c.phone,"Alternate phone" to c.secondaryPhone,
                                "Email" to c.email,"Alternate email" to c.secondaryEmail,"Organization" to c.organization,
                                "Title" to c.title,"Department" to c.department,"Birthday" to c.birthday,"Website" to c.website,
                                "Address" to c.address,"Notes" to c.note,"Favorite" to if(c.favorite)"Yes"else"No",
                                "Labels" to metadata.localGroups(c.id).sorted().joinToString(", "),
                                "Speed dial" to if(c.id in metadata.pins(false))"Pinned"else"Not pinned",
                                "My Card" to if(c.id==vm.device.localCard)"Selected"else"Not selected")
                            fields.forEachIndexed{index,(label,value)->
                                Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=7.dp)){
                                    Text(label,color=p.muted,fontSize=11.sp)
                                    Text(value.ifBlank{"Not set"},color=p.ink,fontSize=14.sp)
                                }
                                if(index<fields.lastIndex)MgDivider(p)
                            }
                            MgDivider(p)
                            TextButton(enabled=!busy,onClick={edit(c)},modifier=Modifier.fillMaxWidth()){Text("Edit ${c.name}",color=p.cobalt)}
                        }
                    }
                }
                val can=mergeable(compared)
                item{MgCard(p,p.card){
                    Column(Modifier.padding(14.dp)){
                        Text(if(can)"No conflicting fields found"else"Manual review required",fontSize=15.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                        Text(if(can)"A merge preserves compatible fields. Removed donors remain recoverable separately; restoring a donor does not undo the merge."
                            else "Conflicting, ambiguous, pinned, labeled or My Card records cannot be merged automatically. Edit or keep them separately.",fontSize=13.sp,color=p.muted)
                        if(can){Spacer(Modifier.height(10.dp));Button(enabled=!busy,onClick={merge(listOf(compared))},modifier=Modifier.fillMaxWidth()){Text("Merge contacts")}}
                    }
                }}
                item{TextButton(enabled=!busy,onClick={review.closeComparison()},modifier=Modifier.fillMaxWidth()){Text("Return to duplicate groups",color=p.cobalt)}}
            }
        }
    }else Column(Modifier.fillMaxSize().background(p.canvas).testTag("management-$page-page")) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=5.dp,vertical=5.dp)){
            val stacked=maxWidth<330.dp||LocalDensity.current.fontScale>1.2f
            val actions:@Composable RowScope.()->Unit={
            when(page){
                "duplicates"->IconTap("refresh","Rescan duplicates",p.ink,enabled=!busy){review.ignored=emptySet()}
                "import"->IconTap("info","Backup information",p.ink,enabled=!busy){info="Local snapshots contain active private contacts only; they do not survive uninstall or clearing app data and do not include labels, pinned slots, My Card or Trash. Export JSON to a separately chosen file for a durable copy. Grapsee cloud sync, SIM access and secure-link sharing are unavailable."}
                else->TextButton(enabled=!busy&&actualIds.isNotEmpty(),onClick={purge(actualIds)}){Text("Empty Trash",color=if(actualIds.isEmpty())p.muted else Color(0xffb83536),fontWeight=FontWeight.Medium,fontSize=13.sp)}
            }
            IconTap("more","More management options",p.ink,enabled=!busy){navigate("manage")}
            }
            Column(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                    IconTap("back","Back",p.ink,enabled=!busy,action=back)
                    Text(title,Modifier.weight(1f),fontSize=18.sp,lineHeight=23.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                    if(!stacked)actions.invoke(this)
                }
                if(stacked)Row(Modifier.fillMaxWidth().padding(start=48.dp),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically,content=actions)
            }
        }
        HorizontalDivider(thickness=.7.dp,color=p.rule)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth(),color=p.cobalt)
        LazyColumn(Modifier.fillMaxWidth().weight(1f),state=review.scroll,contentPadding=PaddingValues(start=15.dp,end=15.dp,top=12.dp,bottom=20.dp),verticalArrangement=Arrangement.Top){
            when(page){
                "duplicates"->{
                    item{
                        MgCard(p,if(contactsDarkTheme())Color(0xff202b3c)else Color(0xfff2f5fa),
                            modifier=Modifier.padding(bottom=10.dp),borderColor=if(contactsDarkTheme())p.rule else Color(0xffc8d3e5)){
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=7.dp)){
                                val stacked=maxWidth<310.dp||LocalDensity.current.fontScale>1.25f
                                val summary:@Composable ()->Unit={
                                    Row(verticalAlignment=Alignment.CenterVertically){
                                        Glyph("merge",p.cobalt,29);Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)){
                                            Text("${groups.sumOf{it.rows.size}} Duplicate Contacts Found",color=p.ink,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                                            Text("Private address book scan • ${groups.size} groups",fontSize=11.5.sp,color=p.muted)
                                        }
                                    }
                                }
                                val mergeAction:@Composable ()->Unit={
                                    Column(horizontalAlignment=Alignment.CenterHorizontally){
                                        MgButton("Merge All (${eligible.sumOf{it.rows.size}})",p,!busy&&eligible.isNotEmpty()){merge(eligible)}
                                        Text(if(eligible.isEmpty())"No safe automatic merges"else"${eligible.size} groups • saves ${eligible.sumOf{it.rows.size-1}}",fontSize=10.sp,color=p.muted)
                                    }
                                }
                                if(stacked)Column{summary();Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){mergeAction()}}
                                else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                    Box(Modifier.weight(1f)){summary()};Spacer(Modifier.width(5.dp));mergeAction()
                                }
                            }
                        }
                    }
                    item{MgCaption("DUPLICATE GROUPS TO REVIEW (${groups.size})",p)}
                    if(groups.isEmpty())item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){Text("No duplicates to review in your private address book.",Modifier.padding(16.dp),fontSize=13.sp,color=p.muted)}}
                    items(groups,key={it.key}){g->
                        val number=groups.indexOf(g)+1;val candidate=mergeable(g)
                        MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=3.dp)){
                                val stacked=maxWidth<280.dp||LocalDensity.current.fontScale>1.2f
                                val heading="Duplicate group $number • ${g.reason}"
                                if(stacked)Column(Modifier.fillMaxWidth()){
                                    Text(heading,Modifier.padding(top=5.dp),fontSize=12.sp,fontWeight=FontWeight.Medium,color=p.ink)
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){MgButton("Merge",p,!busy&&candidate){merge(listOf(g))}}
                                }else Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(heading,Modifier.weight(1f),fontSize=12.sp,fontWeight=FontWeight.Medium,color=p.ink)
                                    MgButton("Merge",p,!busy&&candidate){merge(listOf(g))}
                                }
                            }
                            MgDivider(p)
                            g.rows.forEach{c->MgPerson(c,p)}
                            MgDivider(p)
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=5.dp)){
                                val stacked=maxWidth<285.dp||LocalDensity.current.fontScale>1.25f
                                val compare:@Composable (Modifier)->Unit={modifier->
                                    TextButton(modifier=modifier,enabled=!busy,onClick={review.comparisonUnavailable=false;review.comparison=g.key;scope.launch{review.comparisonScroll.scrollToItem(0)}}){Text("View detail comparison",fontSize=11.sp,color=p.ink)}
                                }
                                val ignore:@Composable (Modifier)->Unit={modifier->
                                    TextButton(modifier=modifier,enabled=!busy,onClick={review.ignored=review.ignored+g.key}){Text("Ignore",fontSize=11.sp,color=p.ink)}
                                }
                                if(stacked)Column(Modifier.fillMaxWidth()){compare(Modifier.fillMaxWidth());ignore(Modifier.fillMaxWidth())}
                                else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){compare(Modifier);ignore(Modifier)}
                            }
                        }
                    }
                    item{MgCaption("OTHER RECOMMENDATIONS",p)}
                    item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                        MgRow("warning","Incomplete Contacts (${vm.rows.count{it.phone.isBlank()&&it.email.isBlank()}})","Review contacts missing phone and email",p,"Fix"){
                            val first=vm.rows.firstOrNull{it.phone.isBlank()&&it.email.isBlank()}
                            if(first==null)info="No incomplete contacts found." else edit(first)
                        }
                        MgDivider(p,42.dp)
                        MgRow("check","Format Phone Numbers","Review number formats without rewriting saved text",p,"Review"){info="Phone values remain exactly as entered. Open a contact to edit its country code manually."}
                        MgDivider(p,42.dp)
                        MgRow("person","Rarely Contacted","Call history is not available to Contacts",p,"Unavailable"){info="Contacts does not request call history or record calls."}
                    }}
                }
                "import"->{
                    item{MgCaption("CLOUD BACKUP & SYNC",p)}
                    item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                        MgRow("cloud-off","Auto-Backup to Grapsee Cloud","Cloud service not connected",p,chevron=false,trailing={MgOffSwitch(p)}){info="Cloud backup is not available. Use Create Local Backup."}
                        MgDivider(p,42.dp);MgRow("refresh","Sync Status","Offline • no connected devices",p,chevron=false,trailing={MgButton("Sync Now",p,false,outlined=true){}}){info="No background synchronization is enabled."}
                        MgDivider(p,42.dp);MgRow("shield","End-to-End Encryption","No cloud keys configured",p,"Keys"){info="Private local storage uses Android app access controls; exports and backups are not claimed to be end-to-end encrypted."}
                    }}
                    item{MgCaption("IMPORT CONTACTS",p)}
                    item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                        MgRow("import-vcard","Import from .vcf File","Load contacts from a supported vCard / VCF file",p){if(!busy)importPicker.launch(arrayOf("text/vcard","text/x-vcard","application/octet-stream","text/plain"))}
                        MgDivider(p,42.dp);MgRow("sim","Import from SIM Card","SIM access not available",p){info="Grapsee Contacts does not request SIM access."}
                        MgDivider(p,42.dp);MgRow("folder","Import from Device Storage","Choose Grapsee CSV, JSON or vCard",p){if(!busy)importPicker.launch(arrayOf("*/*"))}
                        MgDivider(p,42.dp);MgRow("groups","Migrate from Other Accounts","Account migration unavailable; choose an exported file",p){info="No account sign-in or remote migration is available."}
                    }}
                    item{MgCaption("EXPORT CONTACTS",p)}
                    item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                        MgRow("export-vcard","Export to .vcf (vCard)","Export all ${vm.rows.size} private contacts",p){if(!busy)export("vCard")}
                        MgDivider(p,42.dp);MgRow("csv","Export to CSV Spreadsheet","Export readable table format",p){if(!busy)export("CSV")}
                        MgDivider(p,42.dp);MgRow("file","Export Private JSON Backup","Durable copy of active contact fields (no labels or Trash)",p){if(!busy)export("JSON")}
                        MgDivider(p,42.dp);MgRow("share","Share All Contacts","Remote secure links not available",p){info="Use an explicit file export; Grapsee never automatically sends contacts."}
                        MgDivider(p,42.dp);MgRow("sim","Export to SIM Card","SIM export not available",p){info="No SIM writing permission is requested."}
                    }}
                    item{
                        Row(verticalAlignment=Alignment.CenterVertically){
                            MgCaption("LOCAL BACKUP HISTORY",p,Modifier.weight(1f))
                            MgButton("Create Backup",p,!busy){
                                val rows=vm.rows.toList()
                                confirmation=MgConfirmation("Create local backup?","Save ${rows.size} private contacts in a local, unencrypted app-private backup of contact fields. Labels/pinned slots and Trash are not included. No network is used.","Create"){
                                    fileBusy=true;scope.launch{
                                        try{withContext(Dispatchers.IO){makeBackup(context,rows)};refreshBackups();info="Local backup created."}
                                        catch(_:Exception){info="Could not create backup. Up to 20 local backups are supported."}
                                        finally{fileBusy=false}
                                    }
                                }
                            }
                        }
                    }
                    if(backups.isEmpty())item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){Text("No private local backups yet.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
                    itemsIndexed(backups,key={_,it->it.file.name}){i,snapshot->
                        Column{
                            Column(Modifier.fillMaxWidth().contactCardSegment(p,i==0,i==backups.lastIndex)){
                                if(i>0)MgDivider(p,42.dp)
                                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=3.dp)){
                                    val stacked=maxWidth<290.dp||LocalDensity.current.fontScale>1.2f
                                    val filename:@Composable (Modifier)->Unit={modifier->
                                        Row(modifier.heightIn(min=48.dp).clickable(enabled=!busy,role=Role.Button){backupOptions=snapshot}
                                            .semantics{contentDescription="Backup options: "+snapshot.file.name},verticalAlignment=Alignment.CenterVertically){
                                            Glyph("backup-history",p.ink,19);Spacer(Modifier.width(9.dp))
                                            Column(Modifier.weight(1f).padding(vertical=5.dp)){
                                                Text(snapshot.file.name,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold,maxLines=if(stacked)Int.MAX_VALUE else 1,overflow=if(stacked)TextOverflow.Clip else TextOverflow.Ellipsis)
                                                Text("${DateFormat.getDateInstance().format(Date(snapshot.date))} • ${snapshot.file.length()/1024} KB • ${snapshot.count?.let{"$it contacts"} ?: "Unreadable backup"}",color=p.muted,fontSize=11.sp)
                                            }
                                        }
                                    }
                                    val restoreAction:@Composable ()->Unit={
                                        MgButton("Restore",p,!busy&&snapshot.count!=null,outlined=true){
                                            fileBusy=true;scope.launch{
                                                try{val incoming=withContext(Dispatchers.IO){snapshot.file.inputStream().use{LocalContactFiles.parse(it.boundedText())}};previewImport(incoming)}
                                                catch(_:Exception){info="Backup is unreadable. Nothing was changed."}
                                                finally{fileBusy=false}
                                            }
                                        }
                                    }
                                    if(stacked)Column(Modifier.fillMaxWidth()){
                                        filename(Modifier.fillMaxWidth())
                                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){restoreAction()}
                                    }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        filename(Modifier.weight(1f));restoreAction()
                                    }
                                }
                            }
                            if(i==backups.lastIndex)Spacer(Modifier.height(10.dp))
                        }
                    }
                }
                else->{
                    item{MgCard(p,if(contactsDarkTheme())p.card else Color(0xfffff9f1),modifier=Modifier.padding(bottom=10.dp)){
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)){
                            val stacked=maxWidth<285.dp||LocalDensity.current.fontScale>1.2f
                            val summary:@Composable (Modifier)->Unit={modifier->
                                Row(modifier,verticalAlignment=Alignment.CenterVertically){
                                    Glyph("trash",p.muted,28);Spacer(Modifier.width(11.dp))
                                    Column(Modifier.weight(1f)){
                                        Text("Items expire after 30 days",fontSize=14.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                                        Spacer(Modifier.height(5.dp));Text("Currently storing ${currentTrash.size} contacts deleted from your private Grapsee address book. Expired records are removed when the book is reopened or saved. Backups are separate.",fontSize=12.sp,color=p.muted)
                                    }
                                }
                            }
                            val restoreAll:@Composable ()->Unit={TextButton(enabled=!busy&&actualIds.isNotEmpty(),onClick={restore(actualIds)}){Text("Restore All",color=if(actualIds.isEmpty())p.muted else p.cobalt,fontSize=12.sp)}}
                            if(stacked)Column(Modifier.fillMaxWidth()){summary(Modifier.fillMaxWidth());Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){restoreAll()}}
                            else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){summary(Modifier.weight(1f));restoreAll()}
                        }
                    }}
                    item{Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text("${currentTrash.size} items",Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        Checkbox(actualIds.isNotEmpty()&&chosen==actualIds,{review.selected=if(it)actualIds else emptySet()},enabled=!busy&&actualIds.isNotEmpty())
                        Text("Select all",fontSize=13.sp,color=p.ink)
                    }}
                    if(currentTrash.isEmpty())item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){Text("No recently deleted contacts.",Modifier.padding(16.dp),color=p.muted,fontSize=13.sp)}}
                    itemsIndexed(currentTrash,key={_,it->it.contact.id}){i,entry->
                        val c=entry.contact
                        Column(Modifier.fillMaxWidth().contactCardSegment(p,i==0,i==currentTrash.lastIndex)){
                            if(i>0)MgDivider(p)
                            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=62.dp).padding(end=4.dp),contentAlignment=Alignment.CenterStart){
                                val stacked=maxWidth<305.dp||LocalDensity.current.fontScale>1.2f
                                val details:@Composable (Modifier)->Unit={modifier->
                                    Row(modifier,verticalAlignment=Alignment.CenterVertically){
                                        MgSelectionRing(c.id in chosen,!busy,p,"Select ${c.name}"){yes->review.selected=if(yes)review.selected+c.id else review.selected-c.id}
                                        HomeAvatar(Entry(c),p,36);Spacer(Modifier.width(9.dp))
                                        BoxWithConstraints(Modifier.weight(1f).padding(vertical=7.dp)){
                                            val inline=maxWidth>=170.dp&&LocalDensity.current.fontScale<=1.2f
                                            val badge:@Composable ()->Unit={
                                                Text("${LocalManagement.daysLeft(entry)} days left",Modifier.clip(RoundedCornerShape(5.dp))
                                                    .background(if(contactsDarkTheme())p.header else Color(0xfff2efe8)).padding(horizontal=5.dp,vertical=3.dp),fontSize=10.sp,color=p.ink)
                                            }
                                            Column{
                                                if(inline)Row(verticalAlignment=Alignment.CenterVertically){
                                                    Text(c.name,Modifier.weight(1f),fontSize=14.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                                                    Spacer(Modifier.width(5.dp));badge()
                                                }else Text(c.name,fontSize=14.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                                                Text("${c.phone.ifBlank{c.email}.ifBlank{"Contact"}} • Deleted ${((System.currentTimeMillis()-entry.deletedAt).coerceAtLeast(0)/LocalManagement.DAY)} days ago",fontSize=11.5.sp,color=p.muted)
                                                if(!inline){Spacer(Modifier.height(3.dp));badge()}
                                            }
                                        }
                                    }
                                }
                                val restoreAction:@Composable ()->Unit={IconTap("restore","Restore ${c.name}",p.muted,!busy,glyphSize=20){restore(setOf(c.id))}}
                                if(stacked)Column(Modifier.fillMaxWidth()){details(Modifier.fillMaxWidth());Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){restoreAction()}}
                                else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){details(Modifier.weight(1f));restoreAction()}
                            }
                        }
                    }
                    item{Spacer(Modifier.height(if(currentTrash.isEmpty())18.dp else 42.dp))}
                    item{MgCard(p,modifier=Modifier.padding(bottom=10.dp)){
                        MgRow("restore","Bulk Restore Selected","Return selected private contacts to your address book",p){if(!busy)restore(chosen)}
                        MgDivider(p,42.dp);MgRow("trash","Permanently Delete Selected","Erase selected items immediately",p){if(!busy)purge(chosen)}
                    }}
                }
            }
            item{Text("PRIVATE GRAPSEE ADDRESS BOOK",fontSize=10.sp,color=p.muted,modifier=Modifier.padding(vertical=4.dp))}
            item{BoxWithConstraints(Modifier.fillMaxWidth()){
                val routes=listOf("duplicates" to "Duplicates","import" to "Backup","trash" to "Trash")
                if(maxWidth<300.dp||LocalDensity.current.fontScale>1.2f)Column(Modifier.fillMaxWidth()){
                    routes.forEach{(key,name)->TextButton(modifier=Modifier.fillMaxWidth(),onClick={navigate(key)},enabled=!busy&&key!=page){Text(name,fontSize=12.sp)}}
                }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                    routes.forEach{(key,name)->TextButton(onClick={navigate(key)},enabled=!busy&&key!=page,modifier=Modifier.weight(1f)){Text(name,fontSize=12.sp)}}
                }
            }}
        }
    }
    backupOptions?.let{snapshot->TactileSheet("Backup options",p,{backupOptions=null}){
        Text(snapshot.file.name,color=p.ink,fontSize=14.sp)
        Text("Private local snapshot · ${snapshot.count?.let{"$it contacts"}?:"Unreadable backup"}",color=p.muted,fontSize=12.sp)
        SheetRow("trash","Delete backup","Remove only this backup file",p){
            backupOptions=null
            confirmation=MgConfirmation("Delete local backup?","This permanently removes this backup file, not the live address book.","Delete"){
                fileBusy=true;scope.launch{
                    try{val ok=withContext(Dispatchers.IO){snapshot.file.delete()};refreshBackups();if(!ok)info="Could not delete the backup."}
                    catch(_:Exception){info="Could not delete the backup."}
                    finally{fileBusy=false}
                }
            }
        }
    }}
    confirmation?.let{c->TactileSheet(c.title,p,{confirmation=null}){
        Text(c.detail,fontSize=13.sp,color=p.muted)
        Button(enabled=!busy,onClick={confirmation=null;c.run()},modifier=Modifier.fillMaxWidth()){Text(c.action)}
    }}
    info?.let{message->TactileSheet("Contacts",p,{info=null}){Text(message,color=p.ink,fontSize=14.sp)}}

}
@Composable private fun MgCaption(text:String,p:HomeColors,modifier:Modifier=Modifier)=Text(text,modifier.padding(top=5.dp,bottom=8.dp),fontSize=11.sp,color=p.muted,fontWeight=FontWeight.Medium)
@Composable private fun MgCard(p:HomeColors,tint:Color=p.row,modifier:Modifier=Modifier,borderColor:Color=p.rule,content:@Composable ColumnScope.()->Unit){
    val shape=RoundedCornerShape(11.dp)
    Column(modifier.fillMaxWidth().shadow(2.dp,shape).clip(shape).background(tint).border(.8.dp,borderColor,shape),content=content)
}
@Composable private fun MgDivider(p:HomeColors,inset:androidx.compose.ui.unit.Dp=0.dp)=HorizontalDivider(Modifier.padding(start=inset),color=p.rule,thickness=0.7.dp)
/** A visually compact pill inside a full 48dp actionable region. */
@Composable private fun MgButton(title:String,p:HomeColors,enabled:Boolean,outlined:Boolean=false,action:()->Unit){
    val dark=contactsDarkTheme()
    val cobalt=if(dark)p.cobalt else Color(0xff215dd5)
    val label=if(!enabled)p.muted else if(outlined)cobalt else if(dark)Color(0xff151b24)else Color.White
    Box(Modifier.heightIn(min=48.dp).widthIn(min=48.dp).clickable(enabled=enabled,role=Role.Button,onClick=action),contentAlignment=Alignment.Center){
        val shape=RoundedCornerShape(8.dp)
        Box(Modifier.heightIn(min=27.dp).clip(shape).background(if(outlined)Color.Transparent else if(enabled)cobalt else p.header)
            .then(if(outlined)Modifier.border(1.dp,if(enabled)cobalt else p.rule,shape)else Modifier)
            .padding(horizontal=10.dp,vertical=4.dp),contentAlignment=Alignment.Center){
            Text(title,color=label,fontSize=12.sp,lineHeight=16.sp,fontWeight=FontWeight.Medium)
        }
    }
}
@Composable private fun MgOffSwitch(p:HomeColors){
    Box(Modifier.width(43.dp).height(24.dp).clip(RoundedCornerShape(20.dp)).background(p.rule)
        .semantics{contentDescription="Cloud backup unavailable, off"}.padding(3.dp),contentAlignment=Alignment.CenterStart){
        Box(Modifier.size(18.dp).clip(CircleShape).background(p.row))
    }
}
@Composable private fun MgSelectionRing(checked:Boolean,enabled:Boolean,p:HomeColors,label:String,change:(Boolean)->Unit){
    Box(Modifier.size(48.dp).toggleable(checked,enabled=enabled,role=Role.Checkbox,onValueChange=change)
        .semantics{contentDescription=label},contentAlignment=Alignment.Center){
        Box(Modifier.size(16.dp).clip(CircleShape).background(if(checked)p.cobalt else Color.Transparent)
            .border(1.2.dp,if(checked)p.cobalt else if(enabled)p.muted else p.rule,CircleShape),contentAlignment=Alignment.Center){
            if(checked)Glyph("check",if(contactsDarkTheme())Color(0xff151b24)else Color.White,12)
        }
    }
}
@Composable private fun MgPerson(c:Contact,p:HomeColors){
    Row(Modifier.fillMaxWidth().heightIn(min=37.dp).padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        HomeAvatar(Entry(c),p,25);Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)){
            Text(c.name,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
            Text(listOf(c.phone.ifBlank{c.email},c.organization).filter{it.isNotBlank()}.joinToString(" • "),color=p.muted,fontSize=11.sp)
        }
    }
}
@Composable private fun MgRow(icon:String,title:String,subtitle:String,p:HomeColors,end:String?=null,
    chevron:Boolean=true,trailing:(@Composable RowScope.()->Unit)?=null,action:()->Unit){
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button,onClick=action).padding(horizontal=14.dp,vertical=5.dp),contentAlignment=Alignment.CenterStart){
        val inline=maxWidth>=280.dp&&LocalDensity.current.fontScale<=1.2f
        val stacked=trailing!=null&&!inline
        Column(Modifier.fillMaxWidth()){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Glyph(icon,p.ink,18);Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)){
                    Text(title,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                    Text(subtitle,color=p.muted,fontSize=11.5.sp,lineHeight=15.sp)
                    if(!inline&&!end.isNullOrBlank())Text(end,color=p.muted,fontSize=11.sp)
                }
                if(inline&&end!=null){Spacer(Modifier.width(7.dp));Text(end,color=p.muted,fontSize=11.sp)}
                if(!stacked&&trailing!=null){Spacer(Modifier.width(5.dp));trailing.invoke(this)}
                if(chevron){Spacer(Modifier.width(5.dp));Glyph("chevron",p.muted,16)}
            }
            if(stacked&&trailing!=null)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){trailing.invoke(this)}
        }
    }
}
