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
                rows = withContext(Dispatchers.IO) { store.read() }
                readable = true
            } catch (e: Exception) {
                readable = false
            } finally {
                loading = false
            }
        }
    }

    fun commit(next: List<Contact>, done: () -> Unit) {
        if (loading || !readable) return
        loading = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.write(next) }
                rows = next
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
    var query by rememberSaveable { mutableStateOf("") }
    var stars by rememberSaveable { mutableStateOf(false) }
    var deletion by remember { mutableStateOf(false) }
    val selected = vm.rows.find { it.id == currentId }
    val ctx = LocalContext.current
    fun handoff(action: String, scheme: String, value: String) {
        try {
            ctx.startActivity(Intent(action, Uri.fromParts(scheme, value, null)))
        } catch (e: ActivityNotFoundException) {
            vm.notice = "No app is available for this action."
        } catch (e: SecurityException) {
            vm.notice = "Your device blocked this action."
        }
    }
    BackHandler(enabled = screen == "detail" && !vm.loading) { screen = "list" }
    if ((screen == "list" || (screen == "detail" && selected == null)) && vm.readable) {
        ContactsHome(vm, query, { query = it }, stars, { stars = it },
            addLocal = { currentId = null; screen = "edit" },
            openLocal = { currentId = it.id; screen = "detail" })
    } else Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(16.dp))
        if (!vm.readable) {
            Text("Grapsee Contacts", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(18.dp))
            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                Text("Could not open this address book. Nothing was changed.")
                Button(onClick = vm::reload) { Text("Try again") }
            }
        } else if (screen == "edit") {
            Editor(selected, vm.loading, { screen = if (selected == null) "list" else "detail" }) {
                draft ->
                vm.commit(Directory.put(vm.rows, draft)) {
                    currentId = draft.id
                    screen = "detail"
                }
            }
        } else if (screen == "detail" && selected != null) {
            val c = selected
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { screen = "list" }) { Text("People") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { screen = "edit" }, enabled = !vm.loading) { Text("Edit") }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(c.name)
                Text(c.name, style = MaterialTheme.typography.headlineLarge)
                if (c.organization.isNotBlank()) Text(c.organization)
                FilterChip(
                    selected = c.favorite,
                    onClick = {
                        vm.commit(Directory.put(vm.rows, c.copy(favorite = !c.favorite))) {}
                    },
                    enabled = !vm.loading,
                    label = { Text(if (c.favorite) "Favorited" else "Add to favorites") },
                )
                HorizontalDivider()
                if (c.phone.isNotEmpty()) {
                    Label("Phone", c.phone)
                    c.dialDigits()?.let { value ->
                        OutlinedButton(onClick = { handoff(Intent.ACTION_DIAL, "tel", value) }) {
                            Text("Open dialer")
                        }
                    }
                }
                if (c.email.isNotEmpty()) {
                    Label("Email", c.email)
                    c.mailAddress()?.let { value ->
                        OutlinedButton(
                            onClick = { handoff(Intent.ACTION_SENDTO, "mailto", value) }
                        ) {
                            Text("Draft email")
                        }
                    }
                }
                if (c.note.isNotEmpty()) Label("Notes", c.note)
                TextButton(onClick = { deletion = true }, enabled = !vm.loading) {
                    Text("Delete contact", color = MaterialTheme.colorScheme.error)
                }
            }

        }
    }
    if (deletion && selected != null)
        AlertDialog(
            onDismissRequest = { deletion = false },
            title = { Text("Delete ${selected.name}?") },
            text = { Text("This removes this person from Grapsee Contacts on this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletion = false
                        vm.commit(Directory.remove(vm.rows, selected.id)) {
                            screen = "list"
                            currentId = null
                        }
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = { TextButton(onClick = { deletion = false }) { Text("Keep contact") } },
        )
    vm.notice?.let {
        val palette = homeColors()
        TactileSheet("Contacts",palette,{ vm.notice = null }) { Text(it,color=palette.ink) }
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
    var discard by rememberSaveable(id) { mutableStateOf(false) }
    val draft =
        baseline.copy(name = name, organization = org, phone = phone, email = email, note = note)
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
