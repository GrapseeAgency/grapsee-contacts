package com.grapsee.contacts

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale

internal data class HomeColors(val canvas: Color, val row: Color, val card: Color, val rule: Color,
    val ink: Color, val muted: Color, val cobalt: Color, val pill: Color, val rail: Color, val header: Color)
@Composable internal fun homeColors(): HomeColors =
    if (contactsDarkTheme()) HomeColors(Color(0xff17191d),Color(0xff1e2025),Color(0xff25282e),Color(0xff40434a),
        Color(0xfff0f2f6),Color(0xffb4bdcb),Color(0xff8db4ff),Color(0xff243958),Color(0xff22262c),Color(0xff21242a))
    else HomeColors(Color(0xfff9f8f4),Color(0xfffdfcf8),Color(0xfffbf4ea),Color(0xffd9d6cf),
        Color(0xff171b22),Color(0xff5d626a),Color(0xff215dd5),Color(0xffdfe7f9),Color(0xfff1eee8),Color(0xfff8f5ef))

internal data class Entry(val person: Contact, val system: DevicePerson? = null, val localGroups: Set<String> = emptySet()) {
    val groups get() = system?.groups ?: localGroups
    val phones get() = system?.phones ?: listOf(person.phone,person.secondaryPhone).filter { it.isNotBlank() }.distinct()
    val emails get() = system?.emails ?: listOf(person.email,person.secondaryEmail).filter { it.isNotBlank() }.distinct()
}
internal fun contactSection(name: String): String {
    val c = Normalizer.normalize(name.trim(), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
    return if (c != null && c in 'A'..'Z') c.toString() else "#"
}
internal fun contactCaption(contact: Contact, groups: Set<String>, masked: Boolean): String {
    if (masked) return Directory.listCaption(contact)
    return (listOf(contact.phone.takeIf { it.isNotBlank() }, contact.organization.takeIf { it.isNotBlank() }) +
        groups.sorted().map { it.takeIf(String::isNotBlank) })
        .filterNotNull().distinct().joinToString(" • ").ifBlank {
            contact.email.ifBlank { "Contact" }
        }
}

/** Viewport context is kept in memory while drilling into a child screen, never in saved instance state.
 * Book keys it to the active source/session, so provider data/filter names cannot survive revocation. */
internal class HomeViewportState {
    var query by mutableStateOf("")
    var stars by mutableStateOf(false)
    var label by mutableStateOf<String?>(null)
    val scroll=LazyListState()
}

@Composable internal fun ContactsHome(
    vm: BookModel, all: List<Entry>, viewport: HomeViewportState,
    addLocal: () -> Unit, openEntry: (Entry) -> Unit, metadata: PeopleMetadata, navigate: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val p = homeColors()
    val device = vm.device
    val query=viewport.query
    val stars=viewport.stars
    val label=viewport.label
    val updateQuery: (String) -> Unit = { viewport.query=it }
    val updateStars: (Boolean) -> Unit = { viewport.stars=it }
    var sheet by remember(device.enabled,device.sessionGeneration) { mutableStateOf<String?>(null) }
    var filterPage by remember(device.enabled,device.sessionGeneration) { mutableStateOf(false) }
    var resetFilterScroll by remember(device.enabled,device.sessionGeneration){mutableStateOf(false)}
    var numberAction by remember(device.enabled,device.sessionGeneration) { mutableStateOf<Pair<String, Boolean>?>(null) }
    val nameSort=vm.preferences.homeDescending
    val lazyState = viewport.scroll
    val scope = rememberCoroutineScope()
    val ordered = remember(all) {
        val rank = Directory.visible(all.map { it.person }, "").mapIndexed { i,c -> c.id to i }.toMap()
        all.sortedBy { rank[it.person.id] ?: Int.MAX_VALUE }
    }
    val favorites = remember(ordered){ordered.filter { it.person.favorite }}
    val actualGroups=remember(device.enabled,all,metadata.labels){
        if(device.enabled)all.filter{it.system?.groupsKnown!=false}.flatMap{it.groups}.distinct().sorted()else metadata.labels.keys.sorted()
    }
    val allGroups=remember(actualGroups){featuredLabels(actualGroups,listOf("Family","Work","Friends"))}
    fun groupName(key:String)=groupTitle(key).let{if(key.startsWith("label:")&&it in setOf("All","Favorites","Unlabeled","Unlabeled Contacts"))"$it (label)"else if(key==GROUP_UNLABELED)"Unlabeled"else it}
    val groupKeys=remember(allGroups){allGroups.map(::groupLabelKey)}
    val cues=remember(all){peopleCues(all)}
    val card = ordered.find { it.person.id == (if (device.enabled) device.deviceCard else device.localCard) }
    val matches=remember(ordered,query,stars,metadata.labels){filterPeople(ordered,query,if(stars)"Favorites"else"All",metadata::groups)}
    val visible=remember(matches,label,nameSort,metadata.labels){groupMembers(matches,label?:GROUP_ALL,metadata::groups).let { if(nameSort)it.reversed()else it }}
    LaunchedEffect(groupKeys,label){if(label?.let{it!=GROUP_UNLABELED&&it !in groupKeys}==true)viewport.label=null}
    val sections = remember(visible,nameSort){
        visible.groupBy { contactSection(it.person.name) }.entries
            .sortedWith(compareBy<Map.Entry<String,List<Entry>>> { if (it.key == "#") 1 else 0 }.thenBy { if (nameSort) -it.key[0].code else it.key[0].code })
    }
    fun openIntent(intent: Intent) {
        try { ctx.startActivity(intent) }
        catch (_: ActivityNotFoundException) { vm.notice = "No app is available for this action." }
        catch (_: SecurityException) { vm.notice = "Your device blocked this action." }
    }
    fun liveEntry(id:String,system:Boolean):Entry? =
        if(system)device.directory.people.find{it.contact.id==id}?.let{Entry(it.contact,it)}
        else vm.rows.find{it.id==id}?.let{Entry(it,localGroups=metadata.localGroups(id))}
    fun open(entry: Entry) {
        if(entry.system!=null&&!device.canUseDevice()){vm.notice="Device contacts are no longer available.";return}
        liveEntry(entry.person.id,entry.system!=null)?.let(openEntry)?:run{vm.notice="This contact is no longer available."}
    }
    fun add() {
        if (device.enabled) {if(device.canUseDevice())sheet="add"else vm.notice="Device contacts are no longer available."} else addLocal()
    }
    fun callOrMessage(number: String, message: Boolean) {
        val normalized = Contact(phone = number).dialDigits() ?: return
        openIntent(Intent(if (message) Intent.ACTION_SENDTO else Intent.ACTION_DIAL,
            Uri.fromParts(if (message) "smsto" else "tel", normalized, null)))
    }
    fun startCommunication(entry: Entry, message: Boolean) {
        if(entry.system!=null&&!device.canUseDevice()){vm.notice="Device contacts are no longer available.";return}
        val live=liveEntry(entry.person.id,entry.system!=null)?:run{vm.notice="This contact is no longer available.";return}
        val numbers=live.phones.filter{Contact(phone=it).dialDigits()!=null}.distinctBy{Contact(phone=it).dialDigits()}
        if(numbers.size==1)callOrMessage(numbers[0],message)
        else if(numbers.size>1)numberAction=live.person.id to message
        else vm.notice="No valid phone number is saved."
    }
    val mainItemIndices = remember(sections){
        buildMap {
            var nextIndex = 1 // The header block is one lazy item.
            sections.forEach { (key, list) -> put(key,nextIndex); nextIndex += list.size + 1 }
        }
    }
    val voice = rememberOnDeviceVoice(updateQuery,active=!filterPage) { vm.notice = it }
    BackHandler(enabled=filterPage){filterPage=false}
    LaunchedEffect(filterPage){if(!filterPage&&resetFilterScroll){lazyState.scrollToItem(0);resetFilterScroll=false}}
    if(filterPage){
        val filterGroups=listOf(Triple(GROUP_ALL,"All contacts",all.size),Triple(GROUP_FAVORITES,"Favorites",favorites.size))+
            groupKeys.map{key->Triple(key,groupName(key),groupMembers(all,key,metadata::groups).size)}+
            Triple(GROUP_UNLABELED,"Unlabeled",groupMembers(all,GROUP_UNLABELED,metadata::groups).size)
        ContactsHomeFilterPage(nameSort,vm.preferences::sortDescending,filterGroups,
            if(stars)GROUP_FAVORITES else label?:GROUP_ALL,{key->
                updateStars(key==GROUP_FAVORITES);viewport.label=key.takeUnless{it==GROUP_ALL||it==GROUP_FAVORITES}
                updateQuery("");resetFilterScroll=true
            },{filterPage=false},{filterPage=false;navigate("groups")})
        return
    }

    Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().imePadding()) {
        Box(Modifier.weight(1f)) {
            LazyColumn(state = lazyState, modifier = Modifier.fillMaxSize().testTag("contacts-list"), contentPadding = PaddingValues(bottom = 6.dp)) {
                item(key = "home-top") {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(28.dp))
                        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).semantics{contentDescription="Account & Settings"}.testTag("contacts-avatar").clip(CircleShape).clickable { navigate("account") }, contentAlignment = Alignment.Center) {
                                if (card != null) HomeAvatar(card,p,30) else Glyph("person",p.muted,24)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f).heightIn(min=48.dp).clickable{navigate("sources")}.semantics{
                                contentDescription="Contacts, ${all.size} contacts, ${if(device.enabled)"device directory"else"private address book"}. Open Contact Sources & Access"
                            },verticalArrangement=Arrangement.Center) {
                                Text("Contacts",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Text("${all.size} ${if(all.size==1)"contact"else"contacts"} • ${if(device.enabled)"Device"else"Private"}",Modifier.weight(1f,fill=false),fontSize=12.sp,color=p.muted)
                                    Spacer(Modifier.width(3.dp));Glyph("chevron",p.muted,10)
                                }
                            }
                            IconTap("plus","Add person",p.ink,action=::add)
                            IconTap("menu","Account and settings menu",p.ink) { navigate("account") }
                        }
                        Spacer(Modifier.height(13.dp))
                        Box(Modifier.padding(horizontal=15.dp).fillMaxWidth().heightIn(min=48.dp),contentAlignment=Alignment.Center){
                            val fieldInset=if(androidx.compose.ui.platform.LocalDensity.current.fontScale<=1.15f)4.dp else 0.dp
                            Box(Modifier.matchParentSize().padding(vertical=fieldInset).shadow(1.dp,RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp)).background(p.row).border(.7.dp,p.rule,RoundedCornerShape(8.dp)))
                            Row(Modifier.fillMaxWidth().padding(start=10.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph("search",p.muted,20)
                            Spacer(Modifier.width(8.dp))
                            // This surface opens the real search editor. Do not focus and immediately destroy
                            // a second input field (which made the keyboard bounce between pages).
                            Box(Modifier.weight(1f).heightIn(min=48.dp)
                                .clickable(role=Role.Button){navigate("search")}
                                .semantics { contentDescription = "Search contacts" },contentAlignment=Alignment.CenterStart){
                                Text(query.ifEmpty { if(all.isEmpty()) "Search contacts" else "Search ${all.size} contacts..." },
                                    color=if(query.isEmpty())p.muted else p.ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            if (query.isNotEmpty()) IconTap("close","Clear search",p.muted,glyphSize=18) { updateQuery("") }
                            IconTap("mic",if (voice.listening) "Stop voice search" else "Voice search",
                                if (voice.listening) p.cobalt else p.muted,glyphSize=19,action=voice.startOrStop)
                            IconTap("sliders","Sort and filter",p.muted,glyphSize=19) { filterPage=true }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val chips = remember(all,groupKeys,favorites,metadata.labels){
                            listOf(GROUP_ALL to all.size, GROUP_FAVORITES to favorites.size) +
                                groupKeys.map { key -> key to groupMembers(all,key,metadata::groups).size } +
                                (GROUP_UNLABELED to groupMembers(all,GROUP_UNLABELED,metadata::groups).size)
                        }
                        LazyRow(contentPadding = PaddingValues(horizontal = 15.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(chips,key = { it.first }) { (key,count) ->
                                val title=groupName(key)
                                val active = when (key) { GROUP_ALL -> !stars && label == null; GROUP_FAVORITES -> stars; else -> !stars && label == key }
                                Column(Modifier.testTag("filter-" + title).semantics{selected=active}.heightIn(min = 39.dp).clip(RoundedCornerShape(18.dp))
                                    .background(if (active) p.pill else p.canvas)
                                    .then(if (active) Modifier else Modifier.border(1.dp,p.rule,RoundedCornerShape(18.dp)))
                                    .clickable { updateStars(key == GROUP_FAVORITES); viewport.label = key.takeUnless { it == GROUP_ALL || it == GROUP_FAVORITES };scope.launch{lazyState.scrollToItem(0)} }
                                    .padding(horizontal = 12.dp,vertical = 5.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(title,color = if (active) p.cobalt else p.ink,fontSize = 12.sp,fontWeight = FontWeight.Medium)
                                    Text("($count)",fontSize = 11.sp,color = if (active) p.cobalt else p.muted)
                                }
                            }
                        }
                        if (query.isBlank() && !stars && label == null) {
                        // The filled reference has real contacts. For an empty private book surface the explicit device-source
                        // choice immediately, rather than leaving a seemingly empty mock directory or prompting permission on launch.
                        if(!device.enabled&&all.isEmpty()){
                            Spacer(Modifier.height(14.dp))
                            HomeSourceInvitation(p){navigate("sources")}
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("MY CARD",fontSize = 12.sp,color = p.muted,modifier = Modifier.padding(horizontal = 15.dp))
                        Spacer(Modifier.height(7.dp))
                        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth().heightIn(min = 70.dp)
                            .shadow(2.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
                            .background(p.card).border(1.dp,p.rule,RoundedCornerShape(11.dp))
                            .clickable { navigate(if(card==null)"card-picker"else"card") }
                            .padding(11.dp),verticalAlignment = Alignment.CenterVertically) {
                            if (card != null) Box {
                                HomeAvatar(card,p,49)
                                Text("Me",fontSize = 10.sp,fontWeight = FontWeight.Medium,color = Color.White,
                                    modifier = Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xff245abb)).padding(horizontal = 5.dp,vertical = 1.dp))
                            } else Box(Modifier.size(49.dp).clip(CircleShape).background(p.pill),contentAlignment = Alignment.Center) { Glyph("person",p.cobalt,28) }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(card?.person?.name ?: "Set up My Card",fontSize = 14.sp,fontWeight = FontWeight.SemiBold,color = p.ink)
                                Text(if (card == null) "Choose your own contact" else listOf("My Card",card.person.phone).filter { it.isNotBlank() }.joinToString(" • "),
                                    fontSize = 12.sp,color = p.muted,maxLines = 2,overflow = TextOverflow.Ellipsis)
                                card?.person?.email?.takeIf { it.isNotEmpty() }?.let { Text(it,fontSize = 12.sp,color = p.muted,maxLines = 1,overflow = TextOverflow.Ellipsis) }
                            }
                            Glyph("chevron",p.muted,19)
                        }
                        if(vm.preferences.showHomeFavorites){
                        Spacer(Modifier.height(15.dp))
                        Row(Modifier.padding(horizontal = 15.dp),verticalAlignment = Alignment.CenterVertically) {
                            Glyph("star-fill",p.cobalt,14)
                            Spacer(Modifier.width(5.dp))
                            Text("FAVORITES (${minOf(6,favorites.size)})",fontSize = 12.sp,color = p.muted)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (favorites.isEmpty()) Text("Star a contact to keep them close.",fontSize = 12.sp,color = p.muted,modifier = Modifier.padding(horizontal = 15.dp,vertical = 12.dp))
                        else if (query.isBlank() && !stars && label == null) BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val standard=maxWidth>=340.dp&&androidx.compose.ui.platform.LocalDensity.current.fontScale<=1.2f
                            val cell=if(standard)((maxWidth-65.dp)/6).coerceIn(44.dp,60.dp)else 62.dp
                            val avatarSize=if(standard)(cell.value.toInt()-1).coerceIn(40,49)else 49
                            LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                                items(favorites.take(6),key={"fav:"+it.person.id}){entry->
                                    Column(Modifier.width(cell).heightIn(min=48.dp).semantics{contentDescription=personActionName(entry,cues[entry.person.id])}.clickable{open(entry)},
                                        horizontalAlignment=Alignment.CenterHorizontally){
                                        Box{HomeAvatar(entry,p,avatarSize);Box(Modifier.align(Alignment.BottomEnd).background(p.row,CircleShape)){Glyph("star-fill",if(contactsDarkTheme())Color(0xfff0c78a)else Color(0xffdca342),12)}}
                                        Spacer(Modifier.height(3.dp))
                                        Text(entry.person.name,fontSize=12.sp,lineHeight=14.sp,color=p.ink,maxLines=if(standard)2 else 4,
                                            overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                }
                            }
                        }
                        }
                        Spacer(Modifier.height(15.dp))
                        }
                        Text(if (stars) "FAVORITES" else label?.let(::groupName)?.uppercase(Locale.ROOT) ?: "ALL CONTACTS",
                            fontSize = 12.sp,color = p.muted,modifier = Modifier.padding(horizontal = 15.dp))
                        Spacer(Modifier.height(5.dp))
                        HorizontalDivider(color=p.rule)
                        if (device.enabled && device.busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=p.cobalt)
                        if(device.enabled&&all.any{it.system?.groupsKnown==false})Text("Some device label memberships could not be read.",Modifier.padding(horizontal=15.dp,vertical=4.dp),color=p.muted,fontSize=12.sp)
                        device.error?.let { if (device.enabled) Text(it,Modifier.padding(15.dp),color=p.muted,fontSize=12.sp) }
                        if (visible.isEmpty() && !device.busy) Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            Text(if (query.isNotBlank()) "No matches" else if (stars) "No favorites yet" else "No contacts here",fontWeight=FontWeight.SemiBold,color=p.ink)
                            Text(if (query.isNotBlank()) "Try another name, phone, email or organization." else if(label!=null) "No contacts match this label." else if(stars) "Star a contact from its details." else if (device.enabled) "Add a contact to your device, or use your private address book." else "Add a person to start your private address book.",fontSize=13.sp,color=p.muted)
                        }
                    }
                }
                sections.forEach { (section,entries) ->
                    item(key = "section:$section") {
                        Box(Modifier.fillMaxWidth().background(p.header).padding(start=15.dp,top=5.dp,bottom=5.dp)) {
                            Text(section,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        }
                        HorizontalDivider(color=p.rule)
                    }
                    items(entries,key = { "row:" + it.person.id }) { entry ->
                        val c = entry.person
                        val cue = cues[c.id]
                        val caption = contactCaption(c,entry.groups,cue?.suffix!=null)
                        val description = cue?.let{listOfNotNull(c.name,Directory.listCaption(c),it.spokenHint(),if(c.favorite)"Favorite"else null).joinToString(", ")}
                        Row(Modifier.fillMaxWidth().background(p.row).padding(start=15.dp,end=21.dp),verticalAlignment=Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min=47.dp).then(if(description == null) Modifier else Modifier.semantics { contentDescription=description })
                                .clickable { open(entry) }.padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                                Box {
                                    HomeAvatar(entry,p,34)
                                    if(c.favorite) Box(Modifier.align(Alignment.BottomEnd).background(p.row,CircleShape)) { Glyph("star-fill",p.cobalt,12) }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.name,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                    Text(caption,color=p.muted,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                                    cue?.hint()?.let{Text(it,color=p.muted,fontSize=11.sp)}
                                }
                            }
                            val hasPhone = entry.phones.any { Contact(phone=it).dialDigits()!=null }
                            IconTap("phone","Open dialer for "+personActionName(entry,cue),p.ink,enabled=hasPhone,glyphSize=19) { startCommunication(entry,false) }
                            IconTap("message","Draft message for "+personActionName(entry,cue),p.ink,enabled=hasPhone,glyphSize=19) { startCommunication(entry,true) }
                        }
                        HorizontalDivider(Modifier.padding(start=59.dp,end=18.dp),thickness=.65.dp,color=p.rule)
                    }
                }
            }
            if(sections.isNotEmpty()) ContactsAlphabetRail(lazyState,mainItemIndices,p)
        }
        ContactsNavigation(p,if(stars)"favorites"else"list"){key->
            when(key){
                "favorites"->navigate("favorites")
                "list"->{updateStars(false);updateQuery("");viewport.label=null;scope.launch{lazyState.scrollToItem(0)}}
                "groups"->navigate("groups")
                "manage"->navigate("manage")
                else->navigate("account")
            }
        }
    }
    if(sheet=="add")TactileSheet("Add contact",p,{sheet=null}) {
        SheetRow("contacts","Add to device contacts","Opens your device’s contact editor. You choose where to save.",p) {
            sheet=null;if(device.canUseDevice())openIntent(Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE))else vm.notice="Device contacts are no longer available."
        }
        SheetRow("plus","Add to private Grapsee address book","Switch to your private directory and create a contact.",p) {
            sheet=null;metadata.clearDeviceSession();device.disconnect();viewport.label=null;updateStars(false);updateQuery("");addLocal()
        }
    }
    numberAction?.let { (id,message) ->
        val entry=all.firstOrNull{it.person.id==id}
        if(entry==null){LaunchedEffect(id){numberAction=null}}
        else TactileSheet(if(message) "Choose a number to message" else "Choose a number to dial",p,{numberAction=null}) {
            entry.phones.filter { Contact(phone=it).dialDigits()!=null }.distinctBy{Contact(phone=it).dialDigits()}.forEach { phone ->
                SheetRow(if(message) "message" else "phone",phone,"Open the system app",p) {
                    numberAction=null
                    val live=liveEntry(id,device.enabled)
                    if(live!=null&&(live.system==null||device.canUseDevice())&&phone in live.phones)callOrMessage(phone,message)
                    else vm.notice="That contact number is no longer available."
                }
            }
        }
    }
}

/** Read pixel-by-pixel scroll offset inside the rail, not in the entire directory composition. */
@Composable private fun BoxScope.ContactsAlphabetRail(state:LazyListState,indices:Map<String,Int>,p:HomeColors){
    val scope=rememberCoroutineScope()
    val start by remember(state){derivedStateOf{
        if(state.firstVisibleItemIndex==0)state.layoutInfo.visibleItemsInfo.firstOrNull{it.index==1}?.offset?:Int.MAX_VALUE else 0
    }}
    if(start==Int.MAX_VALUE)return
    BoxWithConstraints(Modifier.align(Alignment.TopEnd).fillMaxHeight().width(19.dp).padding(end=3.dp)){
        val density=androidx.compose.ui.platform.LocalDensity.current
        val railTop=with(density){start.coerceAtLeast(0).toDp()}.coerceAtMost(maxHeight)
        if(maxHeight-railTop>88.dp)Column(Modifier.padding(top=railTop).heightIn(max=maxHeight-railTop)
            .clip(RoundedCornerShape(9.dp)).background(p.rail).verticalScroll(rememberScrollState()).padding(vertical=4.dp),
            horizontalAlignment=Alignment.CenterHorizontally){
            Text("•",fontSize=12.sp,color=p.muted)
            (('A'..'Z').map(Char::toString)+"#").forEach{letter->
                Text(letter,color=if(indices.containsKey(letter))p.cobalt else p.muted.copy(alpha=.7f),
                    fontSize=10.sp,lineHeight=12.sp,modifier=Modifier.width(18.dp).heightIn(min=12.dp)
                        .clickable(enabled=indices.containsKey(letter)){
                            indices[letter]?.let{index->scope.launch{
                                // Nearby alphabet jumps glide; a very distant destination is direct
                                // instead of forcing hundreds of rows through a long animation.
                                if(kotlin.math.abs(index-state.firstVisibleItemIndex)<=24 && android.animation.ValueAnimator.areAnimatorsEnabled())
                                    state.animateScrollToItem(index)
                                else state.scrollToItem(index)
                            }}
                        },textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** Empty private book only: prominent opt-in source affordance, no synthetic contacts or permission-on-launch. */
@Composable private fun HomeSourceInvitation(p:HomeColors,openSources:()->Unit){
    val dark=contactsDarkTheme()
    Row(Modifier.padding(horizontal=15.dp).fillMaxWidth().heightIn(min=58.dp).testTag("connect-device-invitation")
        .shadow(1.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
        .background(if(dark)p.card else Color(0xfff2f5fa)).border(.8.dp,if(dark)p.rule else Color(0xffc8d3e5),RoundedCornerShape(11.dp))
        .clickable(role=Role.Button,onClick=openSources).padding(horizontal=12.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(p.pill),contentAlignment=Alignment.Center){Glyph("contacts",p.cobalt,20)}
        Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
            Text("Connect device contacts",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Optional · review access first. Private contacts stay separate.",fontSize=11.sp,lineHeight=15.sp,color=p.muted)
        };Spacer(Modifier.width(8.dp));Glyph("chevron",p.cobalt,14)
    }
}
@Composable internal fun TactileSheet(title:String,p:HomeColors,close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val window=(LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect{window?.setDimAmount(0f)}
        val dark=contactsDarkTheme()
        val scrim=if(dark)Color(0x80121922)else Color(0x66201c18)
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
            Box(Modifier.matchParentSize().background(scrim).pointerInput(close){detectTapGestures(onTap={close()})})
            Column(Modifier.safeDrawingPadding().padding(16.dp).widthIn(max=500.dp).fillMaxWidth().heightIn(max=610.dp)
                .shadow(9.dp,RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(if(dark)p.card else p.row)
                .border(.7.dp,p.rule,RoundedCornerShape(22.dp)).pointerInput(Unit){detectTapGestures(onTap={})}.padding(18.dp)) {
                Text(title,Modifier.semantics{heading()},color=p.ink,fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
                Spacer(Modifier.height(12.dp));HorizontalDivider(thickness=.65.dp,color=p.rule)
                TextButton(onClick=close,modifier=Modifier.align(Alignment.End).heightIn(min=48.dp)){Text("Close",color=p.cobalt)}
            }
        }
    }
}
@Composable internal fun SheetRow(icon:String,title:String,subtitle:String,p:HomeColors,action:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(p.row)
        .border(1.dp,p.rule,RoundedCornerShape(13.dp)).clickable(onClick=action).padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
        val dark=contactsDarkTheme()
        val (badge,accent)=when(icon){
            "trash","close"->if(dark)Color(0xff493136) to Color(0xffffb4bc) else Color(0xfff3e4e4) to Color(0xffa62f40)
            "shield","settings","info","help","contacts"->if(dark)Color(0xff303b4c) to Color(0xffcbd9f0) else Color(0xffe7e9ef) to Color(0xff46536a)
            "share","export","export-vcard","qr","copy","file","backup-history"->if(dark)Color(0xff3a3350) to Color(0xffd8c5f7) else Color(0xffeee8f6) to Color(0xff62408a)
            else->p.pill to p.cobalt
        }
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(badge),contentAlignment=Alignment.Center) { Glyph(icon,accent,20) }
        Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)) { Text(title,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.Medium);Text(subtitle,color=p.muted,fontSize=12.sp) }
        Glyph("chevron",p.muted,16)
    }
}
@Composable internal fun HomeAvatar(entry:Entry,p:HomeColors,size:Int) {
    val ctx=LocalContext.current
    val photo=entry.system?.photo
    val image by produceState<ImageBitmap?>(null,photo) {
        value=null
        if(photo!=null) value=withContext(Dispatchers.IO) {
            try {
                val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                ctx.contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it,null,opts) }
                if(opts.outWidth<=0 || opts.outHeight<=0) null else {
                    val sample=(maxOf(opts.outWidth,opts.outHeight)/128).coerceAtLeast(1)
                    ctx.contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample}) }?.asImageBitmap()
                }
            } catch (_:Exception) { null }
        }
    }
    val initials=entry.person.name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { String(Character.toChars(it.codePointAt(0))).uppercase(Locale.ROOT) }
    val choices=listOf(Color(0xffd6e5f5) to Color(0xff284c75),Color(0xfff8e4b8) to Color(0xff805d26),Color(0xffd2ead9) to Color(0xff246345),Color(0xffeadcf0) to Color(0xff694984))
    val pair=choices[Math.floorMod(entry.person.id.hashCode(),choices.size)]
    Box(Modifier.size(size.dp).clip(CircleShape).background(if (contactsDarkTheme()) p.pill else pair.first),contentAlignment=Alignment.Center) {
        image?.let { Image(it,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop) }
            ?: Text(initials,fontSize=(size*.42f).sp,color=if(contactsDarkTheme()) p.cobalt else pair.second,fontWeight=FontWeight.Medium,maxLines=1)
    }
}
@Composable internal fun ContactsNavigation(p:HomeColors,activeKey:String,onClick:(String)->Unit){
    HorizontalDivider(thickness=.65.dp,color=p.rule)
    val tabs=listOf(Triple("Favorites","star","favorites"),Triple("Contacts","contacts","list"),Triple("Groups","groups","groups"),Triple("Fix & Manage","manage","manage"),Triple("Settings","settings","settings"))
    BoxWithConstraints(Modifier.fillMaxWidth().background(p.canvas)){
        val scrollable=maxWidth<340.dp||androidx.compose.ui.platform.LocalDensity.current.fontScale>1.25f
        Row(Modifier.fillMaxWidth().then(if(scrollable)Modifier.horizontalScroll(rememberScrollState())else Modifier).padding(vertical=5.dp),
            horizontalArrangement=Arrangement.SpaceEvenly){
            tabs.forEach{(title,icon,key)->
                val active=activeKey==key
                Column((if(scrollable)Modifier.widthIn(min=84.dp)else Modifier.weight(1f)).testTag("nav-"+title).heightIn(min=48.dp)
                    .semantics{selected=active}.clickable(role=Role.Tab){onClick(key)}.padding(horizontal=if(scrollable)8.dp else 2.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                    Glyph(navGlyph(icon,active),if(active)p.cobalt else p.muted,navGlyphSize(icon))
                    Spacer(Modifier.height(3.dp));Text(title,fontSize=10.sp,color=if(active)p.cobalt else p.muted,
                        textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=if(scrollable)4 else 2)
                }
            }
        }
    }
}
// Original 672px Home nav ink bounds at a 390dp normalization: gear20.3, toolbox20.3,
// groups24.4×16.8, contact book18.6, star19.7. Preserve the 48dp tap region independently.
internal fun navGlyphSize(icon:String)=when(icon){"groups"->25;"manage","settings"->23;"star"->21;else->22}
internal fun navGlyph(icon:String,active:Boolean)=if(!active)icon else when(icon){"contacts"->"contacts-filled";"star"->"star-fill";"groups"->"groups-filled";"manage"->"manage-filled";"settings"->"settings-filled";else->icon}
@Composable internal fun IconTap(icon:String,label:String,color:Color,enabled:Boolean=true,glyphSize:Int=21,action:()->Unit) {
    Box(Modifier.size(width=48.dp,height=48.dp).semantics { contentDescription=label }.clip(RoundedCornerShape(10.dp)).clickable(enabled=enabled,onClick=action),
        contentAlignment=Alignment.Center) { Glyph(icon,if(enabled) color else color.copy(alpha=.28f),glyphSize) }
}

/** Native resolution-independent strokes, measured around the reference's 24-unit outlines. */
@Composable internal fun Glyph(name:String,color:Color,size:Int) {
    Canvas(Modifier.size(size.dp)) {
        val factor=this.size.width/24f
        withTransform({scale(factor,factor,pivot=androidx.compose.ui.geometry.Offset.Zero)}) {
            fun line(a:Float,b:Float,c:Float,d:Float) = drawLine(color,androidx.compose.ui.geometry.Offset(a,b),androidx.compose.ui.geometry.Offset(c,d),1.6f,StrokeCap.Round)
            fun circle(x:Float,y:Float,r:Float,fill:Boolean=false)=drawCircle(color,r,androidx.compose.ui.geometry.Offset(x,y),style=if(fill) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
            fun path(fill:Boolean=false,block:Path.()->Unit) {
                drawPath(Path().apply(block),color,style=if(fill) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            fun rect(x:Float,y:Float,w:Float,h:Float,r:Float,fill:Boolean=false) = drawRoundRect(color,androidx.compose.ui.geometry.Offset(x,y),androidx.compose.ui.geometry.Size(w,h),androidx.compose.ui.geometry.CornerRadius(r,r),style=if(fill) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
            when(name) {
                "back" -> path { moveTo(15f,4f);lineTo(7f,12f);lineTo(15f,20f) }
                "edit" -> { path { moveTo(4f,20f);lineTo(5f,15f);lineTo(17f,3f);lineTo(21f,7f);lineTo(9f,19f);close() };line(14f,6f,18f,10f) }
                "more" -> { circle(12f,5f,1.6f,true);circle(12f,12f,1.6f,true);circle(12f,19f,1.6f,true) }
                "email" -> {rect(2f,5f,20f,14f,1.5f);path{moveTo(2f,6f);lineTo(12f,14f);lineTo(22f,6f)};line(2f,19f,9f,12f);line(15f,12f,22f,19f)}
                "video" -> {rect(2f,6f,13f,12f,2f);path{moveTo(15f,10f);lineTo(22f,6f);lineTo(22f,18f);lineTo(15f,14f);close()}}
                "briefcase" -> {rect(2f,7f,20f,14f,2f);path{moveTo(8f,7f);lineTo(8f,3f);lineTo(16f,3f);lineTo(16f,7f)};line(2f,13f,22f,13f);rect(10f,11f,4f,4f,1f)}
                "tag" -> {path{moveTo(3f,12f);lineTo(12f,3f);lineTo(20f,3f);lineTo(22f,5f);lineTo(22f,13f);lineTo(13f,22f);close()};circle(16.5f,8f,1.6f)}
                "note" -> {rect(3f,5f,17f,17f,2f);path{moveTo(9f,16f);lineTo(10f,12f);lineTo(20f,2f);lineTo(23f,5f);lineTo(13f,15f);close()}}
                "share" -> {circle(5f,12f,2.7f);circle(19f,4f,2.7f);circle(19f,20f,2.7f);line(7.5f,10.5f,16.5f,5.5f);line(7.5f,13.5f,16.5f,18.5f)}
                "send" -> path{moveTo(2f,3f);lineTo(22f,12f);lineTo(2f,21f);lineTo(6f,12f);lineTo(2f,3f);moveTo(6f,12f);lineTo(22f,12f)}
                "export" -> {rect(4f,7f,16f,15f,2f);line(12f,12f,12f,2f);path{moveTo(8f,6f);lineTo(12f,2f);lineTo(16f,6f)}}
                "copy" -> {rect(3f,7f,13f,15f,1.5f);path{moveTo(8f,7f);lineTo(8f,2f);lineTo(16f,2f);lineTo(21f,7f);lineTo(21f,17f);lineTo(16f,17f)}}
                "qr" -> {rect(2f,2f,8f,8f,0.4f);rect(14f,2f,8f,8f,0.4f);rect(2f,14f,8f,8f,0.4f);rect(5f,5f,2f,2f,0f,true);rect(17f,5f,2f,2f,0f,true);rect(5f,17f,2f,2f,0f,true);listOf(14f to 14f,18f to 14f,14f to 18f,20f to 20f).forEach{rect(it.first,it.second,2f,2f,0f,true)}}
                "birthday" -> {rect(2f,12f,20f,9f,2f);path{moveTo(2f,15f);cubicTo(5f,18f,7f,12f,11f,15f);cubicTo(15f,18f,17f,12f,22f,15f)};line(12f,12f,12f,7f);path(true){moveTo(12f,2f);cubicTo(8f,7f,10f,9f,12f,8f);cubicTo(16f,8f,14f,4f,12f,2f)}}
                "globe" -> {circle(12f,12f,10f);path{moveTo(12f,2f);cubicTo(4f,7f,4f,17f,12f,22f);cubicTo(20f,17f,20f,7f,12f,2f)};line(2f,12f,22f,12f)}
                "pin" -> {path{moveTo(12f,22f);cubicTo(10f,20f,3f,13f,4f,8f);cubicTo(5f,0f,19f,0f,20f,8f);cubicTo(21f,13f,14f,20f,12f,22f)};circle(12f,9f,3f)}
                "info" -> {circle(12f,12f,10f);circle(12f,7f,1f,true);line(12f,11f,12f,17f)}
                "help" -> {circle(12f,12f,10f);path{moveTo(9f,8f);cubicTo(9f,4f,16f,4f,16f,8f);cubicTo(16f,11f,12f,11f,12f,14f)};circle(12f,17.5f,.9f,true)}
                "restore" -> {path{moveTo(9f,4f);lineTo(3f,10f);lineTo(9f,16f);moveTo(3f,10f);lineTo(14f,10f);cubicTo(22f,10f,23f,21f,14f,21f)}}
                "trash" -> {line(3f,6f,21f,6f);path{moveTo(6f,6f);lineTo(7f,21f);lineTo(17f,21f);lineTo(18f,6f);moveTo(9f,6f);lineTo(9f,3f);lineTo(15f,3f);lineTo(15f,6f)};line(10f,9f,10f,18f);line(14f,9f,14f,18f)}
                "refresh" -> {path{moveTo(4f,10f);cubicTo(5f,0f,18f,1f,20f,8f);lineTo(20f,3f);moveTo(20f,8f);lineTo(15f,8f);moveTo(20f,14f);cubicTo(19f,24f,6f,23f,4f,16f);lineTo(4f,21f);moveTo(4f,16f);lineTo(9f,16f)}}
                "shield" -> {path{moveTo(12f,2f);lineTo(21f,6f);lineTo(20f,13f);cubicTo(19f,18f,15f,21f,12f,22f);cubicTo(9f,21f,5f,18f,4f,13f);lineTo(3f,6f);close()};path{moveTo(8f,12f);lineTo(11f,15f);lineTo(16f,9f)}}
                "file","csv" -> {path{moveTo(5f,2f);lineTo(15f,2f);lineTo(20f,7f);lineTo(20f,22f);lineTo(5f,22f);close();moveTo(15f,2f);lineTo(15f,7f);lineTo(20f,7f)};line(8f,12f,17f,12f);line(8f,16f,17f,16f)}
                "sim" -> {path{moveTo(7f,2f);lineTo(17f,2f);lineTo(21f,6f);lineTo(21f,22f);lineTo(3f,22f);lineTo(3f,6f);close()};rect(7f,10f,10f,8f,1f);line(12f,10f,12f,18f);line(7f,14f,17f,14f)}
                "import-vcard","export-vcard" -> {path{moveTo(7f,2f);lineTo(15f,2f);lineTo(20f,7f);lineTo(20f,12f);moveTo(15f,2f);lineTo(15f,7f);lineTo(20f,7f);moveTo(20f,18f);lineTo(20f,22f);lineTo(7f,22f);lineTo(7f,18f);moveTo(7f,8f);lineTo(7f,2f)};if(name=="import-vcard"){line(2f,14f,15f,14f);path{moveTo(11f,10f);lineTo(15f,14f);lineTo(11f,18f)}}else{line(10f,14f,23f,14f);path{moveTo(19f,10f);lineTo(23f,14f);lineTo(19f,18f)}}}
                "backup-history" -> {path{moveTo(7f,2f);lineTo(15f,2f);lineTo(20f,7f);lineTo(20f,22f);lineTo(13f,22f);moveTo(7f,12f);lineTo(7f,2f);moveTo(15f,2f);lineTo(15f,7f);lineTo(20f,7f)};circle(8f,17f,5f);path{moveTo(5.5f,17f);lineTo(7.3f,19f);lineTo(10.5f,15f)}}
                "cloud-off" -> {path{moveTo(5f,18f);cubicTo(-1f,16f,2f,8f,7f,9f);cubicTo(6f,0f,20f,1f,20f,10f);cubicTo(27f,12f,23f,20f,17f,18f)};line(3f,3f,21f,21f)}
                "palette" -> {path{moveTo(21f,10f);cubicTo(21f,3f,13f,1f,8f,3f);cubicTo(-1f,6f,1f,16f,8f,21f);cubicTo(12f,23f,15f,21f,13f,17f);cubicTo(12f,14f,21f,16f,21f,10f);close()};circle(7f,9f,1.3f,true);circle(10f,6f,1.3f,true);circle(15f,6.5f,1.3f,true);circle(18f,10f,1.3f,true)}
                "cloud" -> {path{moveTo(5f,18f);cubicTo(-1f,16f,2f,8f,7f,9f);cubicTo(6f,0f,20f,1f,20f,10f);cubicTo(27f,12f,23f,20f,17f,18f)};line(12f,22f,12f,11f);path{moveTo(8f,15f);lineTo(12f,11f);lineTo(16f,15f)}}
                "folder" -> path{moveTo(2f,5f);lineTo(9f,5f);lineTo(12f,8f);lineTo(22f,8f);lineTo(22f,21f);lineTo(2f,21f);close()}
                "warning" -> {circle(12f,12f,10f);line(12f,6f,12f,13f);circle(12f,17f,1f,true)}
                "check" -> path{moveTo(4f,12f);lineTo(9f,17f);lineTo(21f,5f)}
                "merge" -> {circle(6.5f,7f,3f);circle(15.5f,7f,3f);path{moveTo(1f,20f);cubicTo(1f,12f,11f,12f,12f,20f);close();moveTo(13f,14f);cubicTo(18f,11f,22f,14f,22f,18f)};line(18.5f,17f,18.5f,23f);line(15.5f,20f,21.5f,20f)}
                "reorder" -> {line(2f,6f,20f,6f);path{moveTo(16f,2f);lineTo(20f,6f);lineTo(16f,10f)};line(20f,16f,2f,16f);path{moveTo(6f,12f);lineTo(2f,16f);lineTo(6f,20f);moveTo(13f,22f);lineTo(14f,18f);lineTo(20f,12f)}}
                "home" -> path{moveTo(2f,11f);lineTo(12f,2f);lineTo(22f,11f);moveTo(5f,9f);lineTo(5f,22f);lineTo(19f,22f);lineTo(19f,9f);moveTo(10f,22f);lineTo(10f,14f);lineTo(14f,14f);lineTo(14f,22f)}
                "school" -> path{moveTo(1f,9f);lineTo(12f,3f);lineTo(23f,9f);lineTo(12f,15f);close();moveTo(5f,12f);lineTo(5f,19f);lineTo(12f,22f);lineTo(19f,19f);lineTo(19f,12f)}
                "plus" -> {line(12f,4f,12f,20f);line(4f,12f,20f,12f)}
                "menu" -> {listOf(6f,12f,18f).forEach{line(3f,it,21f,it)}}
                "close" -> {line(6f,6f,18f,18f);line(18f,6f,6f,18f)}
                "search" -> {circle(10f,10f,6.7f);line(15f,15f,21f,21f)}
                "chevron" -> path { moveTo(9f,5f);lineTo(16f,12f);lineTo(9f,19f) }
                "mic" -> { rect(9f,2f,6f,13f,3f);path{moveTo(5f,10f);cubicTo(5f,20f,19f,20f,19f,10f)};line(12f,18f,12f,22f);line(8f,22f,16f,22f) }
                "sliders" -> { listOf(5f,12f,19f).forEachIndexed { i,y -> val x=if(i==1)8f else 15f;line(2f,y,x-2f,y);line(x+2f,y,22f,y);circle(x,y,2.2f)} }
                "star","star-fill" -> path(name=="star-fill"){ moveTo(12f,2f);lineTo(15f,9f);lineTo(23f,9.5f);lineTo(17f,14.5f);lineTo(19f,22f);lineTo(12f,17.6f);lineTo(5f,22f);lineTo(7f,14.5f);lineTo(1f,9.5f);lineTo(9f,9f);close() }
                "phone" -> path{moveTo(6f,3f);cubicTo(4f,2f,2f,5f,3f,8f);cubicTo(5f,15f,9f,19f,16f,21f);cubicTo(19f,22f,22f,19f,21f,17f);lineTo(17f,14f);cubicTo(16f,13f,14f,16f,13f,15f);cubicTo(10f,13f,8f,10f,9f,9f);lineTo(11f,7f);lineTo(8f,3f);close()}
                "message" -> path{moveTo(7f,18f);lineTo(3f,22f);lineTo(4f,16f);cubicTo(-2f,9f,4f,3f,12f,3f);cubicTo(26f,3f,26f,20f,12f,20f);cubicTo(10f,20f,9f,20f,7f,18f);close()}
                "person" -> {circle(12f,7f,4f);path{moveTo(3f,22f);cubicTo(3f,11f,21f,11f,21f,22f);close()}}
                "groups","groups-filled" -> {val filled=name=="groups-filled";circle(8f,7f,3.5f,filled);circle(17f,8f,3f,filled);path(filled){moveTo(1f,21f);cubicTo(1f,11f,15f,11f,15f,21f);close()};path(filled){moveTo(15f,14f);cubicTo(21f,14f,23f,18f,23f,21f);lineTo(16f,21f);close()}}
                "contacts","contacts-filled" -> {
                    rect(5f,2f,16f,20f,2.5f,name=="contacts-filled")
                    listOf(6f,12f,18f).forEach{line(2f,it,8f,it)}
                    val fg=if(name=="contacts-filled")Color.White else color
                    drawCircle(fg,3f,androidx.compose.ui.geometry.Offset(13f,8f),style=if(name=="contacts-filled") androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
                    drawPath(Path().apply{moveTo(8f,18f);cubicTo(8f,12f,18f,12f,18f,18f);close()},fg,style=if(name=="contacts-filled") androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
                }
                "manage","manage-filled" -> {val filled=name=="manage-filled";rect(2f,7f,20f,15f,2f,filled);path{moveTo(8f,7f);lineTo(8f,3f);lineTo(16f,3f);lineTo(16f,7f)};val wrench=Path().apply{moveTo(7f,18f);lineTo(11f,14f);cubicTo(10f,10f,15f,8f,17f,10f);lineTo(14f,13f);lineTo(17f,15f);cubicTo(16f,18f,13f,17f,12f,17f);lineTo(9f,21f)};drawPath(wrench,if(filled)Color.White else color,style=Stroke(1.6f,cap=StrokeCap.Round,join=StrokeJoin.Round))}
                "settings","settings-filled" -> {
                    // Rounded eight-tooth gear traced to the reference silhouette: radially symmetric,
                    // rounded tooth shoulders and valleys rather than the old pointed four-vertex teeth.
                    val filled=name=="settings-filled"
                    fun polar(r:Float,a:Double)=androidx.compose.ui.geometry.Offset(12f+(kotlin.math.cos(a)*r).toFloat(),12f+(kotlin.math.sin(a)*r).toFloat())
                    val gear=Path().apply{
                        for(index in 0..7){
                            val c=-Math.PI/2+index*Math.PI/4
                            val start=polar(7.85f,c-Math.PI/8);val flank=polar(7.85f,c-.24)
                            if(index==0)moveTo(start.x,start.y)else lineTo(start.x,start.y)
                            lineTo(flank.x,flank.y)
                            val h1=polar(7.85f,c-.19);val h2=polar(8.65f,c-.18);val h3=polar(9.5f,c-.18)
                            cubicTo(h1.x,h1.y,h2.x,h2.y,h3.x,h3.y)
                            val a1=polar(10.55f,c-.16);val a2=polar(10.55f,c+.16);val a3=polar(9.5f,c+.18)
                            cubicTo(a1.x,a1.y,a2.x,a2.y,a3.x,a3.y)
                            val b1=polar(8.65f,c+.18);val b2=polar(7.85f,c+.19);val b3=polar(7.85f,c+.24)
                            cubicTo(b1.x,b1.y,b2.x,b2.y,b3.x,b3.y)
                            val end=polar(7.85f,c+Math.PI/8);lineTo(end.x,end.y)
                        }
                        close()
                    }
                    drawPath(gear,color,style=if(filled)androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f,cap=StrokeCap.Round,join=StrokeJoin.Round))
                    if(filled)drawCircle(Color.White,3.4f,androidx.compose.ui.geometry.Offset(12f,12f))else circle(12f,12f,3.4f)
                }
            }
        }
    }
}
