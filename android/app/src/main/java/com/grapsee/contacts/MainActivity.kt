package com.grapsee.contacts

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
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
            } catch (e: Exception) {
                readable = false
            } finally {
                loading = false
            }
        }
    }

    fun commit(next: List<Contact>, done: () -> Unit) =
        commitManaged(ManagedBook(next,LocalManagement.withRemoved(rows,next,trash)),done)

    fun commitManaged(next: ManagedBook, done: () -> Unit = {}) {
        if (loading || !readable) return
        loading = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.writeState(next) }
                rows = next.rows
                trash = LocalManagement.activeTrash(next.trash)
                done()
            } catch (e: Exception) {
                notice = "Could not save. Your previous address book has not been replaced."
            } finally {
                loading = false
            }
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
            val scheme =
                if (isSystemInDarkTheme())
                    darkColorScheme(
                        primary = Color(0xff80aaff),
                        secondary = Color(0xffbcc5d5),
                        surface = Color(0xff17191d),
                        surfaceContainer = Color(0xff25282e),
                    )
                else
                    lightColorScheme(
                        primary = Color(0xff245bbb),
                        onPrimary = Color.White,
                        secondary = Color(0xff555c67),
                        surface = Color(0xfffaf9f5),
                        surfaceContainer = Color(0xfff5f2ed),
                    )
            MaterialTheme(colorScheme = scheme) {
                Surface(modifier = Modifier.fillMaxSize()) { Book(model) }
            }
        }
    }
    override fun onResume() { super.onResume(); model.device.resume() }
    override fun onPause() { model.device.pause(); super.onPause() }
}

@Composable
private fun Book(vm: BookModel) {
    var screen by rememberSaveable { mutableStateOf("list") }
    var currentId by rememberSaveable { mutableStateOf<String?>(null) }
    var currentDevice by rememberSaveable { mutableStateOf(false) }
    var detailReturn by rememberSaveable { mutableStateOf("list") }
    var editReturn by rememberSaveable { mutableStateOf("list") }
    var query by rememberSaveable { mutableStateOf("") }
    var stars by rememberSaveable { mutableStateOf(false) }
    var deletion by remember { mutableStateOf(false) }
    var homeMenu by remember { mutableStateOf<String?>(null) }
    var numberAction by remember { mutableStateOf<Pair<Entry,Boolean>?>(null) }
    val metadata=rememberPeopleMetadata()
    val p=homeColors()
    val ctx=LocalContext.current
    val device=vm.device
    val sharing=rememberContactSharing { vm.notice=it }
    val voice=rememberOnDeviceVoice({query=it}) { vm.notice=it }
    val entries=if(device.enabled)device.directory.people.map{Entry(it.contact,it)}else vm.rows.map{Entry(it,localGroups=metadata.localGroups(it.id))}
    val selected=if(currentDevice)device.directory.people.find{it.contact.id==currentId}?.let{Entry(it.contact,it)}
        else vm.rows.find{it.id==currentId}?.let{Entry(it,localGroups=metadata.localGroups(it.id))}
    val card=entries.find{it.person.id==if(device.enabled)device.deviceCard else device.localCard}
    LaunchedEffect(device.enabled) {
        metadata.clearQueries()
        if(!device.enabled)metadata.setPins(true,emptyList())
    }
    fun go(page:String) {
        if(page=="settings"){homeMenu="settings";screen="list"}
        else screen=page
        if(page!="search")query=""
        if(page=="list")stars=false
    }
    fun launch(intent:Intent) {
        try{ctx.startActivity(intent)}
        catch(_:ActivityNotFoundException){vm.notice="No app is available for this action."}
        catch(_:SecurityException){vm.notice="Your device blocked this action."}
    }
    fun open(entry:Entry){currentDevice=entry.system!=null;currentId=entry.person.id;detailReturn=screen;screen="detail"}
    fun edit(entry:Entry) {
        if(entry.system!=null)launch(Intent(Intent.ACTION_EDIT,entry.system.lookup).putExtra("finishActivityOnSaveCompleted",true))
        else{currentId=entry.person.id;currentDevice=false;editReturn=screen;if(screen!="detail"&&screen!="card")detailReturn=screen;screen="edit"}
    }
    fun add() {
        if(device.enabled)launch(Intent(Intent.ACTION_INSERT).setType(android.provider.ContactsContract.Contacts.CONTENT_TYPE))
        else{currentId=null;currentDevice=false;editReturn=screen;detailReturn=screen;screen="edit"}
    }
    fun favorite(entry:Entry,desired:Boolean) {
        if(entry.system!=null) edit(entry)
        else vm.commit(Directory.put(vm.rows,entry.person.copy(favorite=desired))) {}
    }
    fun dial(number:String,message:Boolean) {
        val value=Contact(phone=number).dialDigits()?:return
        launch(Intent(if(message)Intent.ACTION_SENDTO else Intent.ACTION_DIAL,Uri.fromParts(if(message)"smsto" else "tel",value,null)))
    }
    fun communicate(entry:Entry,message:Boolean) {
        val numbers=entry.phones.filter{Contact(phone=it).dialDigits()!=null}
        when(numbers.size){0->vm.notice="No valid phone number is saved.";1->dial(numbers[0],message);else->numberAction=entry to message}
    }
    fun detailBack(){screen=detailReturn;currentId=null;currentDevice=false}
    BackHandler(enabled=screen!="list"&&screen!="edit"&&!vm.loading){
        when(screen){"detail"->detailBack();else->go("list")}
    }
    if(!vm.readable) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
            Text("Grapsee Contacts",style=MaterialTheme.typography.headlineSmall)
            if(vm.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            else{Text("Could not open this address book. Nothing was changed.");Button(onClick=vm::reload){Text("Try again")}}
        }
    } else if(screen=="list") {
        ContactsHome(vm,query,{query=it},stars,{stars=it},
            addLocal={currentId=null;currentDevice=false;editReturn="list";detailReturn="list";screen="edit"},
            openEntry=::open,metadata=metadata,navigate=::go,requestedMenu=homeMenu,menuConsumed={homeMenu=null})
    } else if(screen=="edit") {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal=20.dp)){
            Spacer(Modifier.height(16.dp))
            Editor(selected?.person,vm.loading,{screen=editReturn}) { draft ->
                vm.commit(Directory.put(vm.rows,draft)) {
                    currentId=draft.id
                    currentDevice=false
                    screen=if(editReturn=="card")"card" else "detail"
                }
            }
        }
    } else Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().imePadding()) {
        Box(Modifier.weight(1f)) {
            when(screen) {
                "search"->PeopleSearchPage(entries,p,query,{query=it},{go("list")},::open,::communicate,voice,metadata)
                "favorites"->PeopleFavoritesPage(entries,p,device.enabled,{go("list")},::open,::communicate,::add,::favorite,metadata,card)
                "groups"->PeopleGroupsPage(entries,p,device.enabled,{go("list")},::open,::communicate,{go("favorites")},metadata)
                "duplicates","import","trash" -> ContactsManagement(vm,screen,{go("list")},::go,{ c -> edit(Entry(c,localGroups=metadata.localGroups(c.id))) },metadata)
                "detail","card" -> {
                    val current=if(screen=="card")card else selected
                    if(current!=null) {
                        ContactProfilePage(current,screen=="card",
                            back={if(screen=="card")go("list")else detailBack()},
                            edit={edit(current)},favorite={favorite(current,!current.person.favorite)},
                            onDelete={if(current.system==null){currentId=current.person.id;deletion=true}},
                            setCard={if((current.system!=null)==device.enabled){device.setCard(current.person.id);screen="card"}else vm.notice="Switch to the private address book to choose a private My Card."},
                            sharing=sharing,notice={vm.notice=it})
                    } else Column(Modifier.fillMaxSize().padding(20.dp)){
                        TextButton(onClick={go("list")}){Text("People")}
                        if(device.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                        else Text(if(screen=="card")"Choose My Card from Contacts." else "This contact is no longer available.",color=p.muted)
                    }
                }
            }
        }
        SharedContactsNav(screen,p,::go)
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
    numberAction?.let{(entry,message)->
        TactileSheet(if(message)"Choose a number to message"else"Choose a number to dial",p,{numberAction=null}){
            entry.phones.filter{Contact(phone=it).dialDigits()!=null}.forEach{number->
                SheetRow(if(message)"message"else"phone",number,"Open the system app",p){numberAction=null;dial(number,message)}
            }
        }
    }
    vm.notice?.let{message->TactileSheet("Contacts",p,{vm.notice=null}){Text(message,color=p.ink)}}
}

@Composable private fun SharedContactsNav(screen:String,p:HomeColors,go:(String)->Unit) {
    HorizontalDivider(color=p.rule)
    Row(Modifier.fillMaxWidth().background(p.canvas).padding(vertical=5.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
        listOf(Triple("Favorites","star","favorites"),Triple("Contacts","contacts","list"),Triple("Groups","groups","groups"),
            Triple("Fix & Manage","manage","duplicates"),Triple("Settings","settings","settings")).forEach{(title,icon,key)->
            val active=when(key){"list"->screen in setOf("list","search","detail","card");"duplicates"->screen in setOf("duplicates","import","trash");else->screen==key}
            Column(Modifier.weight(1f).heightIn(min=48.dp).clickable{go(key)}.padding(horizontal=2.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Glyph(if(key=="list"&&active)"contacts-filled"else if(key=="favorites"&&active)"star-fill"else icon,if(active)p.cobalt else p.muted,24)
                Spacer(Modifier.height(3.dp))
                Text(title,fontSize=10.sp,color=if(active)p.cobalt else p.muted,textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=2)
            }
        }
    }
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
private fun Editor(original: Contact?, busy: Boolean, cancel: () -> Unit, save: (Contact) -> Unit) {
    val id =
        rememberSaveable(original?.id) { original?.id ?: java.util.UUID.randomUUID().toString() }
    val baseline = original ?: Contact(id = id)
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = ::close, enabled = !busy) { Text("Cancel") }
        Spacer(Modifier.weight(1f))
        Button(onClick = { save(draft) }, enabled = draft.clean().problem() == null && !busy) {
            Text(if (busy) "Saving…" else "Save")
        }
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (original == null) "New person" else "Edit person",
            style = MaterialTheme.typography.headlineLarge,
        )
        Text("Only a name is required.", style = MaterialTheme.typography.bodyMedium)
        Field("Name", name, { name = it }, 120)
        Field("Organization", org, { org = it }, 160)
        Field("Phone", phone, { phone = it }, 80, KeyboardType.Phone)
        Field("Email", email, { email = it }, 254, KeyboardType.Email)
        Field("Additional phone",secondaryPhone,{secondaryPhone=it},80,KeyboardType.Phone)
        Field("Additional email",secondaryEmail,{secondaryEmail=it},254,KeyboardType.Email)
        Field("Job title",title,{title=it},160)
        Field("Department",department,{department=it},160)
        Field("Birthday",birthday,{birthday=it},80)
        Field("Website",website,{website=it},500,KeyboardType.Uri)
        Field("Address",address,{address=it},500,multi=true)
        Field("Notes", note, { note = it }, 2000, multi = true)
    }
    if (discard)
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("Discard changes?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        discard = false
                        cancel()
                    }
                ) {
                    Text("Discard")
                }
            },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } },
        )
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
    OutlinedTextField(
        value,
        { if (it.length <= limit) change(it) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = !multi,
        minLines = if (multi) 3 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}
