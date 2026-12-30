package de.local.spritpreise.data

import android.security.keystore.*
import java.security.KeyStore
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

/** Verschließt kleine Geheimnisse mit einem Schlüssel, der den Android Keystore nie verlässt. Kopierte App-Dateien sind ohne dieses Gerät wertlos. */
object Vault {
    private const val STORE = "AndroidKeyStore"; private const val NAME = "spritpreise"
    @Synchronized private fun key(create: Boolean): SecretKey? { val k = KeyStore.getInstance(STORE).apply { load(null) }; (k.getKey(NAME, null) as? SecretKey)?.let { return it }; if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run { init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey() } }
    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")
    /** null = der Keystore dieses Geräts versagt */
    fun close(b: ByteArray): String? = tries { val c = cipher().apply { init(Cipher.ENCRYPT_MODE, key(true)) }; val out = Base64.getEncoder().encodeToString(byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(b)); out.takeIf { read(it).contentEquals(b) } }
    /** null = nicht lesbar, etwa weil der Schlüssel verloren ging */
    fun open(s: String): ByteArray? = tries { read(s) }
    /** Nur wenn der Eintrag beschädigt ist und sich gar nicht mehr laden oder benutzen lässt: verwerfen, damit ein neuer entstehen kann. Was er verschloss, war ohnehin verloren. */
    fun repair(): Boolean { repeat(3) { try { KeyStore.getInstance(STORE).apply { load(null) }.getKey(NAME, null).let { if (it != null) cipher().init(Cipher.ENCRYPT_MODE, it) }; return false } catch (_: java.security.UnrecoverableKeyException) {} catch (_: java.security.InvalidKeyException) {} catch (_: Exception) { return false }; Thread.sleep(200) }
        return runCatching { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(NAME) }.isSuccess }
    private fun read(s: String): ByteArray? { val b = Base64.getDecoder().decode(s); val n = b[0].toInt(); return cipher().apply { init(Cipher.DECRYPT_MODE, key(false) ?: return null, GCMParameterSpec(128, b, 1, n)) }.doFinal(b, 1 + n, b.size - 1 - n) }
    /** Der Keystore antwortet auf manchen Geräten zeitweise nicht */
    private fun <T> tries(f: () -> T?): T? { repeat(3) { n -> if (n > 0) Thread.sleep(50); try { return f() } catch (_: Exception) {} }; return null }
}
