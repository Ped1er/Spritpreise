package de.local.spritpreise.core

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.*
import java.security.*
import java.text.Normalizer
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.*

/**
 * Der mit dem Passwort verschlossene Schlüssel samt allem, was zum Öffnen außer dem Passwort nötig ist. Er steht in jeder Sicherung, damit jede für sich lesbar ist.
 * [m] Speicher in KiB, [t] Durchgänge und [p] Bahnen von Argon2id; [id] erkennt denselben Schlüssel auch nach einem Passwortwechsel wieder.
 */
@Serializable data class Lock(val m: Int, val t: Int, val p: Int, val salt: String, val key: String, val id: String) {
    /** ändert sich mit jedem Passwort */
    val tag get() = MessageDigest.getInstance("SHA-256").digest(salt.toByteArray()).take(2).joinToString("") { "%02x".format(it) }
    /** Der Kopf kommt aus fremden Dateien: nur Werte, die ein Handy verkraftet */
    val sane get() = m in 8 * 1024..128 * 1024 && t in 1..10 && p in 1..4 && ID.matches(id) && runCatching { Seal.bytes(salt).size in 16..64 && Seal.bytes(key).size == Seal.NONCE + Seal.KEY + Seal.TAG }.getOrDefault(false)
    companion object { val ID = Regex("[0-9a-f]{8}") }
}
/** Unverschlüsselter, aber gegen Änderungen geschützter Anfang einer Sicherung; [photos]: Namen der Belegfotos, damit das Aufräumen im Ordner auch ohne Passwort weiß, was noch gebraucht wird */
@Serializable data class Head(val lock: Lock, val photos: List<String> = emptyList())
/** Geöffneter Schlüssel */
class Secret(val lock: Lock, val key: ByteArray)

/**
 * Verschlüsselte Sicherungen. Aufbau: [MAGIC], Länge des Kopfs (4 Byte), Kopf als JSON, danach der Inhalt (JSON oder ZIP) als Strom aus AES-256-GCM-Abschnitten (Tink, AesGcmHkdfStreaming), an alles davor gebunden.
 * Der Schlüssel ist zufällig, das Passwort verschließt nur ihn: Ein neues Passwort braucht keine neuen Fotos.
 */
object Seal {
    const val END = ".spritbak"; const val MIN = 12
    private val MAGIC = "SPRITBAK".toByteArray() + 1; internal const val KEY = 32; internal const val NONCE = 12; internal const val TAG = 16; private const val MAX_HEAD = 4_000_000
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }; private val random = SecureRandom()
    private fun random(n: Int) = ByteArray(n).also(random::nextBytes)
    private fun text(b: ByteArray) = Base64.getEncoder().encodeToString(b); internal fun bytes(s: String): ByteArray = Base64.getDecoder().decode(s)

    /** Leerzeichen am Rand stammen meist von der Tastatur; Umlaute sind je nach Gerät verschieden zusammengesetzt */
    fun clean(password: String) = Normalizer.normalize(password.trim(), Normalizer.Form.NFC)
    /** 100 Bit Zufall in gut abtippbaren Gruppen, ohne leicht verwechselbare Zeichen */
    fun suggest() = List(20) { "abcdefghjkmnpqrstuvwxyz23456789"[random.nextInt(31)] }.chunked(4).joinToString("-") { it.joinToString("") }

    private fun derive(l: Lock, password: String): ByteArray { val out = ByteArray(KEY)
        try { Argon2BytesGenerator().apply { init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13).withMemoryAsKB(l.m).withIterations(l.t).withParallelism(l.p).withSalt(bytes(l.salt)).build()) }.generateBytes(clean(password).toByteArray(), out) }
        catch (e: OutOfMemoryError) { throw Told(tr(S.seal_memory)) }
        return out }
    private fun gcm(mode: Int, l: Lock, key: ByteArray, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(8 * TAG, nonce)); updateAAD("spritbak-1 ${l.id} ${l.m} ${l.t} ${l.p} ${l.salt}".toByteArray()) }

    fun create(password: String) = wrap(random(KEY), random(4).joinToString("") { "%02x".format(it) }, password)
    /** gleicher Schlüssel, neues Passwort */
    fun change(s: Secret, password: String) = wrap(s.key, s.lock.id, password)
    private fun wrap(key: ByteArray, id: String, password: String): Secret { val l = Lock(32 * 1024, 3, 1, text(random(16)), "", id); val nonce = random(NONCE)
        return Secret(l.copy(key = text(nonce + gcm(Cipher.ENCRYPT_MODE, l, derive(l, password), nonce).doFinal(key))), key) }
    /** null = falsches Passwort */
    fun open(l: Lock, password: String): Secret? { if (!l.sane) throw Told(tr(S.err_backup)); val b = bytes(l.key)
        return try { Secret(l, gcm(Cipher.DECRYPT_MODE, l, derive(l, password), b.copyOf(NONCE)).doFinal(b, NONCE, b.size - NONCE)) } catch (_: AEADBadTagException) { null } }

    private fun stream(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", KEY, 65_536, 0)
    /** Schreibt den Kopf und liefert den Strom für den Inhalt; erst sein Schließen macht die Datei vollständig */
    fun write(s: Secret, photos: Collection<String>, o: OutputStream): OutputStream { val head = json.encodeToString(Head.serializer(), Head(s.lock, photos.sorted())).toByteArray()
        val all = ByteArrayOutputStream().also { b -> DataOutputStream(b).run { write(MAGIC); writeInt(head.size); write(head) } }.toByteArray(); o.write(all); return stream(s.key).newEncryptingStream(o, all) }
    /** Liest bis zum Ende des Kopfs, null = keine verschlüsselte Sicherung. Dazu die gelesenen Bytes, an die der Inhalt gebunden ist. */
    private fun start(i: InputStream): Pair<Head, ByteArray>? { val d = DataInputStream(i); val m = ByteArray(MAGIC.size); try { d.readFully(m) } catch (_: EOFException) { return null }; if (!m.contentEquals(MAGIC)) { if (m.copyOf(8).contentEquals(MAGIC.copyOf(8)) && m[8] > MAGIC[8]) throw Told(tr(S.err_newer)); return null }
        try { val n = d.readInt(); if (n !in 2..MAX_HEAD) throw Told(tr(S.err_backup)); val b = ByteArrayOutputStream().also { o -> val part = ByteArray(65_536); var left = n; while (left > 0) { val k = d.read(part, 0, minOf(left, part.size)); if (k < 0) throw EOFException(); o.write(part, 0, k); left -= k } }.toByteArray()
            val h = json.decodeFromString(Head.serializer(), String(b)); if (!h.lock.sane) throw Told(tr(S.err_backup)); return h to m + java.nio.ByteBuffer.allocate(4).putInt(n).array() + b
        } catch (e: IllegalArgumentException) { throw Told(tr(S.err_backup)) } catch (e: EOFException) { throw Told(tr(S.err_backup)) } }
    fun head(i: InputStream) = start(i)?.first
    /** Der Inhalt gilt erst als echt, wenn der Strom bis zum Ende gelesen ist */
    fun read(i: InputStream, key: ByteArray): InputStream { val (_, all) = start(i) ?: throw Told(tr(S.err_backup)); return Whole(stream(key).newDecryptingStream(i, all)) }
    /** Beschädigtes meldet die Bibliothek mit einem langen technischen Text */
    private class Whole(i: InputStream) : FilterInputStream(i) { private fun <T> told(f: () -> T): T = try { f() } catch (e: IOException) { throw Told(tr(S.seal_damaged)).apply { initCause(e) } }
        override fun read() = told { `in`.read() }
        override fun read(b: ByteArray, off: Int, len: Int) = told { `in`.read(b, off, len) } }

    // ---- Belegfotos, je eine Datei neben den Sicherungen ----
    private val PHOTO = Regex("([0-9a-f-]{36}\\.jpg)-([0-9a-f]{8})\\.enc")
    fun photo(name: String, id: String) = "$name-$id.enc"
    /** Name des Fotos und Kennung des Schlüssels */
    fun photo(file: String): Pair<String, String>? = PHOTO.matchEntire(file)?.destructured?.let { (n, id) -> n to id }
    private fun bound(name: String) = "spritbak-1 $name".toByteArray()
    fun writePhoto(s: Secret, name: String, i: InputStream, o: OutputStream) = stream(s.key).newEncryptingStream(o, bound(name)).use { i.copyTo(it) }
    fun readPhoto(key: ByteArray, name: String, i: InputStream): InputStream = stream(key).newDecryptingStream(i, bound(name))
    /** So groß ist ein Foto von [n] Byte verschlüsselt */
    fun size(n: Long) = SIZES.expectedCiphertextSize(n)
    private val SIZES by lazy { stream(ByteArray(KEY)) }
}
