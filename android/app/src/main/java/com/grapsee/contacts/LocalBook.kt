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
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        val book = ManagementDocument.decode(text)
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
        val cleaned=book.copy(trash = LocalManagement.activeTrash(book.trash))
        val encoded=ManagementDocument.encode(cleaned)
        require(ManagementDocument.decode(encoded)==cleaned) { "Address book validation failed" }
        val buffer = Charsets.UTF_8.newEncoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(encoded))
        val bytes = ByteArray(buffer.remaining()).also{buffer.get(it)}
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
