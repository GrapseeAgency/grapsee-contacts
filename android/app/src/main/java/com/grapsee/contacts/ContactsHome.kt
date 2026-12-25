package com.grapsee.contacts

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale

internal data class HomeColors(val canvas: Color, val row: Color, val card: Color, val rule: Color,
    val ink: Color, val muted: Color, val cobalt: Color, val pill: Color, val rail: Color, val header: Color)
@Composable internal fun homeColors(): HomeColors =
    if (isSystemInDarkTheme()) HomeColors(Color(0xff17191d),Color(0xff1e2025),Color(0xff25282e),Color(0xff40434a),
        Color(0xfff0f2f6),Color(0xffb4bdcb),Color(0xff8db4ff),Color(0xff243958),Color(0xff22262c),Color(0xff21242a))
    else HomeColors(Color(0xfffaf9f5),Color(0xfffdfcf8),Color(0xfffbf4ea),Color(0xffd8d5ce),
        Color(0xff171b22),Color(0xff5d626a),Color(0xff245abb),Color(0xffdfe7f9),Color(0xfff1eee8),Color(0xfff8f5ee))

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

@Composable internal fun ContactsHome(
    vm: BookModel, query: String, updateQuery: (String) -> Unit, stars: Boolean, updateStars: (Boolean) -> Unit,
    addLocal: () -> Unit, openEntry: (Entry) -> Unit, metadata: PeopleMetadata, navigate: (String) -> Unit,
    requestedMenu:String?=null,menuConsumed:()->Unit={},
) {
    val ctx = LocalContext.current
    val p = homeColors()
    val device = vm.device
    var label by remember(device.enabled,device.sessionGeneration) { mutableStateOf<String?>(null) }
    var sheet by remember(device.enabled,device.sessionGeneration) { mutableStateOf<String?>(null) }
    LaunchedEffect(requestedMenu){if(requestedMenu!=null){sheet=requestedMenu;menuConsumed()}}
    var numberAction by remember(device.enabled,device.sessionGeneration) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var nameSort by rememberSaveable { mutableStateOf(false) }
    var cardQuery by remember(device.enabled,device.sessionGeneration) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val lazyState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { device.connect(); label = null; updateStars(false); sheet = null }
        else vm.notice = "Device contact access was not granted. Your private address book is still available."
    }
    val all = if (device.enabled) device.directory.people.map { Entry(it.contact, it) }
        else vm.rows.map { Entry(it, localGroups=metadata.localGroups(it.id)) }
    val ordered = remember(all) {
        val rank = Directory.visible(all.map { it.person }, "").mapIndexed { i,c -> c.id to i }.toMap()
        all.sortedBy { rank[it.person.id] ?: Int.MAX_VALUE }
    }
    val favorites = ordered.filter { it.person.favorite }
    val actualGroups=if(device.enabled)all.filter{it.system?.groupsKnown!=false}.flatMap{it.groups}.distinct().sorted()else metadata.labels.keys.sorted()
    val allGroups=featuredLabels(actualGroups,listOf("Family","Work","Friends"))
    fun groupName(key:String)=groupTitle(key).let{if(key.startsWith("label:")&&it in setOf("All","Favorites","Unlabeled","Unlabeled Contacts"))"$it (label)"else if(key==GROUP_UNLABELED)"Unlabeled"else it}
    val groupKeys=allGroups.map(::groupLabelKey)
    val cues=peopleCues(all)
    val card = ordered.find { it.person.id == (if (device.enabled) device.deviceCard else device.localCard) }
    val matches=filterPeople(ordered,query,if(stars)"Favorites"else"All",metadata::groups)
    val visible=groupMembers(matches,label?:GROUP_ALL,metadata::groups).let { if(nameSort)it.reversed()else it }
    LaunchedEffect(groupKeys,label){if(label?.let{it!=GROUP_UNLABELED&&it !in groupKeys}==true)label=null}
    LaunchedEffect(device.enabled,device.sessionGeneration){if(device.enabled){updateStars(false);updateQuery("")}}
    val sections = visible.groupBy { contactSection(it.person.name) }.entries
        .sortedWith(compareBy<Map.Entry<String,List<Entry>>> { if (it.key == "#") 1 else 0 }.thenBy { if (nameSort) -it.key[0].code else it.key[0].code })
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
    fun chooseSource() {
        if (device.enabled) { metadata.clearDeviceSession(); device.disconnect(); label = null; updateStars(false); updateQuery(""); sheet = null }
        else sheet = "connect"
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
    val mainItemIndices = linkedMapOf<String,Int>()
    var nextIndex = 1 // The header block is one lazy item.
    sections.forEach { (key, list) -> mainItemIndices[key] = nextIndex; nextIndex += list.size + 1 }
    val voice = rememberOnDeviceVoice(updateQuery) { vm.notice = it }

    Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().imePadding()) {
        Box(Modifier.weight(1f)) {
            LazyColumn(state = lazyState, modifier = Modifier.fillMaxSize().testTag("contacts-list"), contentPadding = PaddingValues(bottom = 6.dp)) {
                item(key = "home-top") {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(28.dp))
                        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape).clickable { if(card==null) sheet="card" else navigate("card") }, contentAlignment = Alignment.Center) {
                                if (card != null) HomeAvatar(card,p,30) else Glyph("person",p.muted,24)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Contacts",fontSize = 20.sp,fontWeight = FontWeight.SemiBold,color = p.ink)
                                Text("${all.size} ${if (all.size == 1) "contact" else "contacts"} • ${if(device.enabled)"Device"else"Private"}",fontSize = 12.sp,color = p.muted)
                            }
                            IconTap("plus","Add person",p.ink,action=::add)
                            IconTap("menu","Menu",p.ink) { sheet = "menu" }
                        }
                        Spacer(Modifier.height(13.dp))
                        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth().heightIn(min = 42.dp)
                            .shadow(1.dp,RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)).background(p.row)
                            .border(1.dp,p.rule,RoundedCornerShape(8.dp)).padding(start = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Glyph("search",p.muted,20)
                            Spacer(Modifier.width(8.dp))
                            BasicTextField(query,updateQuery,singleLine = true,
                                textStyle = TextStyle(color = p.ink,fontSize = 14.sp),
                                cursorBrush = SolidColor(p.cobalt),
                                modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { if(it.isFocused) navigate("search") }.semantics { contentDescription = "Search contacts" },
                                decorationBox = { inner ->
                                    Box {
                                        if (query.isEmpty()) Text(if (all.isEmpty()) "Search contacts" else "Search ${all.size} contacts...",
                                            color = p.muted,fontSize = 14.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                                        inner()
                                    }
                                })
                            if (query.isNotEmpty()) IconTap("close","Clear search",p.muted) { updateQuery("") }
                            IconTap("mic",if (voice.listening) "Stop voice search" else "Voice search",
                                if (voice.listening) p.cobalt else p.muted,action=voice.startOrStop)
                            IconTap("sliders","Sort and filter",p.muted) { sheet = "filter" }
                        }
                        Spacer(Modifier.height(14.dp))
                        LazyRow(contentPadding = PaddingValues(horizontal = 15.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            val chips = listOf(GROUP_ALL to all.size, GROUP_FAVORITES to favorites.size) +
                                groupKeys.map { key -> key to groupMembers(all,key,metadata::groups).size } +
                                (GROUP_UNLABELED to groupMembers(all,GROUP_UNLABELED,metadata::groups).size)
                            items(chips,key = { it.first }) { (key,count) ->
                                val title=groupName(key)
                                val active = when (key) { GROUP_ALL -> !stars && label == null; GROUP_FAVORITES -> stars; else -> !stars && label == key }
                                Column(Modifier.testTag("filter-" + title).heightIn(min = 39.dp).clip(RoundedCornerShape(18.dp))
                                    .background(if (active) p.pill else p.canvas)
                                    .then(if (active) Modifier else Modifier.border(1.dp,p.rule,RoundedCornerShape(18.dp)))
                                    .clickable { updateStars(key == GROUP_FAVORITES); label = key.takeUnless { it == GROUP_ALL || it == GROUP_FAVORITES };scope.launch{lazyState.scrollToItem(0)} }
                                    .padding(horizontal = 12.dp,vertical = 5.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(title,color = if (active) p.cobalt else p.ink,fontSize = 12.sp,fontWeight = FontWeight.Medium)
                                    Text("($count)",fontSize = 11.sp,color = if (active) p.cobalt else p.muted)
                                }
                            }
                        }
                        if (query.isBlank() && !stars && label == null) {
                        Spacer(Modifier.height(14.dp))
                        Text("MY CARD",fontSize = 12.sp,color = p.muted,modifier = Modifier.padding(horizontal = 15.dp))
                        Spacer(Modifier.height(7.dp))
                        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth().heightIn(min = 70.dp)
                            .shadow(2.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
                            .background(p.card).border(1.dp,p.rule,RoundedCornerShape(11.dp))
                            .clickable { if (card == null) sheet = "card" else navigate("card") }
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
                        Spacer(Modifier.height(15.dp))
                        Row(Modifier.padding(horizontal = 15.dp),verticalAlignment = Alignment.CenterVertically) {
                            Glyph("star-fill",p.cobalt,14)
                            Spacer(Modifier.width(5.dp))
                            Text("FAVORITES (${minOf(6,favorites.size)})",fontSize = 12.sp,color = p.muted)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (favorites.isEmpty()) Text("Star a contact to keep them close.",fontSize = 12.sp,color = p.muted,modifier = Modifier.padding(horizontal = 15.dp,vertical = 12.dp))
                        else if (query.isBlank() && !stars && label == null) LazyRow(contentPadding = PaddingValues(horizontal = 15.dp),horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(favorites.take(6),key = { "fav:" + it.person.id }) { entry ->
                                Column(Modifier.width(53.dp).semantics{contentDescription=personActionName(entry,cues[entry.person.id])}.clickable { open(entry) },horizontalAlignment = Alignment.CenterHorizontally) {
                                    HomeAvatar(entry,p,49)
                                    Spacer(Modifier.height(3.dp))
                                    Text(entry.person.name,fontSize = 12.sp,lineHeight = 14.sp,color = p.ink,maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }
                            }
                        }
                        Spacer(Modifier.height(15.dp))
                        if (!device.enabled) {
                            Row(Modifier.padding(horizontal=15.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp))
                                .border(1.dp,p.rule,RoundedCornerShape(9.dp)).clickable { sheet = "connect" }.padding(9.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                Glyph("contacts",p.cobalt,20); Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)){
                                    Text("Connect device contacts",fontSize=13.sp,fontWeight=FontWeight.Medium,color=p.ink)
                                    Text("Optional · private address book kept separate",fontSize=11.sp,color=p.muted)
                                }; Glyph("chevron",p.muted,15)
                            }
                            Spacer(Modifier.height(10.dp))
                        }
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
                            IconTap("phone","Open dialer for "+personActionName(entry,cue),p.ink,enabled=hasPhone) { startCommunication(entry,false) }
                            IconTap("message","Draft message for "+personActionName(entry,cue),p.ink,enabled=hasPhone) { startCommunication(entry,true) }
                        }
                        HorizontalDivider(Modifier.padding(start=59.dp,end=18.dp),color=p.rule)
                    }
                }
            }
            val firstVisible = lazyState.firstVisibleItemIndex
            if (sections.isNotEmpty()) {
                // Reserve rail for the list; header controls remain unobstructed.
                val topVisible = lazyState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 1 }
                val start = if (firstVisible == 0) (topVisible?.offset ?: Int.MAX_VALUE) else 0
                if (start != Int.MAX_VALUE) BoxWithConstraints(Modifier.align(Alignment.TopEnd).fillMaxHeight().width(19.dp).padding(end=3.dp)) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val railTop = with(density) { start.coerceAtLeast(0).toDp() }.coerceAtMost(maxHeight)
                    if(maxHeight - railTop > 88.dp) Column(Modifier.padding(top=railTop).heightIn(max=maxHeight-railTop)
                        .clip(RoundedCornerShape(9.dp)).background(p.rail).verticalScroll(rememberScrollState()).padding(vertical=4.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("•",fontSize=12.sp,color=p.muted)
                        (('A'..'Z').map(Char::toString) + "#").forEach { letter ->
                            Text(letter,color=if(mainItemIndices.containsKey(letter)) p.cobalt else p.muted.copy(alpha=.7f),
                                fontSize=10.sp,lineHeight=12.sp,modifier=Modifier.width(18.dp).heightIn(min=12.dp)
                                    .clickable(enabled=mainItemIndices.containsKey(letter)) {
                                        mainItemIndices[letter]?.let { index -> scope.launch { lazyState.scrollToItem(index) } }
                                    },textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }
        HorizontalDivider(color=p.rule)
        Row(Modifier.fillMaxWidth().background(p.canvas).padding(top=5.dp,bottom=5.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
            listOf("Favorites" to "star", "Contacts" to "contacts", "Groups" to "groups", "Fix & Manage" to "manage", "Settings" to "settings")
                .forEach { (title,icon) ->
                    val active = title == "Favorites" && stars || title == "Contacts" && !stars
                    Column(Modifier.weight(1f).testTag("nav-" + title).heightIn(min=48.dp).clickable {
                        when(title) {
                            "Favorites" -> { navigate("favorites") }
                            "Contacts" -> { updateStars(false);updateQuery("");label=null;scope.launch { lazyState.scrollToItem(0) } }
                            "Groups" -> navigate("groups")
                            "Fix & Manage" -> navigate("duplicates")
                            else -> sheet="settings"
                        }
                    }.padding(horizontal=2.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                        Glyph(if(title=="Contacts" && active) "contacts-filled" else icon,if(active) p.cobalt else p.muted,24)
                        Spacer(Modifier.height(3.dp))
                        Text(title,fontSize=10.sp,color=if(active) p.cobalt else p.muted,
                            textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=2)
                    }
                }
        }
    }
    val currentSheet = sheet
    if(currentSheet != null) TactileSheet(
        title=when(currentSheet) { "card" -> "My Card"; "connect" -> "Device contacts"; "add" -> "Add contact"; "filter" -> "Sort and filter"; "manage" -> "Fix & Manage"; "groups" -> "Groups"; "settings" -> "Settings"; else -> "Contacts" },
        p=p,close={sheet=null}
    ) {
        when(currentSheet) {
            "connect" -> {
                Text("Allow Grapsee Contacts to show the contacts stored on your device. They remain separate from your private Grapsee address book. Nothing is imported, edited or uploaded automatically.",color=p.muted,fontSize=14.sp)
                SheetRow("contacts","Connect device contacts","Android asks for permission.",p) {
                    if (device.hasPermission()) { device.connect();label=null;updateStars(false);sheet=null }
                    else grant.launch(Manifest.permission.READ_CONTACTS)
                }
                SheetRow("settings","App permission settings","Manage access if it was previously denied.",p) { openIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",ctx.packageName,null))) }
            }
            "card" -> {
                Text("Choose your own contact. No phone number or profile is guessed.",fontSize=13.sp,color=p.muted)
                if(card != null) SheetRow("person",card.person.name,"Open My Card",p) { sheet=null;navigate("card") }
                if(card != null) SheetRow("close","Clear My Card","Does not delete any contact.",p) { device.setCard(null);sheet=null }
                if(ordered.isEmpty()) SheetRow("plus","Add person","Create your contact first.",p) { sheet=null;add() }
                if (ordered.isNotEmpty()) OutlinedTextField(cardQuery,{ cardQuery=it },label={ Text("Find your contact") },singleLine=true,modifier=Modifier.fillMaxWidth())
                val candidates=filterPeople(ordered,cardQuery,"All",metadata::groups)
                candidates.take(40).forEach { entry -> SheetRow("person",entry.person.name,"Use as My Card • "+chooserCaption(entry,cues[entry.person.id],entry.groups),p) {
                    if((entry.system==null||device.canUseDevice())&&liveEntry(entry.person.id,entry.system!=null)!=null){device.setCard(entry.person.id);cardQuery="";sheet=null;navigate("card")}else vm.notice="Device contacts are no longer available."
                } }
                if(candidates.size>40) Text("Type a name to narrow the list.",fontSize=12.sp,color=p.muted)
            }
            "add" -> {
                SheetRow("contacts","Add to device contacts","Opens your device’s contact editor. You choose where to save.",p) {
                    sheet=null;if(device.canUseDevice())openIntent(Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE))else vm.notice="Device contacts are no longer available."
                }
                SheetRow("plus","Add to private Grapsee address book","Stays in Grapsee Contacts.",p) {
                    sheet=null;metadata.clearDeviceSession();device.disconnect();label=null;updateStars(false);updateQuery("");addLocal()
                }
            }
            "filter" -> {
                SheetRow("sliders",if(nameSort) "Sort A to Z" else "Sort Z to A","Change alphabetical order.",p) { nameSort=!nameSort;sheet=null }
                SheetRow("groups","Filter groups","Show a selected label.",p) { sheet="groups" }
                SheetRow("contacts","All contacts","Clear filters.",p) { label=null;updateStars(false);updateQuery("");sheet=null }
            }
            "groups" -> {
                Text(if(device.enabled) "Labels on your device · read only" else "Labels in your private Grapsee address book.",fontSize=13.sp,color=p.muted)
                (groupKeys + GROUP_UNLABELED).forEach { key -> SheetRow("groups",groupName(key),"${groupMembers(all,key,metadata::groups).size} contacts",p) { label=key;updateStars(false);sheet=null } }
                SheetRow("contacts","All contacts","Remove group filter.",p) { label=null;updateStars(false);sheet=null }
            }
            else -> {
                Text(if(device.enabled) "Showing contacts from your device." else "Showing your private Grapsee address book.",color=p.muted,fontSize=13.sp)
                SheetRow("contacts",if(device.enabled) "Use private address book" else "Connect device contacts",
                    if(device.enabled) "Disconnect device access in Grapsee." else "Optional, read-only access.",p,::chooseSource)
                if(device.enabled) SheetRow("settings","Refresh device contacts","Reload the current device directory.",p) { if(device.canUseDevice())device.reload();sheet=null }
                SheetRow("person","My Card","Choose your own contact.",p) { sheet="card" }
                SheetRow("plus","Add person","Create a contact.",p) { sheet=null;add() }
                SheetRow("groups","Groups & Labels","Browse or manage contact labels.",p) { sheet=null;navigate("groups") }
                SheetRow("merge","Merge & Fix Duplicates","Review private duplicates.",p) { sheet=null;navigate("duplicates") }
                SheetRow("export","Import, Export & Backup","Manage selected local files.",p) { sheet=null;navigate("import") }
                SheetRow("trash","Recently Deleted","Review private deleted contacts.",p) { sheet=null;navigate("trash") }
                if(device.enabled) SheetRow("contacts","Open device contacts","Edit or manage contacts in the system app with your confirmation.",p) {
                    sheet=null;if(device.canUseDevice())openIntent(Intent(Intent.ACTION_VIEW,ContactsContract.Contacts.CONTENT_URI))else vm.notice="Device contacts are no longer available."
                }
                SheetRow("settings","App permission settings","Manage system access.",p) { openIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",ctx.packageName,null))) }
            }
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

@Composable internal fun TactileSheet(title:String,p:HomeColors,close:()->Unit,content:@Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.padding(16.dp).widthIn(max=500.dp).fillMaxWidth().heightIn(max=610.dp)
            .shadow(9.dp,RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(p.card)
            .border(1.dp,p.rule,RoundedCornerShape(22.dp)).padding(18.dp)) {
            Text(title,color=p.ink,fontSize=20.sp,fontWeight=FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
            Spacer(Modifier.height(12.dp)); HorizontalDivider(color=p.rule)
            TextButton(onClick=close,modifier=Modifier.align(Alignment.End)) { Text("Close",color=p.cobalt) }
        }
    }
}
@Composable internal fun SheetRow(icon:String,title:String,subtitle:String,p:HomeColors,action:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(p.row)
        .border(1.dp,p.rule,RoundedCornerShape(13.dp)).clickable(onClick=action).padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(p.pill),contentAlignment=Alignment.Center) { Glyph(icon,p.cobalt,20) }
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
    Box(Modifier.size(size.dp).clip(CircleShape).background(if (isSystemInDarkTheme()) p.pill else pair.first),contentAlignment=Alignment.Center) {
        image?.let { Image(it,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop) }
            ?: Text(initials,fontSize=(size*.42f).sp,color=if(isSystemInDarkTheme()) p.cobalt else pair.second,fontWeight=FontWeight.Medium,maxLines=1)
    }
}
@Composable internal fun IconTap(icon:String,label:String,color:Color,enabled:Boolean=true,action:()->Unit) {
    Box(Modifier.size(width=48.dp,height=48.dp).semantics { contentDescription=label }.clip(RoundedCornerShape(10.dp)).clickable(enabled=enabled,onClick=action),
        contentAlignment=Alignment.Center) { Glyph(icon,if(enabled) color else color.copy(alpha=.28f),24) }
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
                "restore" -> {path{moveTo(9f,4f);lineTo(3f,10f);lineTo(9f,16f);moveTo(3f,10f);lineTo(14f,10f);cubicTo(22f,10f,23f,21f,14f,21f)}}
                "trash" -> {line(3f,6f,21f,6f);path{moveTo(6f,6f);lineTo(7f,21f);lineTo(17f,21f);lineTo(18f,6f);moveTo(9f,6f);lineTo(9f,3f);lineTo(15f,3f);lineTo(15f,6f)};line(10f,9f,10f,18f);line(14f,9f,14f,18f)}
                "refresh" -> {path{moveTo(4f,10f);cubicTo(5f,0f,18f,1f,20f,8f);lineTo(20f,3f);moveTo(20f,8f);lineTo(15f,8f);moveTo(20f,14f);cubicTo(19f,24f,6f,23f,4f,16f);lineTo(4f,21f);moveTo(4f,16f);lineTo(9f,16f)}}
                "shield" -> {path{moveTo(12f,2f);lineTo(21f,6f);lineTo(20f,13f);cubicTo(19f,18f,15f,21f,12f,22f);cubicTo(9f,21f,5f,18f,4f,13f);lineTo(3f,6f);close()};path{moveTo(8f,12f);lineTo(11f,15f);lineTo(16f,9f)}}
                "file","sim" -> {path{moveTo(5f,2f);lineTo(15f,2f);lineTo(20f,7f);lineTo(20f,22f);lineTo(5f,22f);close();moveTo(15f,2f);lineTo(15f,7f);lineTo(20f,7f)};if(name=="file"){line(8f,12f,17f,12f);line(8f,16f,17f,16f)}else{rect(8f,12f,9f,7f,1f);line(12f,12f,12f,19f)}}
                "cloud" -> {path{moveTo(5f,18f);cubicTo(-1f,16f,2f,8f,7f,9f);cubicTo(6f,0f,20f,1f,20f,10f);cubicTo(27f,12f,23f,20f,17f,18f)};line(12f,22f,12f,11f);path{moveTo(8f,15f);lineTo(12f,11f);lineTo(16f,15f)}}
                "folder" -> path{moveTo(2f,5f);lineTo(9f,5f);lineTo(12f,8f);lineTo(22f,8f);lineTo(22f,21f);lineTo(2f,21f);close()}
                "warning" -> {circle(12f,12f,10f);line(12f,6f,12f,13f);circle(12f,17f,1f,true)}
                "check" -> path{moveTo(4f,12f);lineTo(9f,17f);lineTo(21f,5f)}
                "merge","reorder" -> {path{moveTo(3f,5f);lineTo(12f,5f);lineTo(20f,12f);moveTo(15f,7f);lineTo(20f,12f);lineTo(15f,17f);moveTo(3f,19f);lineTo(12f,19f);lineTo(15f,16f)}}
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
                "groups" -> {circle(8f,7f,3.5f);circle(17f,8f,3f);path{moveTo(1f,21f);cubicTo(1f,11f,15f,11f,15f,21f);close()};path{moveTo(15f,14f);cubicTo(21f,14f,23f,18f,23f,21f);lineTo(15f,21f)}}
                "contacts","contacts-filled" -> {
                    rect(5f,2f,16f,20f,2.5f,name=="contacts-filled")
                    listOf(6f,12f,18f).forEach{line(2f,it,8f,it)}
                    val fg=if(name=="contacts-filled")Color.White else color
                    drawCircle(fg,3f,androidx.compose.ui.geometry.Offset(13f,8f),style=if(name=="contacts-filled") androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
                    drawPath(Path().apply{moveTo(8f,18f);cubicTo(8f,12f,18f,12f,18f,18f);close()},fg,style=if(name=="contacts-filled") androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.6f))
                }
                "manage" -> {rect(2f,7f,20f,15f,2f);path{moveTo(8f,7f);lineTo(8f,3f);lineTo(16f,3f);lineTo(16f,7f)};path{moveTo(7f,18f);lineTo(11f,14f);cubicTo(10f,10f,15f,8f,17f,10f);lineTo(14f,13f);lineTo(17f,15f);cubicTo(16f,18f,13f,17f,12f,17f);lineTo(9f,21f)}}
                "settings" -> {circle(12f,12f,3.3f);path{ for(i in 0..31){val a=i*Math.PI/16;val r=if(i%4==0||i%4==3)10f else 8f;val x=12f+(kotlin.math.cos(a)*r).toFloat();val y=12f+(kotlin.math.sin(a)*r).toFloat();if(i==0)moveTo(x,y)else lineTo(x,y)};close()}}
            }
        }
    }
}
