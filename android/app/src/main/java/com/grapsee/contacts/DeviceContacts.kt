package com.grapsee.contacts

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class DevicePerson(
    val contact: Contact,
    val lookup: Uri,
    val photo: Uri?,
    val phones: List<String>,
    val groups: Set<String>,
)
internal data class DeviceDirectory(val people: List<DevicePerson> = emptyList())

/** Read only system provider adapter. Device rows are never inserted into LocalBook. */
internal object AndroidContacts {
    private val C = ContactsContract.Contacts.CONTENT_URI
    private val D = ContactsContract.Data.CONTENT_URI
    private val G = ContactsContract.Groups.CONTENT_URI

    fun read(resolver: ContentResolver): DeviceDirectory {
        data class Row(
            val contact: Contact,
            val lookup: Uri,
            val photo: Uri?,
            val phones: MutableList<String> = mutableListOf(),
            val labels: MutableSet<String> = mutableSetOf(),
            var organization: String = "",
            var email: String = "",
        )
        val rows = linkedMapOf<Long, Row>()
        val names = arrayOf("_id", "lookup", "display_name", "starred", "photo_thumb_uri")
        resolver.query(C, names, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val lookupKey = cursor.getString(1) ?: continue
                val uri = ContactsContract.Contacts.getLookupUri(id, lookupKey) ?: continue
                val display = cursor.getString(2).orEmpty().ifBlank { "Unnamed contact" }
                val photo = cursor.getString(4)?.let(Uri::parse)
                    ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority == ContactsContract.AUTHORITY }
                rows[id] = Row(Contact(id = lookupKey, name = display, favorite = cursor.getInt(3) != 0), uri, photo)
            }
        } ?: error("Contacts unavailable")
        val groupNames = mutableMapOf<Long, String>()
        resolver.query(G, arrayOf("_id","title","deleted","auto_add","favorites"), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getInt(2)==0 && cursor.getInt(3)==0 && cursor.getInt(4)==0) cursor.getString(1)?.takeIf { it.isNotBlank() }?.let { groupNames[cursor.getLong(0)] = it }
            }
        } ?: error("Groups unavailable")
        val types = arrayOf(
            CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
            CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
            CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
        )
        resolver.query(D, arrayOf("contact_id", "mimetype", "data1", "is_super_primary", "is_primary"),
            "mimetype IN (?,?,?,?)", types, "is_super_primary DESC,is_primary DESC,_id ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val row = rows[cursor.getLong(0)] ?: continue
                val value = cursor.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                when (cursor.getString(1)) {
                    types[0] -> if (value !in row.phones) row.phones.add(value)
                    types[1] -> if (row.email.isEmpty()) row.email = value
                    types[2] -> if (row.organization.isEmpty()) row.organization = value
                    types[3] -> value.toLongOrNull()?.let(groupNames::get)?.let(row.labels::add)
                }
            }
        } ?: error("Contact details unavailable")
        return DeviceDirectory(rows.values.map { row ->
            DevicePerson(row.contact.copy(phone = row.phones.firstOrNull().orEmpty(), organization = row.organization,
                email = row.email), row.lookup, row.photo, row.phones.toList(), row.labels.toSet())
        })
    }

    fun observe(resolver: ContentResolver, observer: ContentObserver) {
        listOf(C, D, G).forEach { resolver.registerContentObserver(it, true, observer) }
    }
}

internal class DeviceContactsState(private val app: Application, private val scope: CoroutineScope) {
    private val prefs = app.getSharedPreferences("contacts-source-v1", 0)
    var enabled by mutableStateOf(prefs.getBoolean("device", false))
        private set
    var directory by mutableStateOf(DeviceDirectory())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var localCard by mutableStateOf(prefs.getString("local-card", null))
        private set
    var deviceCard by mutableStateOf(prefs.getString("device-card", null))
        private set
    private var foreground = false
    private var registered = false
    private var job: Job? = null
    private var generation = 0
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { reload() }
    }
    fun hasPermission() = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    fun connect() {
        if (!hasPermission()) return
        enabled = true
        prefs.edit().putBoolean("device", true).apply()
        if (foreground) resume()
    }
    fun disconnect() {
        enabled = false
        deviceCard = null
        error = null
        prefs.edit().putBoolean("device", false).remove("device-card").apply()
        clear()
    }
    fun setCard(id: String?) {
        // Persist a user-chosen identifier only, never a copy of provider contact data.
        if (enabled) {
            deviceCard = id
            prefs.edit().putString("device-card", id).apply()
        } else {
            localCard = id
            prefs.edit().putString("local-card", id).apply()
        }
    }
    fun resume() {
        foreground = true
        if (!enabled) return
        if (!hasPermission()) {
            disconnect()
            error = "Device access is off. Your private Grapsee address book is unchanged."
            return
        }
        if (!registered) {
            try {
                AndroidContacts.observe(app.contentResolver, observer)
                registered = true
            } catch (_: Exception) {
                app.contentResolver.unregisterContentObserver(observer)
            }
        }
        reload()
    }
    fun pause() {
        foreground = false
        clear()
    }
    private fun clear() {
        generation++
        job?.cancel()
        directory = DeviceDirectory()
        busy = false
        if (registered) app.contentResolver.unregisterContentObserver(observer)
        registered = false
    }
    fun reload() {
        if (!foreground || !enabled || !hasPermission()) {
            if (enabled && !hasPermission()) disconnect()
            return
        }
        val current = ++generation
        job?.cancel()
        busy = true
        error = null
        job = scope.launch {
            try {
                delay(120) // Coalesce bursts of provider invalidations.
                val result = withContext(Dispatchers.IO) { AndroidContacts.read(app.contentResolver) }
                if (current == generation && foreground && enabled && hasPermission()) directory = result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current != generation) return@launch
                directory = DeviceDirectory()
                error = "Device contacts are unavailable. Try again, or use your private address book."
            } finally {
                if (current == generation) busy = false
            }
        }
    }
}
