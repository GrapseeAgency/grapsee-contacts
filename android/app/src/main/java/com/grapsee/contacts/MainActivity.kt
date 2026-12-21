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
        enableEdgeToEdge()
        setContent {
            val scheme =
                if (isSystemInDarkTheme())
                    darkColorScheme(
                        primary = Color(0xff99dcc9),
                        secondary = Color(0xffdac78c),
                        surface = Color(0xff17211e),
                    )
                else
                    lightColorScheme(
                        primary = Color(0xff176452),
                        onPrimary = Color.White,
                        secondary = Color(0xff725921),
                        surface = Color(0xfffcfaf4),
                        surfaceContainer = Color(0xfff2f2e8),
                    )
            MaterialTheme(colorScheme = scheme) {
                Surface(modifier = Modifier.fillMaxSize()) { Book(model) }
            }
        }
    }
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
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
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
        } else {
            Text(
                "GRAPSEE  /  CONTACTS",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "People",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Button(
                    onClick = {
                        currentId = null
                        screen = "edit"
                    }
                ) {
                    Text("Add person")
                }
            }
            Text(
                if (vm.rows.size == 1) "1 contact on this device"
                else "${vm.rows.size} contacts on this device",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                query,
                { query = it },
                label = { Text("Search contacts") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!stars, { stars = false }, { Text("All people") })
                FilterChip(stars, { stars = true }, { Text("Favorites") })
            }
            val visible =
                remember(vm.rows, query, stars) { Directory.visible(vm.rows, query, stars) }
            if (visible.isEmpty())
                Column(
                    Modifier.padding(vertical = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        when {
                            query.isNotBlank() -> "No matches"
                            stars -> "No favorites yet"
                            else -> "Your people, together."
                        },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        when {
                            query.isNotBlank() -> "Try another name, company, phone or email."
                            stars -> "Mark a contact as a favorite from their details."
                            else -> "Add your first person. Your address book stays on this device."
                        }
                    )
                }
            else {
                val phoneSuffixes = remember(visible) { Directory.listPhoneSuffixes(visible) }
                LazyColumn {
                    items(visible, key = { it.id }) { c ->
                        val caption = Directory.listCaption(c)
                        val suffix = phoneSuffixes[c.id]
                        val rowModifier = if (suffix == null) Modifier else {
                            val spoken = suffix.toList().joinToString(" ")
                            val favorite = if (c.favorite) ", Favorite" else ""
                            Modifier.semantics {
                                contentDescription = "${c.name}, $caption, Phone ends in $spoken$favorite"
                            }
                        }
                        ListItem(
                            modifier =
                                rowModifier.clickable {
                                    currentId = c.id
                                    screen = "detail"
                                },
                            headlineContent = { Text(c.name) },
                            supportingContent = {
                                if (suffix == null) Text(caption)
                                else Column {
                                    Text(caption)
                                    Text("Phone ends in $suffix")
                                }
                            },
                            leadingContent = { Avatar(c.name) },
                            trailingContent = {
                                if (c.favorite)
                                    Text("★", color = MaterialTheme.colorScheme.secondary)
                            },
                        )
                        HorizontalDivider()
                    }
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
        AlertDialog(
            onDismissRequest = { vm.notice = null },
            title = { Text("Contacts") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { vm.notice = null }) { Text("OK") } },
        )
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
