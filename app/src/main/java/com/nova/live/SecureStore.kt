package com.nova.live

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecureStore {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "nova_secret_store"
    private const val STORE = "nova_secure_store"
    private const val SUFFIX_CIPHER = "_cipher"
    private const val SUFFIX_IV = "_iv"

    fun put(context: Context, name: String, value: String): Boolean {
        if (value.isEmpty()) {
            remove(context, name)
            return true
        }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs(context).edit()
                .putString(
                    name + SUFFIX_CIPHER,
                    Base64.encodeToString(encrypted, Base64.NO_WRAP)
                )
                .putString(
                    name + SUFFIX_IV,
                    Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
                )
                .apply()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun get(context: Context, name: String): String? = try {
        val store = prefs(context)
        val encrypted = store.getString(name + SUFFIX_CIPHER, null) ?: return null
        val iv = store.getString(name + SUFFIX_IV, null) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
        )
        val clear = cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP))
        String(clear, Charsets.UTF_8)
    } catch (_: Throwable) {
        null
    }

    fun has(context: Context, name: String): Boolean = try {
        val store = prefs(context)
        store.contains(name + SUFFIX_CIPHER) || store.contains(name + SUFFIX_IV)
    } catch (_: Throwable) {
        false
    }

    fun remove(context: Context, name: String) {
        prefs(context).edit()
            .remove(name + SUFFIX_CIPHER)
            .remove(name + SUFFIX_IV)
            .apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
