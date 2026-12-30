package de.local.spritpreise.data

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.*
import de.local.spritpreise.core.*
import kotlinx.coroutines.*
import java.io.*
import java.util.UUID

/** Fotos der Kassenbons: verkleinert und neu kodiert, damit weder Standort noch andere Angaben der Kamera darin stehen. Sie liegen nur im privaten Speicher der App. */
class Photos(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "belege")
    /** Hierhin schreibt die Kamera-App */
    val shot: File get() = File(ctx.cacheDir, "aufnahme/beleg.jpg").also { it.parentFile!!.mkdirs() }
    fun file(name: String) = File(dir, name.also { require(valid(it)) })
    fun has(name: String) = valid(name) && file(name).length() > 0

    /** Übernimmt ein Bild oder die erste Seite einer PDF und liefert den Namen des Fotos */
    suspend fun add(uri: Uri): String = withContext(Dispatchers.IO) { val raw = File.createTempFile("beleg", null, ctx.cacheDir)
        try { (ctx.contentResolver.openInputStream(uri) ?: throw IOException()).use { s -> raw.outputStream().use { o -> copy(s, o, 100_000_000) } }; ensureActive()
            val b = decode(raw); val name = "${UUID.randomUUID()}.jpg"; dir.mkdirs(); val part = File(dir, "$name.teil")
            try { part.outputStream().use { if (!b.compress(Bitmap.CompressFormat.JPEG, 80, it)) throw IOException() }; if (!part.renameTo(file(name))) throw IOException() } finally { b.recycle(); part.delete() }
            name
        } catch (e: OutOfMemoryError) { throw IOException(e) } finally { raw.delete() } }

    private fun decode(f: File): Bitmap { val head = ByteArray(1024).let { b -> f.inputStream().use { s -> String(b, 0, s.read(b).coerceAtLeast(0), Charsets.ISO_8859_1) } }
        fun fit(w: Int, h: Int, grow: Boolean = false) = (SIDE.toFloat() / maxOf(w, h)).let { if (grow) it else minOf(1f, it) }
        /** Durchsichtiges würde als JPEG schwarz */
        fun white(w: Int, h: Int) = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        if ("%PDF-" in head) return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { r -> r.openPage(0).use { p -> val s = fit(p.width, p.height, true); white((p.width * s).toInt(), (p.height * s).toInt()).also { p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } }
        val turn = Matrix(); val b = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ -> val s = fit(i.size.width, i.size.height); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSize((i.size.width * s).toInt().coerceAtLeast(1), (i.size.height * s).toInt().coerceAtLeast(1)) } // dreht selbst
        else { when (runCatching { android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 2 -> turn.setScale(-1f, 1f); 3 -> turn.setRotate(180f); 4 -> turn.setScale(1f, -1f); 5 -> { turn.setRotate(90f); turn.postScale(-1f, 1f) }; 6 -> turn.setRotate(90f); 7 -> { turn.setRotate(-90f); turn.postScale(-1f, 1f) }; 8 -> turn.setRotate(-90f) }
            sampled(f, SIDE) ?: throw IOException() }
        fit(b.width, b.height).let { turn.postScale(it, it) }; val box = RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()); turn.mapRect(box); turn.postTranslate(-box.left, -box.top)
        return white(Math.round(box.width()), Math.round(box.height())).also { Canvas(it).drawBitmap(b, turn, Paint(Paint.FILTER_BITMAP_FLAG)); b.recycle() } }
    /** Grob verkleinert, längste Seite aber nie unter [side], sofern das Bild so groß ist */
    private fun sampled(f: File, side: Int): Bitmap? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); var n = 1; while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2; return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n }) }
    /** Zum Anzeigen, null = fehlt oder unlesbar */
    suspend fun load(name: String, side: Int): Bitmap? = withContext(Dispatchers.IO) { if (!has(name)) null else try { sampled(file(name), side) } catch (_: OutOfMemoryError) { null } }

    /** Übernimmt ein Foto aus einer Sicherung */
    fun put(name: String, s: InputStream) { dir.mkdirs(); val part = File(dir, "$name.teil"); try { part.outputStream().use { copy(s, it, LARGEST) }; if (!part.renameTo(file(name))) throw IOException() } finally { part.delete() } }
    fun size(names: Collection<String>) = names.filter(::has).sumOf { file(it).length() }
    /** Entfernt Fotos, die kein Eintrag mehr braucht. Jüngere als einen Tag nicht: Sie können zu einem noch offenen Eintrag gehören */
    fun tidy(used: Set<String>) { val old = System.currentTimeMillis() - DAY; dir.listFiles()?.forEach { if (it.name !in used && it.lastModified() < old) it.delete() }; shot.let { if (it.lastModified() < old) it.delete() } }

    companion object { /** längste Seite in Pixeln */ private const val SIDE = 2000
        /** größtes Foto, das aus einer Sicherung übernommen wird */ const val LARGEST = 20_000_000L
        private val NAME = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.jpg")
        /** Namen kommen auch aus Sicherungen: nie ein Pfad */
        fun valid(name: String) = NAME.matches(name)
        fun copy(s: InputStream, o: OutputStream, max: Long) { val b = ByteArray(65_536); var n = 0L; while (true) { val k = s.read(b); if (k < 0) break; n += k; if (n > max) throw IOException(tr(S.photo_big)); o.write(b, 0, k) } }
    }
}
