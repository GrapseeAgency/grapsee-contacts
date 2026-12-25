package com.grapsee.contacts

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
private data class MgBackup(val file:File,val count:Int,val date:Long)
private const val MAX_CONTACT_BYTES=12*1024*1024
private fun InputStream.boundedText():String {
    val buffer=ByteArray(8192); val out=java.io.ByteArrayOutputStream()
    while(true){val count=read(buffer);if(count<0)break;require(out.size()+count<=MAX_CONTACT_BYTES);out.write(buffer,0,count)}
    return out.toByteArray().toString(Charsets.UTF_8)
}
private fun backupFolder(ctx:Context)=File(ctx.noBackupFilesDir,"contacts-local-backups")
private fun loadBackups(ctx:Context):List<MgBackup> = backupFolder(ctx).listFiles()
    ?.filter{it.isFile && it.name.endsWith(".json") && it.length()<=MAX_CONTACT_BYTES}
    ?.mapNotNull{ file->runCatching{MgBackup(file,file.inputStream().use{ContactDocument.decode(it.boundedText())}.size,file.lastModified())}.getOrNull()}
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

@Composable
internal fun ContactsManagement(vm:BookModel,page:String,back:()->Unit,navigate:(String)->Unit,edit:(Contact)->Unit,metadata:PeopleMetadata){
    val p=homeColors();val context=LocalContext.current;val scope=rememberCoroutineScope()
    var confirmation by remember(page){mutableStateOf<MgConfirmation?>(null)}
    var info by remember(page){mutableStateOf<String?>(null)}
    var comparison by remember(page){mutableStateOf<DuplicateGroup?>(null)}
    var managementMenu by remember{mutableStateOf(false)}
    var ignored by remember{mutableStateOf(setOf<String>())}
    var selected by remember{mutableStateOf(setOf<String>())}
    var backups by remember{mutableStateOf<List<MgBackup>>(emptyList())}
    var fileBusy by remember{mutableStateOf(false)}
    var exporting by remember{mutableStateOf<MgExport?>(null)}
    val book=ManagedBook(vm.rows,vm.trash)
    val busy=vm.loading||fileBusy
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
                catch(_:Exception){info="This file could not be imported safely. Use a supported vCard with at most two phone/email values, Grapsee CSV or Grapsee JSON backup. Unsupported fields or malformed data are not silently discarded."}
                finally{fileBusy=false}
            }
        }
    }
    val vcardPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vcard")){uri:Uri?->
        val request=exporting;exporting=null
        if(uri!=null&&request!=null){fileBusy=true;scope.launch{
            try{withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"w")?.use{it.write(request.bytes)}?:error("No destination")};info="vCard saved to the destination you chose."}
            catch(_:Exception){info="Could not save the vCard. Check the selected file destination."}
            finally{fileBusy=false}
        }}
    }
    val csvPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri:Uri?->
        val request=exporting;exporting=null
        if(uri!=null&&request!=null){fileBusy=true;scope.launch{
            try{withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"w")?.use{it.write(request.bytes)}?:error("No destination")};info="CSV saved to the destination you chose."}
            catch(_:Exception){info="Could not save the CSV. Check the selected file destination."}
            finally{fileBusy=false}
        }}
    }
    fun export(csv:Boolean){
        val rows=vm.rows.toList();val kind=if(csv)"CSV" else "vCard"
        confirmation=MgConfirmation("Export ${rows.size} contacts?","Your private contacts will be written as an unencrypted $kind file to a destination you select. Keep it private. This will not share device contacts.","Choose file"){
            val raw=(if(csv) LocalContactFiles.csv(rows) else LocalContactFiles.vcard(rows)).toByteArray(Charsets.UTF_8)
            if(raw.size>MAX_CONTACT_BYTES){info="This export exceeds the 12 MiB safety limit.";return@MgConfirmation}
            exporting=MgExport(if(csv)"text/csv" else "text/vcard",if(csv)"grapsee_contacts.csv" else "grapsee_contacts.vcf",raw)
            if(csv)csvPicker.launch(exporting!!.name)else vcardPicker.launch(exporting!!.name)
        }
    }
    fun mergeable(g:DuplicateGroup):Boolean = LocalManagement.mergeCandidate(g)!=null &&
        g.rows.none { metadata.localGroups(it.id).isNotEmpty() || it.id in metadata.pins(false) || it.id==vm.device.localCard }
    fun merge(groups:List<DuplicateGroup>){
        val count=groups.sumOf { it.rows.size-1 }
        if(count==0)return
        confirmation=MgConfirmation("Merge ${groups.size} duplicate groups?","Only matching contacts with non-conflicting fields will merge. ${count} removed records will remain recoverable in Recently Deleted for 30 days.","Merge"){
            try{require(groups.all(::mergeable));vm.commitManaged(LocalManagement.merge(ManagedBook(vm.rows,vm.trash),groups)){info="Duplicates merged."}}
            catch(_:Exception){info="These contacts changed or contain conflicting fields. Review them again."}
        }
    }
    fun restore(ids:Set<String>){
        if(ids.isEmpty())return
        confirmation=MgConfirmation("Restore ${ids.size} contacts?","Restore to your private address book. Existing active contacts are not overwritten.","Restore"){
            vm.commitManaged(LocalManagement.restore(ManagedBook(vm.rows,vm.trash),ids)){selected=emptySet()}
        }
    }
    fun purge(ids:Set<String>){
        if(ids.isEmpty())return
        confirmation=MgConfirmation("Permanently delete ${ids.size} contacts?","These records will be removed from Recently Deleted and cannot be restored in the app. Previously created backups and exported files are not affected.","Delete permanently"){
            vm.commitManaged(LocalManagement.purge(ManagedBook(vm.rows,vm.trash),ids)){metadata.forgetPrivateIds(ids);vm.device.clearLocalCardIf(ids);selected=emptySet()}
        }
    }
    val groups=remember(vm.rows,ignored){LocalManagement.scan(vm.rows).filterNot{it.key in ignored}}
    val eligible=groups.filter(::mergeable)
    val currentTrash=LocalManagement.activeTrash(vm.trash).sortedByDescending{it.deletedAt}
    val actualIds=currentTrash.mapTo(mutableSetOf()){it.contact.id};val chosen=selected.intersect(actualIds)
    val title=when(page){"duplicates"->"Merge & Fix Duplicates";"import"->"Import, Export & Backup";else->"Recently Deleted"}
    Column(Modifier.fillMaxSize().background(p.canvas)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.ink,action=back)
            Text(title,Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            when(page){
                "duplicates"->IconTap("refresh","Rescan duplicates",p.ink){ignored=emptySet()}
                "import"->IconTap("info","Backup information",p.ink){info="Backups are private, local files created on request. Grapsee cloud sync, SIM access and secure-link sharing are not connected in this build."}
                else->TextButton(enabled=!busy&&actualIds.isNotEmpty(),onClick={purge(actualIds)}){Text("Empty Trash",color=if(actualIds.isEmpty())p.muted else Color(0xffb83536),fontWeight=FontWeight.Medium,fontSize=13.sp)}
            }
            IconTap("more","More management options",p.ink){managementMenu=true}
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth(),color=p.cobalt)
        LazyColumn(Modifier.fillMaxWidth().weight(1f),contentPadding=PaddingValues(start=15.dp,end=15.dp,top=12.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            when(page){
                "duplicates"->{
                    item{
                        MgCard(p,p.pill){
                            Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                                Glyph("merge",p.cobalt,30);Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)){
                                    Text("${groups.sumOf{it.rows.size}} Duplicate Contacts Found",color=p.ink,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                                    Text("Private address book scan • ${groups.size} groups",fontSize=12.sp,color=p.muted)
                                }
                                Column(horizontalAlignment=Alignment.CenterHorizontally){
                                    MgButton("Merge All (${eligible.sumOf{it.rows.size}})",p,!busy&&eligible.isNotEmpty()){merge(eligible)}
                                    Text("Saves ${eligible.sumOf{it.rows.size-1}} entries",fontSize=10.sp,color=p.muted)
                                }
                            }
                        }
                    }
                    item{MgCaption("DUPLICATE GROUPS TO REVIEW (${groups.size})",p)}
                    if(groups.isEmpty())item{MgCard(p){Text("No duplicates to review in your private address book.",Modifier.padding(16.dp),fontSize=13.sp,color=p.muted)}}
                    items(groups,key={it.key}){g->
                        val number=groups.indexOf(g)+1;val candidate=mergeable(g)
                        MgCard(p){
                            Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                                Text("Duplicate group $number • ${g.reason}",Modifier.weight(1f),fontSize=12.sp,fontWeight=FontWeight.Medium,color=p.ink)
                                MgButton("Merge",p,!busy&&candidate){merge(listOf(g))}
                            }
                            MgDivider(p)
                            g.rows.forEach{c->MgPerson(c,p)}
                            MgDivider(p)
                            Row(Modifier.fillMaxWidth().padding(4.dp),horizontalArrangement=Arrangement.SpaceBetween){
                                TextButton(onClick={comparison=g}){Text("View detail comparison",fontSize=11.sp,color=p.ink)}
                                TextButton(onClick={ignored=ignored+g.key}){Text("Ignore",fontSize=11.sp,color=p.ink)}
                            }
                        }
                    }
                    item{MgCaption("OTHER RECOMMENDATIONS",p)}
                    item{MgCard(p){
                        MgRow("warning","Incomplete Contacts (${vm.rows.count{it.phone.isBlank()&&it.email.isBlank()}})","Review contacts missing phone and email",p,"Fix"){
                            val first=vm.rows.firstOrNull{it.phone.isBlank()&&it.email.isBlank()}
                            if(first==null)info="No incomplete contacts found." else edit(first)
                        }
                        MgDivider(p)
                        MgRow("check","Format Phone Numbers","Review number formats without rewriting saved text",p,"Review"){info="Phone values remain exactly as entered. Open a contact to edit its country code manually."}
                        MgDivider(p)
                        MgRow("person","Rarely Contacted","Call history is not available to Contacts",p,"Unavailable"){info="Contacts does not request call history or record calls."}
                    }}
                }
                "import"->{
                    item{MgCaption("CLOUD BACKUP & SYNC",p)}
                    item{MgCard(p){
                        MgRow("cloud","Auto-Backup to Grapsee Cloud","Cloud service not connected",p,"Off"){info="Cloud backup is not available. Use Create Local Backup."}
                        MgDivider(p);MgRow("refresh","Sync Status","Offline • no connected devices",p,"Unavailable"){info="No background synchronization is enabled."}
                        MgDivider(p);MgRow("shield","End-to-End Encryption","No cloud keys configured",p,"Keys"){info="Private local storage uses Android app access controls; exports and backups are not claimed to be end-to-end encrypted."}
                    }}
                    item{MgCaption("IMPORT CONTACTS",p)}
                    item{MgCard(p){
                        MgRow("file","Import from .vcf File","Load contacts from a supported vCard / VCF file",p){if(!busy)importPicker.launch(arrayOf("text/vcard","text/x-vcard","application/octet-stream","text/plain"))}
                        MgDivider(p);MgRow("sim","Import from SIM Card","SIM access not available",p){info="Grapsee Contacts does not request SIM access."}
                        MgDivider(p);MgRow("folder","Import from Device Storage","Choose Grapsee CSV, JSON or vCard",p){if(!busy)importPicker.launch(arrayOf("*/*"))}
                        MgDivider(p);MgRow("groups","Migrate from Other Accounts","Account migration unavailable; choose an exported file",p){info="No account sign-in or remote migration is available."}
                    }}
                    item{MgCaption("EXPORT CONTACTS",p)}
                    item{MgCard(p){
                        MgRow("export","Export to .vcf (vCard)","Export all ${vm.rows.size} private contacts",p){if(!busy)export(false)}
                        MgDivider(p);MgRow("file","Export to CSV Spreadsheet","Export readable table format",p){if(!busy)export(true)}
                        MgDivider(p);MgRow("share","Share All Contacts","Remote secure links not available",p){info="Use an explicit file export; Grapsee never automatically sends contacts."}
                        MgDivider(p);MgRow("sim","Export to SIM Card","SIM export not available",p){info="No SIM writing permission is requested."}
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
                    if(backups.isEmpty())item{MgCard(p){Text("No private local backups yet.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
                    items(backups,key={it.file.name}){snapshot->MgCard(p){
                        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph("file",p.ink,23);Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
                                Text("grapsee_contacts_${DateFormat.getDateInstance().format(Date(snapshot.date))}",color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                                Text("${snapshot.file.length()/1024} KB • ${snapshot.count} contacts",color=p.muted,fontSize=11.sp)
                            }
                            OutlinedButton(enabled=!busy,onClick={fileBusy=true;scope.launch{
                                try{val incoming=withContext(Dispatchers.IO){snapshot.file.inputStream().use{ContactDocument.decode(it.boundedText())}};previewImport(incoming)}
                                catch(_:Exception){info="Backup is unreadable. Nothing was changed."}
                                finally{fileBusy=false}
                            }},contentPadding=PaddingValues(horizontal=8.dp,vertical=4.dp)){Text("Restore",fontSize=11.sp)}
                            IconTap("trash","Delete backup",p.muted,!busy){
                                confirmation=MgConfirmation("Delete local backup?","This permanently removes this backup file, not the live address book.","Delete"){
                                    fileBusy=true;scope.launch{
                                        val ok=withContext(Dispatchers.IO){snapshot.file.delete()};refreshBackups();fileBusy=false
                                        if(!ok)info="Could not delete the backup."
                                    }
                                }
                            }
                        }
                    }}
                }
                else->{
                    item{MgCard(p,p.card){
                        Row(Modifier.padding(14.dp),verticalAlignment=Alignment.Top){
                            Glyph("trash",p.muted,28);Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)){
                                Text("Items here will be permanently deleted after 30 days",fontSize=14.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                                Spacer(Modifier.height(5.dp));Text("Currently storing ${currentTrash.size} contacts deleted from your private Grapsee address book. Backups are separate.",fontSize=12.sp,color=p.muted)
                            }
                            TextButton(enabled=!busy&&actualIds.isNotEmpty(),onClick={restore(actualIds)}){Text("Restore All",color=p.cobalt,fontSize=12.sp)}
                        }
                    }}
                    item{Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text("${currentTrash.size} items",Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        Checkbox(actualIds.isNotEmpty()&&chosen==actualIds,{selected=if(it)actualIds else emptySet()},enabled=!busy&&actualIds.isNotEmpty())
                        Text("Select all",fontSize=13.sp,color=p.ink)
                    }}
                    if(currentTrash.isEmpty())item{MgCard(p){Text("No recently deleted contacts.",Modifier.padding(16.dp),color=p.muted,fontSize=13.sp)}}
                    items(currentTrash,key={it.contact.id}){entry->MgCard(p){
                        val c=entry.contact;Row(Modifier.padding(vertical=8.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                            Checkbox(c.id in chosen,{selected=if(it)selected+c.id else selected-c.id},enabled=!busy)
                            HomeAvatar(Entry(c),p,36);Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)){
                                Text(c.name,fontSize=14.sp,color=p.ink,fontWeight=FontWeight.SemiBold)
                                Text("${c.phone.ifBlank{c.email}.ifBlank{"Contact"}} • Deleted ${((System.currentTimeMillis()-entry.deletedAt).coerceAtLeast(0)/LocalManagement.DAY)} days ago",fontSize=11.sp,color=p.muted)
                                Text("${LocalManagement.daysLeft(entry)} days left",Modifier.clip(RoundedCornerShape(5.dp)).background(p.header).padding(horizontal=5.dp,vertical=2.dp),fontSize=10.sp,color=p.ink)
                            }
                            IconTap("restore","Restore ${c.name}",p.muted,!busy){restore(setOf(c.id))}
                        }
                    }}
                    item{Spacer(Modifier.height(20.dp))}
                    item{MgCard(p){
                        MgRow("restore","Bulk Restore Selected","Return selected private contacts to your address book",p){if(!busy)restore(chosen)}
                        MgDivider(p);MgRow("trash","Permanently Delete Selected","Erase selected items immediately",p){if(!busy)purge(chosen)}
                    }}
                }
            }
            item{Text("PRIVATE GRAPSEE ADDRESS BOOK",fontSize=10.sp,color=p.muted,modifier=Modifier.padding(vertical=4.dp))}
            item{Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){listOf("duplicates" to "Duplicates","import" to "Backup","trash" to "Trash").forEach{(key,name)->TextButton(onClick={navigate(key)},enabled=key!=page){Text(name,fontSize=12.sp)}}}}
        }
    }
    if(managementMenu) TactileSheet("Fix & Manage",p,{managementMenu=false}) {
        listOf(Triple("duplicates","merge","Merge & Fix Duplicates"),Triple("import","export","Import, Export & Backup"),Triple("trash","trash","Recently Deleted")).forEach{(key,icon,title)->SheetRow(icon,title,"Private address book",p){managementMenu=false;navigate(key)}}
    }
    confirmation?.let{c->TactileSheet(c.title,p,{confirmation=null}){
        Text(c.detail,fontSize=13.sp,color=p.muted)
        Button(enabled=!busy,onClick={confirmation=null;c.run()},modifier=Modifier.fillMaxWidth()){Text(c.action)}
    }}
    info?.let{message->TactileSheet("Contacts",p,{info=null}){Text(message,color=p.ink,fontSize=14.sp)}}
    comparison?.let{g->TactileSheet("Compare duplicate contacts",p,{comparison=null}){
        g.rows.forEach{c->
            MgPerson(c,p)
            val values=listOf(c.organization,c.title,c.department,c.phone,c.secondaryPhone,c.email,c.secondaryEmail,c.birthday,c.website,c.address,c.note).filter{it.isNotBlank()}
            values.forEach{Text(it,fontSize=12.sp,color=p.muted)}
            TextButton(onClick={comparison=null;edit(c)}){Text("Edit ${c.name}")}
            MgDivider(p)
        }
        val can=mergeable(g)
        Text(if(can)"No conflicting fields found." else "Conflicting, ambiguous, pinned, labeled or My Card records cannot be merged automatically. Edit or keep them separately.",fontSize=12.sp,color=p.muted)
        if(can)Button(enabled=!busy,onClick={comparison=null;merge(listOf(g))}){Text("Merge")}
    }}
}
@Composable private fun MgCaption(text:String,p:HomeColors,modifier:Modifier=Modifier)=Text(text,modifier.padding(top=5.dp),fontSize=11.sp,color=p.muted,fontWeight=FontWeight.Medium)
@Composable private fun MgCard(p:HomeColors,tint:Color=p.row,content:@Composable ColumnScope.()->Unit){
    val shape=RoundedCornerShape(11.dp)
    Column(Modifier.fillMaxWidth().shadow(2.dp,shape).clip(shape).background(tint).border(1.dp,p.rule,shape),content=content)
}
@Composable private fun MgDivider(p:HomeColors)=HorizontalDivider(color=p.rule,thickness=0.7.dp)
@Composable private fun MgButton(title:String,p:HomeColors,enabled:Boolean,action:()->Unit){
    Button(enabled=enabled,onClick=action,shape=RoundedCornerShape(8.dp),colors=ButtonDefaults.buttonColors(containerColor=p.cobalt,contentColor=Color.White),contentPadding=PaddingValues(horizontal=9.dp,vertical=4.dp)){Text(title,fontSize=11.sp)}
}
@Composable private fun MgPerson(c:Contact,p:HomeColors){
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
        HomeAvatar(Entry(c),p,29);Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)){
            Text(c.name,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
            Text(listOf(c.phone.ifBlank{c.email},c.organization).filter{it.isNotBlank()}.joinToString(" • "),color=p.muted,fontSize=11.sp)
        }
    }
}
@Composable private fun MgRow(icon:String,title:String,subtitle:String,p:HomeColors,end:String?=null,action:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=action).heightIn(min=47.dp).padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Glyph(icon,p.ink,22);Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)){Text(title,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold);Text(subtitle,color=p.muted,fontSize=11.sp)}
        if(end!=null){Spacer(Modifier.width(7.dp));Text(end,color=p.muted,fontSize=11.sp)}
        Spacer(Modifier.width(5.dp));Glyph("chevron",p.muted,16)
    }
}
