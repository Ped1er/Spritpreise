package de.local.spritpreise

import android.content.*
import android.database.*
import android.net.Uri
import android.os.*
import android.provider.*
import android.provider.DocumentsContract.*
import java.io.*

/** Kleiner Dateianbieter für den Gerätetest: Den Ordner könnte sonst nur ein Mensch auswählen. Nicht in der Release-Fassung. */
class TestFolder : DocumentsProvider() {
    private val root get() = box(context!!); private fun file(id: String) = if (id == "root") root else File(root, id)
    private fun row(c: MatrixCursor, id: String) { val f = file(id); if (!f.exists()) throw FileNotFoundException(id); c.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, if (id == "root") "Testordner" else f.name).add(Document.COLUMN_SIZE, f.length()).add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
        .add(Document.COLUMN_MIME_TYPE, if (f.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream").add(Document.COLUMN_FLAGS, Document.FLAG_DIR_SUPPORTS_CREATE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_RENAME) }
    private fun id(f: File) = f.relativeTo(root).path
    override fun onCreate() = true
    override fun queryRoots(p: Array<out String>?): Cursor = MatrixCursor(arrayOf(Root.COLUMN_ROOT_ID))
    override fun queryDocument(id: String, p: Array<out String>?): Cursor = MatrixCursor(p ?: ALL).also { row(it, id) }
    override fun queryChildDocuments(id: String, p: Array<out String>?, order: String?): Cursor = MatrixCursor(p ?: ALL).also { c -> if (slow > 0) { slow--; c.extras = android.os.Bundle().apply { putBoolean(android.provider.DocumentsContract.EXTRA_LOADING, true) }; return c }; file(id).listFiles()?.forEach { row(c, id(it)) } }
    override fun isChildDocument(parent: String, id: String) = file(id).startsWith(file(parent))
    override fun createDocument(parent: String, mime: String, name: String): String { val f = File(file(parent), name); if (mime == Document.MIME_TYPE_DIR) f.mkdirs() else f.createNewFile(); return id(f) }
    override fun renameDocument(id: String, name: String): String { val f = file(id); val n = File(f.parentFile, name); f.renameTo(n); return id(n) }
    override fun deleteDocument(id: String) { file(id).deleteRecursively() }
    override fun openDocument(id: String, mode: String, s: CancellationSignal?): ParcelFileDescriptor { if (trouble && 'w' in mode) throw FileNotFoundException("Testfehler"); return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode)) }
    companion object { private val ALL = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
        @Volatile var trouble = false
        /** So viele Abfragen liefern noch nichts, wie bei einem Anbieter im Netz, der erst lädt */
        @Volatile var slow = 0
        fun box(c: Context) = File(c.cacheDir, "testordner")
        fun uri(c: Context): Uri = buildTreeDocumentUri("${c.packageName}.testordner", "root") }
}
