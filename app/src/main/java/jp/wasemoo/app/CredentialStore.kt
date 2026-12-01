package jp.wasemoo.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Android Keystore の鍵で AES-GCM 暗号化して ID・パスワードを保存する */
class CredentialStore(context: Context) {
    private val sp = context.getSharedPreferences("cred", Context.MODE_PRIVATE)

    fun save(user: String, password: String) {
        sp.edit {
            putString("u", encrypt(user))
            putString("p", encrypt(password))
        }
    }

    fun load(): Pair<String, String>? {
        val u = sp.getString("u", null) ?: return null
        val p = sp.getString("p", null) ?: return null
        return try {
            decrypt(u) to decrypt(p)
        } catch (e: Exception) {
            clear()
            null
        }
    }

    fun user(): String? = load()?.first

    fun hasCredentials() = sp.contains("u") && sp.contains("p")

    fun clear() = sp.edit { clear() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return b64(cipher.iv) + ":" + b64(ct)
    }

    private fun decrypt(stored: String): String {
        val (iv, ct) = stored.split(":", limit = 2)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, unb64(iv)))
        return String(cipher.doFinal(unb64(ct)), Charsets.UTF_8)
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)

    private companion object {
        const val ALIAS = "wasemoo_credentials"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
