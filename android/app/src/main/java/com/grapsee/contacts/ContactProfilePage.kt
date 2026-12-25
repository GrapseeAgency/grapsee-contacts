package com.grapsee.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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
    private fun escape(v:String) = v.replace("\\","\\\\").replace("\r\n","\\n").replace("\r","\\n").replace("\n","\\n")
        .replace(";","\\;").replace(",","\\,")
    fun build(name:String,phones:List<String>,emails:List<String>,org:String): String = buildString {
        append("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:").append(escape(name)).append("\r\nN:").append(escape(name)).append(";;;;\r\n")
        phones.filter { it.isNotBlank() }.distinct().forEach { append("TEL:").append(escape(it)).append("\r\n") }
        emails.filter { it.isNotBlank() }.distinct().forEach { append("EMAIL:").append(escape(it)).append("\r\n") }
        if(org.isNotBlank()) append("ORG:").append(escape(org)).append("\r\n")
        append("END:VCARD\r\n")
    }
}
internal data class ContactSharing(val save:(String)->Unit,val share:(String)->Unit)
@Composable internal fun rememberContactSharing(notice:(String)->Unit):ContactSharing {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    LaunchedEffect(ctx) { withContext(Dispatchers.IO) { java.io.File(ctx.cacheDir,"contact-share").listFiles()?.filter{System.currentTimeMillis()-it.lastModified()>24*60*60*1000L}?.forEach{it.delete()} } }
    var payload by remember { mutableStateOf<String?>(null) }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-vcard")) { uri ->
        val data=payload
        payload=null
        if(uri!=null && data!=null) scope.launch {
            try {
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri,"wt")?.use { it.write(data.toByteArray(Charsets.UTF_8)) } ?: error("File unavailable") }
                notice("vCard saved to the location you selected.")
            } catch (_:Exception) { notice("Could not save this vCard.") }
        }
    }
    return ContactSharing({ data -> payload=data;launcher.launch("grapsee-contact.vcf") },{ data ->
        scope.launch {
            try {
                val uri=withContext(Dispatchers.IO) {
                    val folder=java.io.File(ctx.cacheDir,"contact-share").apply { mkdirs() }
                    // Keep only short-lived, user-requested exports. Delete expired prior copies.
                    folder.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>24*60*60*1000L }?.forEach { it.delete() }
                    val file=java.io.File(folder,"contact-"+UUID.randomUUID()+".vcf")
                    file.writeText(data,Charsets.UTF_8)
                    FileProvider.getUriForFile(ctx,ctx.packageName+".share",file)
                }
                val intent=Intent(Intent.ACTION_SEND).setType("text/x-vcard")
                    .putExtra(Intent.EXTRA_STREAM,uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData=ClipData.newUri(ctx.contentResolver,"Grapsee contact",uri) }
                ctx.startActivity(Intent.createChooser(intent,"Share contact"))
            } catch (_:Exception) { notice("Could not open a sharing app.") }
        }
    })
}

@Composable internal fun ContactProfilePage(
    entry:Entry, isCard:Boolean, back:()->Unit, edit:()->Unit, favorite:()->Unit,
    onDelete:()->Unit, setCard:()->Unit, sharing:ContactSharing, notice:(String)->Unit,
) {
    val p=homeColors()
    val ctx=LocalContext.current
    val c=entry.person
    val isDevice=entry.system!=null
    var sheet by remember { mutableStateOf<String?>(null) }
    var shareMode by remember { mutableStateOf("share") }
    var qrPayload by remember { mutableStateOf<String?>(null) }
    var includePhones by remember { mutableStateOf(true) }
    var includeEmails by remember { mutableStateOf(true) }
    var includeOrg by remember { mutableStateOf(true) }
    val phones=entry.phones
    val emails=entry.emails
    fun launch(intent:Intent) {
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
        val clip=ClipData.newPlainText("Contact",value)
        clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        notice("Copied to clipboard.")
    }
    fun communicate(mode:String) {
        val choices=if(mode=="email") emails.filter { Contact(email=it).mailAddress()!=null } else phones.filter { Contact(phone=it).dialDigits()!=null }
        if(choices.size==1) { if(mode=="email") emailAction(choices[0]) else phoneAction(choices[0],mode=="message") }
        else if(choices.size>1) sheet=mode
        else notice("No valid "+if(mode=="email") "email address is saved." else "number is saved.")
    }
    fun share(mode:String) { shareMode=mode;includePhones=true;includeEmails=true;includeOrg=true;sheet="confirm-share" }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=9.dp).padding(top=22.dp),verticalAlignment=Alignment.CenterVertically) {
            IconTap("back","People",p.ink,action=back)
            if(isCard)Text("My Card",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Spacer(Modifier.weight(1f))
            if(isCard) IconTap("contacts","My card options",p.ink) { sheet="menu" }
            else IconTap(if(c.favorite)"star-fill" else "star",if(c.favorite)"Favorited" else "Add to favorites",if(c.favorite)p.cobalt else p.ink,action=favorite)
            IconTap("edit","Edit",p.ink,action=edit)
            IconTap("more","More contact actions",p.ink) { sheet="menu" }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=15.dp),horizontalAlignment=Alignment.CenterHorizontally) {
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
            Spacer(Modifier.height(5.dp))
            if(isCard) Text("My Profile Card • "+if(isDevice)"Device contact" else "Local",fontSize=11.sp,color=p.cobalt,modifier=Modifier.clip(RoundedCornerShape(12.dp)).background(p.pill).padding(horizontal=9.dp,vertical=3.dp))
            else Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
                (entry.groups.sorted().take(2)+(if(c.favorite)listOf("Favorite ★")else emptyList())).forEach{ label ->
                    Text(label,fontSize=11.sp,color=p.ink,modifier=Modifier.clip(RoundedCornerShape(12.dp)).background(p.rail).padding(horizontal=8.dp,vertical=3.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            ProfileCard(p) {
                Row(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                    if(isCard) {
                        ProfileAction("qr","Share QR",true,p,Modifier.weight(1f)){share("qr")}
                        ProfileAction("send","Send Card",false,p,Modifier.weight(1f)){share("share")}
                        ProfileAction("edit","Edit Card",false,p,Modifier.weight(1f),edit)
                        ProfileAction("export","Export vCard",false,p,Modifier.weight(1f)){share("save")}
                    } else {
                        ProfileAction("phone","Call",true,p,Modifier.weight(1f)){communicate("call")}
                        ProfileAction("message","Message",false,p,Modifier.weight(1f)){communicate("message")}
                        ProfileAction("video","Video",false,p,Modifier.weight(1f)){sheet="video"}
                        ProfileAction("email","Email",false,p,Modifier.weight(1f)){communicate("email")}
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            ProfileCard(p) {
                Caption(if(isCard)"MY CONTACT NUMBERS" else "PHONE NUMBERS",p)
                if(phones.isEmpty()) ProfileField("phone","No number saved","Add a phone number",null,p,null)
                phones.forEachIndexed { index,n ->
                    val label=entry.system?.phoneLabels?.get(n) ?: (if(index==0)"Primary phone" else "Additional phone")
                    ProfileField("phone",n,label,if(isCard)"copy" else "phone",p,{if(isCard)copy(n)else phoneAction(n)})
                    if(index!=phones.lastIndex) ProfileRule(p)
                }
                ProfileRule(p);Caption("EMAIL ADDRESSES",p)
                if(emails.isEmpty()) ProfileField("email","No email saved","Add an email address",null,p,null)
                emails.forEachIndexed { index,e ->
                    ProfileField("email",e,entry.system?.emailLabels?.get(e) ?: if(index==0)"Primary email" else "Additional email",if(isCard)"copy" else "send",p,{if(isCard)copy(e)else emailAction(e)})
                    if(index!=emails.lastIndex)ProfileRule(p)
                }
                ProfileRule(p);Caption(if(isCard)"WORK & ORGANIZATIONS" else "ORGANIZATION & WORK",p)
                ProfileField("briefcase",c.organization.ifBlank{"No organization saved"},listOf(c.title,c.department).filter{it.isNotBlank()}.joinToString(" • "),if(isCard)"chevron" else null,p,if(isCard)edit else null)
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
                    ProfileField("tag",entry.groups.sorted().joinToString(", ").ifBlank{"Unlabeled"},"",null,p,null)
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
            if(!isCard)SheetRow("person","Set as My Card","Use this contact for your local profile.",p){sheet=null;setCard()}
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
        "confirm-share" -> TactileSheet(if(shareMode=="qr")"Share QR" else if(shareMode=="save")"Export vCard" else "Share contact",p,{sheet=null}) {
            Text("Only selected fields will be included. Name is always included; notes, birthday and location are not shared.",color=p.muted,fontSize=13.sp)
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(includePhones,{includePhones=it},enabled=phones.isNotEmpty());Text("Phone numbers (${phones.size})")}
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(includeEmails,{includeEmails=it},enabled=emails.isNotEmpty());Text("Email addresses (${emails.size})")}
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(includeOrg,{includeOrg=it},enabled=c.organization.isNotBlank());Text("Organization")}
            Button(onClick={
                val data=ProfileVCard.build(c.name,if(includePhones)phones else emptyList(),if(includeEmails)emails else emptyList(),if(includeOrg)c.organization else "")
                sheet=null
                when(shareMode){"qr"->qrPayload=data;"save"->sharing.save(data);else->sharing.share(data)}
            },modifier=Modifier.fillMaxWidth()){Text(if(shareMode=="qr")"Show QR code" else if(shareMode=="save")"Choose save location" else "Choose sharing app")}
        }
    }
    qrPayload?.let { payload ->
        TactileSheet("Contact QR code",p,{qrPayload=null}) {
            val bitmap=remember(payload){
                try {
                    val matrix=QRCodeWriter().encode(payload,BarcodeFormat.QR_CODE,512,512,mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
                    val width=matrix.width;val height=matrix.height;val pixels=IntArray(width*height){i->if(matrix[i%width,i/width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE}
                    android.graphics.Bitmap.createBitmap(pixels,width,height,android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                } catch (_:Exception){null}
            }
            if(bitmap!=null)Image(bitmap,"QR code containing selected contact details",Modifier.fillMaxWidth().aspectRatio(1f))
            else Text("This card is too large to make into a QR code. Export the vCard instead.",color=p.muted)
            Text("Show this code only to someone you want to share the selected contact details with.",fontSize=12.sp,color=p.muted)
        }
    }
}
@Composable private fun ProfileCard(p:HomeColors,content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().shadow(2.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
        .background(p.row).border(1.dp,p.rule,RoundedCornerShape(11.dp)),content=content)
}
@Composable private fun Caption(title:String,p:HomeColors) {
    Text(title,color=p.muted,fontSize=11.sp,fontWeight=FontWeight.Medium,modifier=Modifier.padding(start=14.dp,end=12.dp,top=10.dp,bottom=2.dp))
}
@Composable private fun ProfileRule(p:HomeColors) { HorizontalDivider(Modifier.padding(start=14.dp),color=p.rule) }
@Composable private fun ProfileAction(icon:String,label:String,primary:Boolean,p:HomeColors,modifier:Modifier,action:()->Unit) {
    Column(modifier.heightIn(min=56.dp).clickable(onClick=action).padding(horizontal=3.dp,vertical=2.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Box(Modifier.size(33.dp).clip(CircleShape).background(if(primary)Color(0xff245abb) else p.pill),contentAlignment=Alignment.Center){Glyph(icon,if(primary)Color.White else p.cobalt,21)}
        Spacer(Modifier.height(4.dp));Text(label,color=p.ink,fontSize=11.sp,textAlign=TextAlign.Center)
    }
}
@Composable private fun ProfileField(icon:String,title:String,subtitle:String,tail:String?,p:HomeColors,action:(()->Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min=38.dp).padding(start=14.dp,end=8.dp,top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically) {
        Glyph(icon,p.ink,19);Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title,color=p.ink,fontSize=13.sp,lineHeight=16.sp)
            if(subtitle.isNotBlank())Text(subtitle,fontSize=11.sp,color=p.muted,lineHeight=14.sp)
        }
        if(tail!=null&&action!=null) IconTap(tail,when(tail){"copy"->"Copy $title";"phone"->"Open dialer";"send"->"Draft email";else->"Edit $title"},p.ink,action=action)
    }
}
@Composable private fun ProfileSecondary(title:String,p:HomeColors,modifier:Modifier,action:()->Unit) {
    Box(modifier.heightIn(min=42.dp).clip(RoundedCornerShape(8.dp)).border(1.dp,p.rule,RoundedCornerShape(8.dp)).clickable(onClick=action).padding(8.dp),contentAlignment=Alignment.Center){
        Text(title,color=p.ink,fontSize=12.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
    }
}
