package com.grapsee.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import androidx.core.content.FileProvider

/** Escapes values as vCard text, never treating stored text as a vCard directive. Notes omitted by default. */
internal object ProfileVCard {
    private fun escape(v:String):String {
        require('\r' !in v && '\u0000' !in v) { "Unsupported vCard control character" }
        return v.replace("\\","\\\\").replace("\n","\\n")
            .replace(";","\\;").replace(",","\\,")
    }
    // Fold at UTF-8 boundaries; the continuation leading space counts toward 75 octets.
    private fun fold(line:String):String=buildString {
        var bytes=0
        line.codePoints().forEach { point ->
            val glyph=String(Character.toChars(point))
            val length=glyph.toByteArray(Charsets.UTF_8).size
            if(bytes+length>75){append("\r\n ");bytes=1}
            append(glyph);bytes+=length
        }
    }
    fun build(name:String,phones:List<String>,emails:List<String>,org:String):String {
        val lines=mutableListOf("BEGIN:VCARD","VERSION:3.0","FN:"+escape(name),"N:"+escape(name)+";;;;")
        phones.filter{it.isNotBlank()}.distinct().forEach{lines+="TEL:"+escape(it)}
        emails.filter{it.isNotBlank()}.distinct().forEach{lines+="EMAIL:"+escape(it)}
        if(org.isNotBlank())lines+="ORG:"+escape(org)
        lines+="END:VCARD"
        val data=lines.joinToString("\r\n",postfix="\r\n",transform=::fold)
        require(data.toByteArray(Charsets.UTF_8).size<=1024*1024) { "Card too large" }
        return data
    }
}
internal data class ContactSharing(val save:(String,Boolean)->Unit,val share:(String,Boolean)->Unit)
private data class ConfirmedCardExport(val contents:String,val device:Boolean)
@Composable internal fun rememberContactSharing(deviceAllowed:()->Boolean,foreground:()->Boolean,notice:(String)->Unit):ContactSharing {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val allowed by rememberUpdatedState(deviceAllowed)
    val visible by rememberUpdatedState(foreground)
    val onNotice by rememberUpdatedState(notice)
    LaunchedEffect(ctx) { withContext(Dispatchers.IO) {
        runCatching { java.io.File(ctx.cacheDir,"contact-share").listFiles()?.filter{System.currentTimeMillis()-it.lastModified()>24*60*60*1000L}?.forEach{it.delete()} }
    } }
    var payload by remember { mutableStateOf<ConfirmedCardExport?>(null) }
    val deviceConsent=deviceAllowed()
    LaunchedEffect(deviceConsent){if(!deviceConsent&&payload?.device==true)payload=null}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
        val data=payload
        payload=null
        if(uri!=null) {
            if(data==null||(data.device&&!allowed()))onNotice("Card data is no longer available. No contact contents were written.")
            else scope.launch {
                try {
                    withContext(Dispatchers.IO) { if(data.device&&!allowed())error("Device permission revoked");ctx.contentResolver.openOutputStream(uri,"wt")?.use { it.write(data.contents.toByteArray(Charsets.UTF_8)) } ?: error("File unavailable") }
                    onNotice("vCard saved to the location you selected.")
                } catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch (_:Exception) { onNotice("Could not save this vCard.") }
            }
        }
    }
    return ContactSharing({ data,isDevice ->
        if(!visible()||(isDevice&&!allowed()))onNotice("This contact is no longer available.")
        else try{payload=ConfirmedCardExport(data,isDevice);launcher.launch("grapsee-contact.vcf")}
        catch(_:Exception){payload=null;onNotice("Could not open a file picker.")}
    },{ data,isDevice ->
        if(!visible()||(isDevice&&!allowed()))onNotice("This contact is no longer available.")
        else scope.launch {
            var made:java.io.File?=null
            var handedOff=false
            try {
                val uri=withContext(Dispatchers.IO) {
                    val folder=java.io.File(ctx.cacheDir,"contact-share").apply { mkdirs() }
                    folder.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>24*60*60*1000L }?.forEach { it.delete() }
                    val file=java.io.File(folder,"contact-"+UUID.randomUUID()+".vcf")
                    made=file
                    file.writeText(data,Charsets.UTF_8)
                    FileProvider.getUriForFile(ctx,ctx.packageName+".share",file)
                }
                if(!visible()||(isDevice&&!allowed())){onNotice("The contact is no longer available.");return@launch}
                val intent=Intent(Intent.ACTION_SEND).setType("text/x-vcard")
                    .putExtra(Intent.EXTRA_STREAM,uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData=ClipData.newUri(ctx.contentResolver,"Grapsee contact",uri) }
                ctx.startActivity(Intent.createChooser(intent,"Share contact"))
                handedOff=true
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch (_:Exception) { onNotice("Could not open a sharing app.") }
            finally{if(!handedOff)withContext(Dispatchers.IO+kotlinx.coroutines.NonCancellable){made?.delete()}}
        }
    })
}

@Composable internal fun ContactProfilePage(
    entry:Entry, isCard:Boolean, back:()->Unit, edit:()->Unit, favorite:()->Unit,
    onDelete:()->Unit, setCard:()->Unit, sharing:ContactSharing, notice:(String)->Unit,
    clearCard:()->Unit,sourceAvailable:()->Boolean,onSubpageChanged:(Boolean)->Unit={},
) {
    val p=homeColors()
    val ctx=LocalContext.current
    val c=entry.person
    val isDevice=entry.system!=null
    var sheet by remember(c.id,isDevice) { mutableStateOf<String?>(null) }
    var shareMode by remember(c.id,isDevice) { mutableStateOf("share") }
    var qrPayload by remember(c.id,isDevice) { mutableStateOf<String?>(null) }
    var includePhones by remember(c.id,isDevice) { mutableStateOf(false) }
    var includeEmails by remember(c.id,isDevice) { mutableStateOf(false) }
    var includeOrg by remember(c.id,isDevice) { mutableStateOf(false) }
    val phones=entry.phones
    val emails=entry.emails
    fun checkSource():Boolean {
        if(sourceAvailable())return true
        sheet=null;qrPayload=null;notice("This contact is no longer available.");return false
    }
    fun launch(intent:Intent) {
        if(!checkSource())return
        try { ctx.startActivity(intent) } catch (_:Exception) { notice("No compatible app accepted this action.") }
    }
    fun phoneAction(n:String,message:Boolean=false) {
        val safe=Contact(phone=n).dialDigits()
        if(safe==null) notice("This number cannot be handed to a calling app.")
        else launch(Intent(if(message)Intent.ACTION_SENDTO else Intent.ACTION_DIAL,Uri.fromParts(if(message)"smsto" else "tel",safe,null)))
    }
    fun emailAction(e:String) {
        val safe=Contact(email=e).mailAddress()
        if(safe==null) notice("This email address cannot be opened.") else launch(Intent(Intent.ACTION_SENDTO,Uri.fromParts("mailto",safe,null)))
    }
    fun copy(value:String) {
        if(!checkSource())return
        try{
            val clip=ClipData.newPlainText("Contact",value)
            clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
            notice("Copied to clipboard.")
        }catch(_:Exception){notice("The clipboard is not available.")}
    }
    fun communicate(mode:String) {
        if(!checkSource())return
        val choices=if(mode=="email") emails.filter { Contact(email=it).mailAddress()!=null }.distinctBy{Contact(email=it).mailAddress()} else phones.filter { Contact(phone=it).dialDigits()!=null }.distinctBy{Contact(phone=it).dialDigits()}
        if(choices.size==1) { if(mode=="email") emailAction(choices[0]) else phoneAction(choices[0],mode=="message") }
        else if(choices.size>1) sheet=mode
        else notice("No valid "+if(mode=="email") "email address is saved." else "number is saved.")
    }
    fun closeShare(){sheet=null;includePhones=false;includeEmails=false;includeOrg=false}
    fun share(mode:String) { if(!checkSource())return;shareMode=mode;includePhones=false;includeEmails=false;includeOrg=false;sheet="confirm-share" }
    val sharingPage=sheet=="confirm-share"
    SideEffect{onSubpageChanged(qrPayload!=null||sharingPage)}
    BackHandler(enabled=qrPayload!=null||sharingPage){if(qrPayload!=null)qrPayload=null else closeShare()}
    if(sharingPage){
        ProfileSharePage(c.name,shareMode,p,phones.size,emails.size,c.organization.isNotBlank(),
            includePhones,includeEmails,includeOrg,{includePhones=it},{includeEmails=it},{includeOrg=it},::closeShare){
            if(checkSource()){
                val data=runCatching{ProfileVCard.build(c.name,if(includePhones)phones else emptyList(),if(includeEmails)emails else emptyList(),if(includeOrg)c.organization else "")}.getOrNull()
                val mode=shareMode;closeShare()
                if(data==null)notice("These fields cannot be represented safely in a vCard. For private contacts, use the local JSON export instead.")
                else when(mode){"qr"->qrPayload=data;"save"->sharing.save(data,isDevice);else->sharing.share(data,isDevice)}
            }
        }
        return
    }
    val fullQR=qrPayload
    if(fullQR!=null){
        Column(Modifier.fillMaxSize().background(p.canvas)){
            Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
                IconTap("back","Back to My Card",p.ink){qrPayload=null}
                Text("Contact QR code",fontSize=19.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            }
            HorizontalDivider(color=p.rule)
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.TopCenter){Column(Modifier.widthIn(max=560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(15.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                val bitmap=remember(fullQR){
                    try{
                        val matrix=QRCodeWriter().encode(fullQR,BarcodeFormat.QR_CODE,512,512,mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
                        val width=matrix.width;val height=matrix.height;val pixels=IntArray(width*height){i->if(matrix[i%width,i/width])android.graphics.Color.BLACK else android.graphics.Color.WHITE}
                        android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                    }catch(_:Exception){null}
                }
                ProfileCard(p){
                    if(bitmap!=null)Image(bitmap,"QR code containing selected contact details",Modifier.fillMaxWidth().padding(12.dp).aspectRatio(1f))
                    else Text("This card is too large to make into a QR code. Export the vCard instead.",Modifier.padding(12.dp),color=p.muted)
                }
                Text("Show this code only to someone you want to share the selected contact details with.",fontSize=13.sp,color=p.muted)
                OutlinedButton(onClick={qrPayload=null},modifier=Modifier.fillMaxWidth()){Text("Close QR code")}
            }}
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=9.dp).padding(top=22.dp),verticalAlignment=Alignment.CenterVertically) {
            IconTap("back","People",p.ink,action=back)
            if(isCard)Text("My Card",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Spacer(Modifier.weight(1f))
            if(isCard) IconTap("contacts","My card options",p.ink) { sheet="menu" }
            else IconTap(if(c.favorite)"star-fill" else "star",if(isDevice)"Manage favorite in device contacts" else if(c.favorite)"Favorited" else "Add to favorites",if(c.favorite)p.cobalt else p.ink,action=favorite)
            IconTap("edit","Edit",p.ink,action=edit)
            IconTap("more","More contact actions",p.ink) { sheet="menu" }
        }
        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.TopCenter){
        Column(Modifier.widthIn(max=560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=15.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.size(69.dp).border(1.dp,p.rule,CircleShape).padding(4.dp)) {
                HomeAvatar(entry,p,61)
                if(isCard)Text("Me",fontSize=11.sp,color=p.ink,modifier=Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(10.dp)).background(p.rail).padding(horizontal=5.dp,vertical=2.dp))
                else if(c.favorite) Box(Modifier.align(Alignment.BottomEnd).background(p.canvas,CircleShape)){Glyph("star-fill",p.cobalt,14)}
            }
            Spacer(Modifier.height(6.dp))
            Text(c.name,fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink,textAlign=TextAlign.Center)
            val orgCaption=listOf(c.title,c.organization).filter{it.isNotBlank()}.joinToString(" • ")
            if(orgCaption.isNotBlank()) Text(orgCaption,fontSize=12.sp,color=p.muted,textAlign=TextAlign.Center)
            if(isDevice)Text("Device contact · managed by your device",fontSize=10.sp,color=p.muted)
            Spacer(Modifier.height(5.dp))
            if(isCard) Text("My Profile Card • "+if(isDevice)"Device contact" else "Local",fontSize=11.sp,color=p.cobalt,modifier=Modifier.clip(RoundedCornerShape(12.dp)).background(p.pill).padding(horizontal=9.dp,vertical=3.dp))
            else Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
                entry.groups.sorted().take(2).forEach{ label ->
                    Text(label,fontSize=11.sp,color=p.ink,modifier=Modifier.clip(RoundedCornerShape(12.dp)).background(p.rail).padding(horizontal=8.dp,vertical=3.dp))
                }
                if(c.favorite)Row(Modifier.clip(RoundedCornerShape(12.dp)).background(p.rail).padding(horizontal=8.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Favorite",fontSize=11.sp,color=p.ink);Spacer(Modifier.width(4.dp));Glyph("star-fill",if(contactsDarkTheme())Color(0xfff0c78a)else Color(0xffdca342),12)
                }
            }
            Spacer(Modifier.height(10.dp))
            val canCall=phones.any{Contact(phone=it).dialDigits()!=null}
            val canEmail=emails.any{Contact(email=it).mailAddress()!=null}
            val actions=if(isCard)listOf(
                ProfileActionSpec("qr","Share QR",true){share("qr")},ProfileActionSpec("send","Send Card"){share("share")},
                ProfileActionSpec("edit","Edit Card",action=edit),ProfileActionSpec("export","Export vCard"){share("save")})
            else listOf(ProfileActionSpec("phone","Call",true,enabled=canCall){communicate("call")},ProfileActionSpec("message","Message",enabled=canCall){communicate("message")},
                ProfileActionSpec("video","Video"){sheet="video"},ProfileActionSpec("email","Email",enabled=canEmail){communicate("email")})
            ProfileCard(p) {
                BoxWithConstraints(Modifier.fillMaxWidth()){
                    val columns=if(maxWidth<310.dp||LocalDensity.current.fontScale>1.3f)2 else 4
                    Column {
                        actions.chunked(columns).forEach{row->
                            Row(Modifier.fillMaxWidth().padding(vertical=5.dp),horizontalArrangement=Arrangement.SpaceEvenly){
                                row.forEach{a->ProfileAction(a.icon,a.label,a.primary,p,Modifier.weight(1f),a.enabled,a.action)}
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            ProfileCard(p) {
                Caption(if(isCard)"MY CONTACT NUMBERS" else "PHONE NUMBERS",p)
                if(phones.isEmpty()) ProfileField("phone","No number saved","Add a phone number","chevron",p,edit)
                phones.forEachIndexed { index,n ->
                    val label=entry.system?.phoneLabels?.get(n) ?: (if(index==0)"Primary phone" else "Additional phone")
                    ProfileField("phone",n,label,if(isCard)"copy" else "phone",p,{if(isCard)copy(n)else phoneAction(n)})
                    if(index!=phones.lastIndex) ProfileRule(p)
                }
                ProfileRule(p);Caption("EMAIL ADDRESSES",p)
                if(emails.isEmpty()) ProfileField("email","No email saved","Add an email address","chevron",p,edit)
                emails.forEachIndexed { index,e ->
                    ProfileField("email",e,entry.system?.emailLabels?.get(e) ?: if(index==0)"Primary email" else "Additional email",if(isCard)"copy" else "send",p,{if(isCard)copy(e)else emailAction(e)})
                    if(index!=emails.lastIndex)ProfileRule(p)
                }
                ProfileRule(p);Caption(if(isCard)"WORK & ORGANIZATIONS" else "ORGANIZATION & WORK",p)
                ProfileField("briefcase",c.organization.ifBlank{"No organization saved"},listOf(c.title,c.department).filter{it.isNotBlank()}.joinToString(" • "),"chevron",p,edit)
                ProfileRule(p)
                if(isCard) {
                    Caption("PERSONAL DETAILS & SOCIALS",p)
                    ProfileField("birthday","Birthday",c.birthday.ifBlank{"Not added"},"chevron",p,edit)
                    ProfileRule(p);ProfileField("globe","Website & Social",c.website.ifBlank{"Not added"},"chevron",p,edit)
                    ProfileRule(p);ProfileField("pin","Office Location",c.address.ifBlank{"Not added"},"chevron",p,edit)
                    ProfileRule(p);Caption("MY QR CODE PREVIEW",p)
                    Row(Modifier.padding(14.dp).fillMaxWidth().border(1.dp,p.rule,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp)).clickable{share("qr")}.padding(9.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(7.dp)).background(p.canvas),contentAlignment=Alignment.Center){Glyph("qr",p.ink,30)}
                        Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
                            Text("Scan to exchange contact",fontWeight=FontWeight.SemiBold,fontSize=12.sp,color=p.ink)
                            Text("Choose which fields to include.",fontSize=11.sp,color=p.muted)
                            Text("Show full QR code ›",fontSize=12.sp,color=p.cobalt)
                        }
                    }
                } else {
                    Caption("LABELS & GROUPS",p)
                    ProfileField("tag",if(entry.system?.groupsKnown==false)"Device labels unavailable" else entry.groups.sorted().joinToString(", ").ifBlank{"Unlabeled"},"",null,p,null)
                    ProfileRule(p)
                    Column(Modifier.padding(horizontal=8.dp,vertical=6.dp).fillMaxWidth().background(p.canvas,RoundedCornerShape(9.dp)).padding(8.dp)) {
                        Text("RECENT INTERACTIONS",fontSize=11.sp,fontWeight=FontWeight.Medium,color=p.muted)
                        Text("Call history is managed by your Phone app. Contacts does not read call records.",fontSize=11.sp,color=p.ink,modifier=Modifier.padding(top=5.dp))
                    }
                    ProfileRule(p);Caption("NOTES",p)
                    ProfileField("note",c.note.ifBlank{"No notes saved"},"",null,p,null)
                }
            }
            Spacer(Modifier.height(10.dp))
            if(!isCard) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ProfileSecondary("Share Contact",p,Modifier.weight(1f)){share("share")}
                ProfileSecondary("Block & Report Spam",p,Modifier.weight(1f)){sheet="block"}
            }
            if(!isDevice && !isCard) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick=onDelete){Text("Delete contact",color=Color(0xffb53030))}
            }
            Spacer(Modifier.height(10.dp))
        }
        }
    }
    when(sheet) {
        "call","message","email" -> TactileSheet("Choose "+if(sheet=="email")"an email address" else "a number",p,{sheet=null}) {
            val mode=sheet
            (if(mode=="email")emails else phones).forEach { v ->
                if((mode=="email" && Contact(email=v).mailAddress()!=null)||(mode!="email"&& Contact(phone=v).dialDigits()!=null))
                    SheetRow(if(mode=="email")"email" else if(mode=="message")"message" else "phone",v,"Open the system app",p){sheet=null;if(mode=="email")emailAction(v)else phoneAction(v,mode=="message")}
            }
        }
        "menu" -> TactileSheet("Contact actions",p,{sheet=null}) {
            SheetRow("share","Share Contact","Choose which fields to share.",p){share("share")}
            SheetRow("export","Export vCard","Save the selected fields to a file.",p){share("save")}
            SheetRow("edit","Edit",if(isDevice)"Open the device’s contact editor." else "Edit private contact.",p){sheet=null;edit()}
            if(!isCard)SheetRow("person","Set as My Card","Use this contact for your current address book profile.",p){sheet=null;if(checkSource())setCard()}
            if(isCard)SheetRow("close","Clear My Card selection","The contact itself is not deleted.",p){sheet=null;clearCard()}
            if(!isDevice&&!isCard)SheetRow("trash","Delete contact","Move to Recently Deleted.",p){sheet=null;onDelete()}
            if(isDevice)SheetRow("contacts","Open in device contacts","Manage this contact in the system app.",p){sheet=null;launch(Intent(Intent.ACTION_VIEW,entry.system!!.lookup))}
        }
        "video" -> TactileSheet("Video call",p,{sheet=null}) {
            Text("Video calling depends on your phone app and carrier. Grapsee Contacts cannot place a video call directly.",color=p.muted)
            if(phones.isNotEmpty())SheetRow("phone","Open phone app","Choose a supported calling option there.",p){sheet=null;communicate("call")}
        }
        "block" -> TactileSheet("Block & Report Spam",p,{sheet=null}) {
            Text("Blocking and spam reporting are managed by your system Phone app. No number has been blocked or reported.",color=p.muted)
            if(isDevice)SheetRow("contacts","Open device contact","Use supported device controls.",p){sheet=null;launch(Intent(Intent.ACTION_VIEW,entry.system!!.lookup))}
            else if(phones.isNotEmpty())SheetRow("phone","Open phone app","Review its blocking controls.",p){sheet=null;communicate("call")}
        }

    }

}
@Composable private fun ProfileCard(p:HomeColors,content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().shadow(1.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
        .background(if(contactsDarkTheme())p.card else p.row).border(.7.dp,p.rule,RoundedCornerShape(11.dp)),content=content)
}
@Composable private fun Caption(title:String,p:HomeColors) {
    Text(title,color=p.muted,fontSize=11.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(start=14.dp,end=12.dp,top=10.dp,bottom=2.dp))
}
@Composable private fun ProfileRule(p:HomeColors) { HorizontalDivider(Modifier.padding(start=14.dp),thickness=.65.dp,color=p.rule) }
private data class ProfileActionSpec(val icon:String,val label:String,val primary:Boolean=false,val enabled:Boolean=true,val action:()->Unit)
@Composable private fun ProfileAction(icon:String,label:String,primary:Boolean,p:HomeColors,modifier:Modifier,enabled:Boolean,action:()->Unit) {
    Column(modifier.heightIn(min=56.dp).clickable(enabled=enabled,role=Role.Button,onClick=action).padding(horizontal=3.dp,vertical=2.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Box(Modifier.size(33.dp).clip(CircleShape).background(if(!enabled)p.rail else if(primary)Color(0xff215dd5) else p.pill),contentAlignment=Alignment.Center){Glyph(icon,if(!enabled)p.muted.copy(alpha=.65f)else if(primary)Color.White else p.cobalt,21)}
        Spacer(Modifier.height(4.dp));Text(label,color=if(enabled)p.ink else p.muted,fontSize=11.sp,textAlign=TextAlign.Center)
    }
}
@Composable private fun ProfileField(icon:String,title:String,subtitle:String,tail:String?,p:HomeColors,action:(()->Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min=if(tail!=null&&action!=null)48.dp else 40.dp).padding(start=14.dp,end=5.dp),verticalAlignment=Alignment.CenterVertically) {
        Glyph(icon,p.ink,17);Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical=5.dp)) {
            Text(title,color=p.ink,fontSize=13.sp,lineHeight=16.sp)
            if(subtitle.isNotBlank())Text(subtitle,fontSize=11.sp,color=p.muted,lineHeight=14.sp)
        }
        if(tail!=null&&action!=null) IconTap(tail,when(tail){"copy"->"Copy $title";"phone"->"Open dialer";"send"->"Draft email";else->"Edit $title"},p.ink,glyphSize=18,action=action)
    }
}
@Composable private fun ProfileSecondary(title:String,p:HomeColors,modifier:Modifier,action:()->Unit) {
    Box(modifier.heightIn(min=48.dp).clip(RoundedCornerShape(8.dp)).border(1.dp,p.rule,RoundedCornerShape(8.dp)).clickable(onClick=action).padding(8.dp),contentAlignment=Alignment.Center){
        Text(title,color=p.ink,fontSize=12.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
    }
}

/** A substantive selected-field workflow is a genuine full page, not a tall modal.
 * Optional data is unselected on open and never handed off until explicit confirmation. */
@Composable private fun ProfileSharePage(
    name:String,mode:String,p:HomeColors,phoneCount:Int,emailCount:Int,hasOrg:Boolean,
    phones:Boolean,emails:Boolean,org:Boolean,onPhones:(Boolean)->Unit,onEmails:(Boolean)->Unit,onOrg:(Boolean)->Unit,
    back:()->Unit,confirm:()->Unit,
) {
    val title=when(mode){"qr"->"Share QR";"save"->"Export vCard";else->"Share Contact"}
    Column(Modifier.fillMaxSize().background(p.canvas).testTag("contact-share-page")){
        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.muted,glyphSize=19,action=back)
            Text(title,Modifier.weight(1f).semantics{heading()},fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            IconTap("close","Close",p.muted,glyphSize=19,action=back)
        }
        HorizontalDivider(thickness=.65.dp,color=p.rule)
        Box(Modifier.fillMaxWidth().weight(1f).background(if(contactsDarkTheme())p.row else p.canvas),contentAlignment=Alignment.TopCenter){
            Column(Modifier.widthIn(max=560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(15.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Text("CONTACT DETAILS",fontSize=11.sp,color=p.muted,modifier=Modifier.semantics{heading()})
                ProfileCard(p){
                    Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(p.pill),contentAlignment=Alignment.Center){Glyph("person",p.cobalt,21)}
                        Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
                            Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                            Text("Name is always included",fontSize=11.sp,color=p.muted)
                        };Glyph("check",p.cobalt,17)
                    }
                    ProfileRule(p)
                    ShareFieldChoice("phone","Phone numbers ($phoneCount)",phoneCount>0,phones,p,onPhones)
                    ProfileRule(p)
                    ShareFieldChoice("email","Email addresses ($emailCount)",emailCount>0,emails,p,onEmails)
                    ProfileRule(p)
                    ShareFieldChoice("briefcase","Organization",hasOrg,org,p,onOrg)
                }
                ProfileCard(p){Row(Modifier.padding(12.dp),verticalAlignment=Alignment.Top){
                    Glyph("shield",p.cobalt,17);Spacer(Modifier.width(8.dp))
                    Text("Only the selected fields and the contact name will be included. Notes, birthday, website and location are excluded. ${if(mode=="qr")"Show the code only to the person you choose."else"You choose the destination yourself."}",fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                }}
                Button(onClick=confirm,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(9.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=Color(0xff215dd5),contentColor=Color.White)){
                    Text(when(mode){"qr"->"Show QR code";"save"->"Choose save location";else->"Choose sharing app"},fontWeight=FontWeight.SemiBold)
                }
                TextButton(onClick=back,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Cancel",color=p.cobalt)}
            }
        }
    }
}
@Composable private fun ShareFieldChoice(icon:String,title:String,enabled:Boolean,checked:Boolean,p:HomeColors,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=checked,enabled=enabled,role=Role.Checkbox,onValueChange=change).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
        Glyph(icon,p.muted,18);Spacer(Modifier.width(9.dp));Text(title,Modifier.weight(1f),fontSize=13.sp,color=if(enabled)p.ink else p.muted)
        Checkbox(checked=checked,onCheckedChange=null,enabled=enabled)
    }
}
