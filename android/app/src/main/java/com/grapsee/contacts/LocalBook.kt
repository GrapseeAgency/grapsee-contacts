package com.grapsee.contacts

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

class LocalBook(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "contacts-v1.json"))

    fun read(): List<Contact> = readState().rows

    fun readState(): ManagedBook {
        val bytes =
            try {
                file.openRead().use { it.readBytes() }
            } catch (e: FileNotFoundException) {
                if (!file.baseFile.exists()) return ManagedBook(emptyList()) else throw e
            }
        val book = ManagementDocument.decode(bytes.toString(Charsets.UTF_8))
        val active = LocalManagement.activeTrash(book.trash)
        val cleaned = book.copy(trash = active)
        if (active.size != book.trash.size) writeState(cleaned)
        return cleaned
    }

    fun write(rows: List<Contact>) {
        val current = readState()
        writeState(ManagedBook(rows, LocalManagement.withRemoved(current.rows, rows, current.trash)))
    }

    fun writeState(book: ManagedBook) {
        val stream = file.startWrite()
        try {
            stream.write(ManagementDocument.encode(book.copy(trash = LocalManagement.activeTrash(book.trash))).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
