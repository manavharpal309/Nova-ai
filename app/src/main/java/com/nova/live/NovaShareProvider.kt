package com.nova.live

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

class NovaShareProvider : ContentProvider() {

    private fun shareDir(): File {
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        return File(ctx.cacheDir, "shares").apply { mkdirs() }
    }

    private fun fileFor(uri: Uri): File {
        val name = uri.lastPathSegment?.trim().orEmpty()
        if (name.isEmpty() || name.contains('/') || name.contains("..") || name.startsWith(".")) {
            throw FileNotFoundException("Invalid share file")
        }
        val dir = shareDir().canonicalFile
        val file = File(dir, name).canonicalFile
        if (file.parentFile?.canonicalPath != dir.canonicalPath) {
            throw FileNotFoundException("Invalid share path")
        }
        if (!file.exists()) throw FileNotFoundException("Share file not found")
        return file
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = fileFor(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val row = Array<Any?>(cols.size) { index ->
            when (cols[index]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val name = try {
            fileFor(uri).name
        } catch (_: Throwable) {
            uri.lastPathSegment.orEmpty()
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: WhatsAppCore.mimeForFile(name)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
