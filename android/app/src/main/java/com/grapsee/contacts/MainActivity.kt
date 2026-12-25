package com.grapsee.contacts

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookModel(app: Application) : AndroidViewModel(app) {
    private val store = LocalBook(app)
    internal val preferences=ContactsPreferences(app)
    internal val device = DeviceContactsState(app, viewModelScope)
    var rows by mutableStateOf<List<Contact>>(emptyList())
        private set

    var trash by mutableStateOf<List<TrashedContact>>(emptyList())
        private set

    var loading by mutableStateOf(false)
        private set

    var readable by mutableStateOf(false)
        private set

    var notice by mutableStateOf<String?>(null)

    init {
        reload()
    }

    fun reload() {
        if (loading) return
        loading = true
        viewModelScope.launch {
            try {
                val state = withContext(Dispatchers.IO) { store.readState() }
                rows=state.rows
                trash=state.trash
                readable = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                readable = false
            } finally {
                loading = false
            }
        }
    }

    fun pruneExpiredTrash() {
        if(readable && !loading && LocalManagement.activeTrash(trash).size < trash.size) reload()
    }

    fun commit(next: List<Contact>, done: () -> Unit) =
        commitManaged(ManagedBook(next,LocalManagement.withRemoved(rows,next,trash)),done)

    fun commitManaged(next: ManagedBook, done: () -> Unit = {}) {
        if (loading || !readable) { notice="The private address book is not ready to save. Try again.";return }
        loading = true
        viewModelScope.launch {
            var saved=false
            try {
                withContext(Dispatchers.IO) { store.writeState(next) }
                rows = next.rows
                trash = LocalManagement.activeTrash(next.trash)
                saved=true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "Could not save. Your previous address book has not been replaced."
            } finally {
                loading = false
            }
            if(saved) done()
        }
    }
}

class MainActivity : ComponentActivity() {
    private val model: BookModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val dark=model.preferences.theme.dark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val style=if(dark)SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle=style,navigationBarStyle=style)
            }
            val scheme =
                if (dark)
                    darkColorScheme(
                        primary = Color(0xff80aaff),
                        secondary = Color(0xffbcc5d5),
                        surface = Color(0xff17191d),
                        surfaceContainer = Color(0xff25282e),
                    )
                else
                    lightColorScheme(
                        primary = Color(0xff215dd5),
                        onPrimary = Color.White,
                        secondary = Color(0xff555c67),
                        surface = Color(0xfff9f8f4),
                        surfaceContainer = Color(0xfff5f2ed),
                    )
            CompositionLocalProvider(LocalContactsDark provides dark) {
                MaterialTheme(colorScheme=scheme) {
                    Surface(modifier=Modifier.fillMaxSize()){Book(model)}
                }
            }
        }
    }
    override fun onResume() { super.onResume(); model.device.resume();model.pruneExpiredTrash() }
    override fun onPause() { model.device.pause(); super.onPause() }
}

@Composable
private fun Book(vm: BookModel) {
    var screen by rememberSaveable { mutableStateOf("list") }
    var localId by rememberSaveable { mutableStateOf<String?>(null) }
    // Provider identifiers, search terms and chooser state are never written to saved instance state.
    var deviceId by remember { mutableStateOf<String?>(null) }
    var currentDevice by remember { mutableStateOf(false) }
    val currentId=if(currentDevice)deviceId else localId
    var detailReturn by rememberSaveable { mutableStateOf("list") }
    var editReturn by rememberSaveable { mutableStateOf("list") }
    val device=vm.device
    // These are in-memory navigation viewports, not Bundle-persisted contact data.
    // An authorized device session change drops its scroll/filter/search context immediately.
    val viewportSession=if(device.enabled)device.sessionGeneration else 0
    var homeViewport by remember(device.enabled,viewportSession){mutableStateOf(HomeViewportState())}
    var searchViewport by remember(device.enabled,viewportSession){mutableStateOf(SearchViewportState())}
    var favoritesViewport by remember(device.enabled,viewportSession){mutableStateOf(FavoritesViewportState())}
    var groupsViewport by remember(device.enabled,viewportSession){mutableStateOf(GroupsViewportState())}
    var deletion by remember { mutableStateOf(false) }
    var pageTrail by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var toolSubpage by remember(screen){mutableStateOf(false)}
    val managementPageStates=remember{mapOf("duplicates" to ManagementPageState(),"import" to ManagementPageState(),"trash" to ManagementPageState())}
    var numberAction by remember { mutableStateOf<PendingContactNumber?>(null) }
    val metadata=rememberPeopleMetadata()
    val p=homeColors()
    val ctx=LocalContext.current
    val sharing=rememberContactSharing({device.enabled&&device.hasPermission()},{device.foreground}) { vm.notice=it }
    val voice=rememberOnDeviceVoice({searchViewport.query=it},active=screen=="search") { vm.notice=it }
    val recoveryGrant=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted){device.connect();screen="list"} else vm.notice="Device contacts permission is off. No private records were changed."
    }
    val entries=remember(device.enabled,device.directory.people,vm.readable,vm.rows,metadata.labels){
        if(device.enabled)device.directory.people.map{Entry(it.contact,it)}
        else if(vm.readable)vm.rows.map{Entry(it,localGroups=metadata.localGroups(it.id))}
        else emptyList()
    }
    val sourceGrant=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted && screen=="sources")device.connect()
        else if(!granted)vm.notice="Device contact access was not granted. Your private contacts are unchanged."
    }
    val selected=if(currentDevice)device.directory.people.find{it.contact.id==currentId}?.let{Entry(it.contact,it)}
        else vm.rows.find{it.id==currentId}?.let{Entry(it,localGroups=metadata.localGroups(it.id))}
    val card=entries.find{it.person.id==if(device.enabled)device.deviceCard else device.localCard}
    var previouslyDevice by remember { mutableStateOf(device.enabled) }
    LaunchedEffect(device.sessionGeneration,device.enabled) {
        if(device.enabled||previouslyDevice){
            numberAction=null
            metadata.clearDeviceSession()
            managementPageStates.values.forEach{it.clearReview()}
        }
        previouslyDevice=device.enabled
        if(!device.enabled && currentDevice){
            currentDevice=false;deviceId=null;screen="list"
        }
    }
    LaunchedEffect(device.error,device.enabled) { if(!device.enabled)device.error?.let{vm.notice=it} }
    LaunchedEffect(vm.rows,vm.trash,vm.readable,vm.loading) {
        if(!vm.readable)managementPageStates.values.forEach{it.clearReview()}
        if(vm.readable&&!vm.loading) {
            metadata.reconcilePrivate(vm.rows,vm.trash)
            device.reconcileLocalCard((vm.rows.map{it.id}+LocalManagement.activeTrash(vm.trash).map{it.contact.id}).toSet())
        }
    }
    fun setSelection(entry:Entry?) {
        currentDevice=entry?.system!=null
        if(currentDevice){deviceId=entry?.person?.id;localId=null}
        else{localId=entry?.person?.id;deviceId=null}
    }
    fun resolve(entry:Entry):Entry? {
        if(entry.system!=null) {
            if(!device.canUseDevice()) return null
            return device.directory.people.find{it.contact.id==entry.person.id}?.let{Entry(it.contact,it)}
        }
        if(!vm.readable)return null
        return vm.rows.find{it.id==entry.person.id}?.let{Entry(it,localGroups=metadata.localGroups(it.id))}
    }
    fun switchPage(page:String) {
        screen=page
        if(page!="detail"&&page!="edit")setSelection(null)
        numberAction=null
    }
    fun go(page:String) {
        val target=if(page=="settings")"account"else page
        if(target==screen)return
        when(target){
            "search"->searchViewport=SearchViewportState(homeViewport.query,initialAutofocus=true)
            "favorites"->favoritesViewport=FavoritesViewportState()
            "groups"->groupsViewport=GroupsViewportState()
        }
        // A detail selection is not retained in a settings navigation trail.
        pageTrail=ArrayList((pageTrail+if(screen=="detail")detailReturn else screen).takeLast(12))
        switchPage(target)
    }
    fun topLevel(page:String){
        if(page=="settings"||page=="account"||page=="manage")go(page)
        else{
            pageTrail=arrayListOf()
            when(page){
                "list"->homeViewport=HomeViewportState()
                "favorites"->favoritesViewport=FavoritesViewportState()
                "groups"->groupsViewport=GroupsViewportState()
            }
            switchPage(page)
        }
    }
    fun backPage(){
        val previous=pageTrail.lastOrNull()?:"list"
        pageTrail=ArrayList(pageTrail.dropLast(1))
        switchPage(previous)
    }
    fun launch(intent:Intent) {
        try{ctx.startActivity(intent)}
        catch(_:ActivityNotFoundException){vm.notice="No app is available for this action."}
        catch(_:SecurityException){vm.notice="Your device blocked this action."}
    }
    fun open(entry:Entry){val current=resolve(entry);if(current==null){vm.notice="This contact is not available.";return};setSelection(current);detailReturn=screen;screen="detail"}
    fun edit(entry:Entry) {
        val current=resolve(entry)
        if(current==null){vm.notice="This contact is no longer available.";return}
        if(current.system!=null)launch(Intent(Intent.ACTION_EDIT,current.system.lookup).putExtra("finishActivityOnSaveCompleted",true))
        else{setSelection(current);editReturn=screen;if(screen!="detail"&&screen!="card")detailReturn=screen;screen="edit"}
    }
    fun add() {
        if(device.enabled){if(device.canUseDevice())launch(Intent(Intent.ACTION_INSERT).setType(android.provider.ContactsContract.Contacts.CONTENT_TYPE))}
        else if(vm.readable){setSelection(null);editReturn=screen;detailReturn=screen;screen="edit"}
        else vm.notice="The private address book could not be opened."
    }
    fun favorite(entry:Entry,desired:Boolean) {
        val current=resolve(entry)
        if(current==null){vm.notice="This contact is no longer available.";return}
        if(current.system!=null) edit(current)
        else vm.commit(Directory.put(vm.rows,current.person.copy(favorite=desired))) {}
    }
    fun dial(number:String,message:Boolean) {
        val value=Contact(phone=number).dialDigits()?:return
        launch(Intent(if(message)Intent.ACTION_SENDTO else Intent.ACTION_DIAL,Uri.fromParts(if(message)"smsto" else "tel",value,null)))
    }
    fun communicate(entry:Entry,message:Boolean) {
        val current=resolve(entry)
        if(current==null){vm.notice="This contact is no longer available.";return}
        val numbers=current.phones.filter{Contact(phone=it).dialDigits()!=null}.distinctBy{Contact(phone=it).dialDigits()}
        when(numbers.size){0->vm.notice="No valid phone number is saved.";1->dial(numbers[0],message);else->numberAction=PendingContactNumber(current.person.id,current.system!=null,message)}
    }
    fun detailBack(){screen=detailReturn;setSelection(null)}
    BackHandler(enabled=screen!="list"&&screen!="edit"&&!vm.loading){
        when(screen){"detail"->detailBack();else->backPage()}
    }
    val needsPrivate=screen=="edit"||screen in setOf("duplicates","import","trash")||(screen=="detail"&&!currentDevice)
    val independentPage=screen in accountRoutes
    // Only the newly mounted route settles in. The outgoing route (including any
    // provider record) is removed immediately, never retained by a crossfade.
    // Native animator settings and touch-exploration accessibility govern movement.
    var hasPresented by remember{mutableStateOf(false)}
    val arrival=remember(screen){
        val permitted=android.animation.ValueAnimator.areAnimatorsEnabled() &&
            ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled!=true
        Animatable(if(hasPresented&&permitted).90f else 1f)
    }
    SideEffect{hasPresented=true}
    LaunchedEffect(arrival){if(arrival.value<1f)arrival.animateTo(1f,tween(150))}
    Box(Modifier.fillMaxSize().background(p.canvas)){
      Box(Modifier.fillMaxSize().graphicsLayer{alpha=arrival.value}){
    if(!vm.readable && (!device.enabled||needsPrivate) && !independentPage) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
            Text("Grapsee Contacts",style=MaterialTheme.typography.headlineSmall)
            if(vm.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            else{
                Text("Could not open the private address book. Nothing was changed.")
                Button(onClick=vm::reload){Text("Try again")}
                TextButton(onClick={go("account")}){Text("Account & Settings")}
                TextButton(onClick={
                    if(device.enabled){go("list")}
                    else if(device.hasPermission()){device.connect();go("list")}
                    else recoveryGrant.launch(android.Manifest.permission.READ_CONTACTS)
                }){Text(if(device.enabled)"Return to device contacts" else "Connect device contacts")}
            }
        }
    } else if(screen=="list") {
        ContactsHome(vm,entries,homeViewport,
            addLocal={if(vm.readable){setSelection(null);editReturn="list";detailReturn="list";screen="edit"}else vm.notice="The private address book could not be opened."},
            openEntry=::open,metadata=metadata,navigate=::go)
    } else if(screen=="edit") {
        Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().imePadding()){
            if(currentId!=null&&selected==null){
                Text("This contact is no longer available.")
                TextButton(onClick={screen=editReturn;setSelection(null)}){Text("Back")}
            } else Editor(selected?.person,vm.loading,{screen=editReturn}) { baseline,draft ->
                val latest=vm.rows.find{it.id==draft.id}
                if(latest!=baseline)vm.notice="The contact changed while you were editing. Reopen it before saving."
                else vm.commit(Directory.put(vm.rows,draft)) {
                    setSelection(Entry(draft))
                    screen=when(editReturn){"card"->"card";"card-picker"->{setSelection(null);"card-picker"};else->"detail"}
                }
            }
        }
    } else Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().imePadding()) {
        Box(Modifier.weight(1f)) {
            when(screen) {
                "search"->PeopleSearchPage(entries,p,searchViewport,::backPage,::open,::communicate,voice,metadata,isDevice=device.enabled,onSubpageChanged={toolSubpage=it})
                "favorites"->PeopleFavoritesPage(entries,p,device.enabled,favoritesViewport,::backPage,::open,::communicate,::add,::favorite,metadata,card,onSubpageChanged={toolSubpage=it})
                "groups"->PeopleGroupsPage(entries,p,device.enabled,groupsViewport,::backPage,::open,::communicate,{go("favorites")},metadata,onSubpageChanged={toolSubpage=it})
                "duplicates","import","trash" -> ContactsManagement(vm,screen,::backPage,::go,{ c -> edit(Entry(c,localGroups=metadata.localGroups(c.id))) },metadata,onSubpageChanged={toolSubpage=it},pageState=managementPageStates[screen])
                in accountRoutes -> ContactsAccountPage(screen,vm,entries,card,metadata,::go,::backPage,
                    connectDevice={if(device.hasPermission())device.connect()else sourceGrant.launch(android.Manifest.permission.READ_CONTACTS)},
                    disconnectDevice={metadata.clearDeviceSession();device.disconnect()},
                    permissionSettings={launch(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",ctx.packageName,null)))},
                    displaySettings={launch(Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS))},
                    openDeviceContacts={if(device.canUseDevice())launch(Intent(Intent.ACTION_VIEW,android.provider.ContactsContract.Contacts.CONTENT_URI))else vm.notice="Device contacts are not available."},
                    selectCard={entry->
                        val current=resolve(entry)
                        if(current!=null&&(current.system!=null)==device.enabled){
                            device.setCard(current.person.id)
                            screen="card"
                        }else vm.notice="This contact is no longer available."
                    },
                    clearCard={device.setCard(null)},
                    createPerson=::add)
                "detail","card" -> {
                    val current=if(screen=="card")card else selected
                    if(current!=null) {
                        ContactProfilePage(current,screen=="card",
                            back={if(screen=="card")backPage()else detailBack()},
                            edit={edit(current)},favorite={favorite(current,!current.person.favorite)},
                            onDelete={if(current.system==null){setSelection(current);deletion=true}},
                            setCard={
                                if((current.system!=null)==device.enabled&&resolve(current)!=null){
                                    device.setCard(current.person.id)
                                    pageTrail=ArrayList((pageTrail+detailReturn).takeLast(12))
                                    switchPage("card")
                                }else vm.notice="Switch to the private address book to choose a private My Card."
                            },
                            sharing=sharing,notice={vm.notice=it},
                            clearCard={device.setCard(null);switchPage("card-picker")},
                            sourceAvailable={if(current.system==null)vm.readable&&vm.rows.any{it==current.person}
                                else device.canUseDevice()&&device.directory.people.any{it==current.system}},
                            onSubpageChanged={toolSubpage=it})
                    } else Column(Modifier.fillMaxSize().padding(20.dp)){
                        TextButton(onClick=::backPage){Text("Back")}
                        if(device.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if(screen=="card"){
                            Text("Choose your own contact as My Card.",color=p.muted)
                            Button(onClick={switchPage("card-picker")}){Text("Choose My Card")}
                        }else Text("This contact is no longer available.",color=p.muted)
                    }
                }
            }
        }
        if(screen !in accountRoutes&&!toolSubpage)SharedContactsNav(screen,p,::topLevel)
    }
      }
    }
    if(deletion&&selected!=null&&selected.system==null) {
        TactileSheet("Delete ${selected.person.name}?",p,{deletion=false}){
            Text("Move this person to Recently Deleted for 30 days. Your device contacts are not changed.",color=p.muted)
            Button(onClick={
                deletion=false
                vm.commit(Directory.remove(vm.rows,selected.person.id)){detailBack()}
            },modifier=Modifier.fillMaxWidth()){Text("Delete")}
            TextButton(onClick={deletion=false}){Text("Keep contact")}
        }
    }
    numberAction?.let{pending->
        val current=if(pending.device)device.directory.people.find{it.contact.id==pending.id}?.let{Entry(it.contact,it)}
            else vm.rows.find{it.id==pending.id}?.let{Entry(it)}
        if(current==null)LaunchedEffect(pending){numberAction=null}
        else TactileSheet(if(pending.message)"Choose a number to message"else"Choose a number to dial",p,{numberAction=null}){
            current.phones.filter{Contact(phone=it).dialDigits()!=null}.distinctBy{Contact(phone=it).dialDigits()}.forEach{number->
                SheetRow(if(pending.message)"message"else"phone",number,"Open the system app",p){
                    numberAction=null
                    val latest=resolve(current)
                    if(latest!=null&&number in latest.phones)dial(number,pending.message)
                    else vm.notice="This number is no longer available."
                }
            }
        }
    }
    vm.notice?.let{message->TactileSheet("Contacts",p,{vm.notice=null}){Text(message,color=p.ink)}}
}

private data class PendingContactNumber(val id:String,val device:Boolean,val message:Boolean)

@Composable private fun SharedContactsNav(screen:String,p:HomeColors,go:(String)->Unit) {
    val active=when(screen){"list","search","detail","card"->"list";"manage","duplicates","import","trash"->"manage";else->screen}
    ContactsNavigation(p,active,go)
}

@Composable
private fun Avatar(name: String) {
    Box(
        Modifier.size(46.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name
                .trim()
                .split(Regex("\\s+"))
                .take(2)
                .mapNotNull { w ->
                    if (w.isEmpty()) null else String(Character.toChars(w.codePointAt(0)))
                }
                .joinToString("")
                .uppercase(),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun Label(title: String, value: String) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Editor(original: Contact?, busy: Boolean, cancel: () -> Unit, save: (Contact?,Contact) -> Unit) {
    val id =
        rememberSaveable(original?.id) { original?.id ?: java.util.UUID.randomUUID().toString() }
    val originalAtOpen=remember(id){original}
    val baseline = originalAtOpen ?: Contact(id = id)
    var name by rememberSaveable(id) { mutableStateOf(baseline.name) }
    var org by rememberSaveable(id) { mutableStateOf(baseline.organization) }
    var phone by rememberSaveable(id) { mutableStateOf(baseline.phone) }
    var email by rememberSaveable(id) { mutableStateOf(baseline.email) }
    var note by rememberSaveable(id) { mutableStateOf(baseline.note) }
    var title by rememberSaveable(id){mutableStateOf(baseline.title)}
    var department by rememberSaveable(id){mutableStateOf(baseline.department)}
    var birthday by rememberSaveable(id){mutableStateOf(baseline.birthday)}
    var website by rememberSaveable(id){mutableStateOf(baseline.website)}
    var address by rememberSaveable(id){mutableStateOf(baseline.address)}
    var secondaryPhone by rememberSaveable(id){mutableStateOf(baseline.secondaryPhone)}
    var secondaryEmail by rememberSaveable(id){mutableStateOf(baseline.secondaryEmail)}
    var discard by rememberSaveable(id) { mutableStateOf(false) }
    val draft =
        baseline.copy(name = name, organization = org, phone = phone, email = email, note = note,title=title,department=department,
            birthday=birthday,website=website,address=address,secondaryPhone=secondaryPhone,secondaryEmail=secondaryEmail)
    fun close() {
        if (draft != baseline) discard = true else cancel()
    }
    BackHandler { if (!busy) close() }
    val p=homeColors()
    Column(Modifier.fillMaxSize().background(p.canvas)){
      Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
        IconTap("back","Cancel",p.muted,enabled=!busy,glyphSize=19,action=::close)
        Text(if(original==null)"New person"else"Edit person",Modifier.weight(1f).semantics{heading()},fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
        Button(onClick={save(originalAtOpen,draft)},enabled=draft.clean().problem()==null&&!busy,shape=RoundedCornerShape(9.dp),
            modifier=Modifier.heightIn(min=48.dp).padding(end=5.dp,top=4.dp,bottom=4.dp),
            colors=ButtonDefaults.buttonColors(containerColor=Color(0xff215dd5),contentColor=Color.White)){
            Text(if(busy)"Saving…"else"Save",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
        }
      }
      HorizontalDivider(thickness=.65.dp,color=p.rule)
      Box(Modifier.weight(1f).fillMaxWidth().background(if(contactsDarkTheme())p.row else p.canvas),contentAlignment=Alignment.TopCenter){
        Column(Modifier.widthIn(max=560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=15.dp,vertical=13.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.size(48.dp).clip(CircleShape).background(p.pill),contentAlignment=Alignment.Center){Glyph("person",p.cobalt,25)}
                Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){
                    Text(if(original==null)"Private address book"else"Private contact",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                    Text("Only a name is required. Edits remain on this device.",fontSize=12.sp,lineHeight=16.sp,color=p.muted)
                }
            }
            EditorGroup("IDENTITY",p){Field("Name",name,{name=it},120)}
            EditorGroup("PHONE NUMBERS",p){
                Field("Phone",phone,{phone=it},80,KeyboardType.Phone)
                Field("Additional phone",secondaryPhone,{secondaryPhone=it},80,KeyboardType.Phone)
            }
            EditorGroup("EMAIL ADDRESSES",p){
                Field("Email",email,{email=it},254,KeyboardType.Email)
                Field("Additional email",secondaryEmail,{secondaryEmail=it},254,KeyboardType.Email)
            }
            EditorGroup("ORGANIZATION & WORK",p){
                Field("Organization",org,{org=it},160)
                Field("Job title",title,{title=it},160)
                Field("Department",department,{department=it},160)
            }
            EditorGroup("PERSONAL DETAILS",p){
                Field("Birthday",birthday,{birthday=it},80)
                Field("Website",website,{website=it},500,KeyboardType.Uri)
                Field("Address",address,{address=it},500,multi=true)
            }
            EditorGroup("NOTES",p){Field("Notes",note,{note=it},2000,multi=true)}
            TextButton(onClick=::close,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Cancel",color=p.cobalt)}
        }
      }
    }
    if(discard){
        val palette=homeColors()
        TactileSheet("Discard changes?",palette,{discard=false}){
            Text("Your unsaved edits will be lost. The saved contact is unchanged.",color=palette.muted)
            Button(onClick={discard=false;cancel()},modifier=Modifier.fillMaxWidth()){Text("Discard")}
            TextButton(onClick={discard=false}){Text("Keep editing")}
        }
    }
}

@Composable private fun EditorGroup(title:String,p:HomeColors,content:@Composable ColumnScope.()->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text(title,Modifier.semantics{heading()},fontSize=11.sp,lineHeight=15.sp,color=p.muted)
        Column(Modifier.fillMaxWidth().shadow(1.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp))
            .background(if(contactsDarkTheme())p.card else p.row).border(.7.dp,p.rule,RoundedCornerShape(11.dp)),content=content)
    }
}
@Composable
private fun Field(
    label: String,
    value: String,
    change: (String) -> Unit,
    limit: Int,
    keyboard: KeyboardType = KeyboardType.Text,
    multi: Boolean = false,
) {
    val p=homeColors()
    TextField(value=value,onValueChange={if(it.length<=limit)change(it)},modifier=Modifier.fillMaxWidth(),
        textStyle=androidx.compose.ui.text.TextStyle(fontSize=14.sp,lineHeight=19.sp,color=p.ink),
        label={Text(label,fontSize=12.sp)},singleLine=!multi,minLines=if(multi)3 else 1,
        keyboardOptions=KeyboardOptions(keyboardType=keyboard),
        colors=TextFieldDefaults.colors(focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,
            focusedTextColor=p.ink,unfocusedTextColor=p.ink,focusedLabelColor=p.cobalt,unfocusedLabelColor=p.muted,
            focusedIndicatorColor=p.cobalt,unfocusedIndicatorColor=p.rule,cursorColor=p.cobalt))
}
