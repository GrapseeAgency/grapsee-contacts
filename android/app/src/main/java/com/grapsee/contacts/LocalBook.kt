package com.grapsee.contacts

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException

class LocalBook(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "contacts-v1.json"))

    fun read(): List<Contact> {
        val bytes =
            try {
                file.openRead().use { it.readBytes() }
            } catch (e: FileNotFoundException) {
                if (!file.baseFile.exists()) return emptyList() else throw e
            }
        return ContactDocument.decode(bytes.toString(Charsets.UTF_8))
    }

    fun write(rows: List<Contact>) {
        val stream = file.startWrite()
        try {
            stream.write(ContactDocument.encode(rows).toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
