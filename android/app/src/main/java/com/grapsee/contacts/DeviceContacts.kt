package com.grapsee.contacts

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.content.res.Resources
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.CancellationSignal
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
    val emails: List<String> = emptyList(),
    val phoneLabels: Map<String,String> = emptyMap(),
    val emailLabels: Map<String,String> = emptyMap(),
    val groupsKnown:Boolean = true,
)
internal data class DeviceDirectory(val people: List<DevicePerson> = emptyList())

/** Preserve ordinary opaque lookup keys and disambiguate any duplicate provider keys without collisions. */
internal fun distinctProviderIdentities(keys:Map<Long,String>):Map<Long,String>{
    val counts=keys.values.groupingBy{it}.eachCount()
    val reserved=keys.values.toMutableSet()
    return keys.toSortedMap().mapValues{(row,key)->
        if(counts.getValue(key)==1)key else {
            var candidate="$key#provider:$row"
            while(!reserved.add(candidate))candidate+="#"
            candidate
        }
    }
}

/** Read only system provider adapter. Device rows are never inserted into LocalBook. */
internal object AndroidContacts {
    private val C = ContactsContract.Contacts.CONTENT_URI
    private val D = ContactsContract.Data.CONTENT_URI
    private val G = ContactsContract.Groups.CONTENT_URI

    fun read(resolver: ContentResolver, resources: Resources, signal: CancellationSignal): DeviceDirectory {
        data class Row(
            val contact: Contact,
            val lookup: Uri,
            val photo: Uri?,
            val phones: MutableList<String> = mutableListOf(),
            val labels: MutableSet<String> = mutableSetOf(),
            var organization: String = "",
            val emails: MutableList<String> = mutableListOf(),
            val phoneLabels: MutableMap<String,String> = linkedMapOf(),
            val emailLabels: MutableMap<String,String> = linkedMapOf(),
            var title: String = "",
            var department: String = "",
            var birthday: String = "",
            var website: String = "",
            var address: String = "",
            var note: String = "",
        )
        val rows = linkedMapOf<Long, Row>()
        val names = arrayOf("_id", "lookup", "display_name", "starred", "photo_thumb_uri")
        resolver.query(C, names, null, null, null,signal)?.use { cursor ->
            while (cursor.moveToNext()) {
                signal.throwIfCanceled()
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
        val groupsKnown=try { resolver.query(G, arrayOf("_id","title","deleted","auto_add","favorites"), null, null, null,signal)?.use { cursor ->
            while (cursor.moveToNext()) {
                signal.throwIfCanceled()
                if (cursor.getInt(2)==0 && cursor.getInt(3)==0 && cursor.getInt(4)==0) cursor.getString(1)?.takeIf { it.isNotBlank() }?.let { groupNames[cursor.getLong(0)] = it }
            }
            true
        } ?: false } catch (_:IllegalArgumentException) { false } catch (_:UnsupportedOperationException) { false } catch (_:SecurityException) { false }
        val types = arrayOf(
            CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
            CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
            CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
            CommonDataKinds.Note.CONTENT_ITEM_TYPE,
            CommonDataKinds.Event.CONTENT_ITEM_TYPE,
            CommonDataKinds.Website.CONTENT_ITEM_TYPE,
            CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE,
        )
        resolver.query(D, arrayOf("contact_id", "mimetype", "data1", "data2", "data3", "data4", "data5"),
            "mimetype IN (" + types.joinToString(",") { "?" } + ")", types, "is_super_primary DESC,is_primary DESC,_id ASC",signal)?.use { cursor ->
            while (cursor.moveToNext()) {
                signal.throwIfCanceled()
                val row = rows[cursor.getLong(0)] ?: continue
                val value = cursor.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                when (cursor.getString(1)) {
                    types[0] -> if (value !in row.phones) {
                        row.phones.add(value)
                        row.phoneLabels[value] = CommonDataKinds.Phone.getTypeLabel(resources,cursor.getInt(3),cursor.getString(4)).toString()
                    }
                    types[1] -> if (value !in row.emails) {
                        row.emails.add(value)
                        row.emailLabels[value] = CommonDataKinds.Email.getTypeLabel(resources,cursor.getInt(3),cursor.getString(4)).toString()
                    }
                    types[2] -> if (row.organization.isEmpty()) {
                        row.organization = value
                        row.title=cursor.getString(5).orEmpty()
                        row.department=cursor.getString(6).orEmpty()
                    }
                    types[3] -> value.toLongOrNull()?.let(groupNames::get)?.let(row.labels::add)
                    types[4] -> if(row.note.isEmpty()) row.note=value
                    types[5] -> if(row.birthday.isEmpty() && cursor.getInt(3)==CommonDataKinds.Event.TYPE_BIRTHDAY) row.birthday=value
                    types[6] -> if(row.website.isEmpty()) row.website=value
                    types[7] -> if(row.address.isEmpty()) row.address=value
                }
            }
        } ?: error("Contact details unavailable")
        signal.throwIfCanceled()
        // A malformed/transitioning provider must not produce duplicate list keys.
        val identities=distinctProviderIdentities(rows.mapValues{it.value.contact.id})
        return DeviceDirectory(rows.map { (providerId,row) ->
            val identity=identities.getValue(providerId)
            DevicePerson(row.contact.copy(id=identity,phone = row.phones.firstOrNull().orEmpty(), organization = row.organization,
                email = row.emails.firstOrNull().orEmpty(), note=row.note,title=row.title,department=row.department,
                birthday=row.birthday,website=row.website,address=row.address,secondaryPhone=row.phones.getOrNull(1).orEmpty(),
                secondaryEmail=row.emails.getOrNull(1).orEmpty()), row.lookup, row.photo, row.phones.toList(), if(groupsKnown)row.labels.toSet()else emptySet(),
                row.emails.toList(), row.phoneLabels.toMap(), row.emailLabels.toMap(),groupsKnown)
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
    var foreground by mutableStateOf(false)
        private set
    var sessionGeneration by mutableStateOf(0)
        private set
    private var registered = false
    private var job: Job? = null
    private var cancellation: CancellationSignal? = null
    private var generation = 0
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { reload() }
    }
    fun hasPermission() = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    fun canUseDevice():Boolean {
        if(!enabled || !foreground) return false
        if(!hasPermission()) {
            revoke()
            return false
        }
        return true
    }
    private fun revoke() {
        disconnect()
        error="Device contact permission is off. Your private Grapsee address book is unchanged."
    }
    fun connect() {
        if (!hasPermission()) { error="Device contact permission was not granted."; return }
        sessionGeneration++
        enabled = true
        prefs.edit().putBoolean("device", true).apply()
        if (foreground) resume()
    }
    fun disconnect() {
        sessionGeneration++
        enabled = false
        deviceCard = null
        error = null
        prefs.edit().putBoolean("device", false).remove("device-card").apply()
        clear()
    }
    fun clearLocalCardIf(ids:Set<String>){if(localCard?.let{it in ids}==true){localCard=null;prefs.edit().remove("local-card").apply()}}
    fun reconcileLocalCard(keep:Set<String>) { localCard?.let { if(it !in keep) clearLocalCardIf(setOf(it)) } }
    fun setCard(id: String?) {
        // Persist a user-chosen identifier only, never a copy of provider contact data.
        if (enabled) {
            if(id!=null && (!canUseDevice() || directory.people.none { it.contact.id==id })) return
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
        if (!hasPermission()) { revoke();return }
        if (!registered) {
            try {
                AndroidContacts.observe(app.contentResolver, observer)
                registered = true
            } catch (_: Exception) {
                runCatching { app.contentResolver.unregisterContentObserver(observer) }
            }
        }
        reload()
    }
    fun pause() {
        foreground = false
        sessionGeneration++
        clear()
    }
    private fun clear() {
        generation++
        cancellation?.cancel()
        cancellation=null
        job?.cancel()
        job=null
        directory = DeviceDirectory()
        busy = false
        if (registered) runCatching { app.contentResolver.unregisterContentObserver(observer) }
        registered = false
    }
    fun reload() {
        if (!canUseDevice()) return
        val current = ++generation
        cancellation?.cancel()
        job?.cancel()
        val signal=CancellationSignal()
        cancellation=signal
        busy = true
        error = null
        // Provider invalidation immediately makes the old directory non-actionable.
        directory=DeviceDirectory()
        job = scope.launch {
            try {
                delay(120) // Coalesce bursts of provider invalidations.
                val result = withContext(Dispatchers.IO) { AndroidContacts.read(app.contentResolver, app.resources,signal) }
                if (current == generation && canUseDevice()) {
                    directory=result
                    if(!registered)error="Live device contact updates are unavailable. Refresh to reload the current directory."
                    // A vanished chosen system identity is not silently reassigned.
                    val chosen=deviceCard
                    if(chosen!=null && result.people.none{it.contact.id==chosen}){
                        deviceCard=null;prefs.edit().remove("device-card").apply()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current != generation) return@launch
                directory = DeviceDirectory()
                if(!hasPermission()) revoke()
                else error = "Device contacts are unavailable. Try again, or use your private address book."
            } finally {
                if (current == generation) { busy = false;cancellation=null;job=null }
            }
        }
    }
}
