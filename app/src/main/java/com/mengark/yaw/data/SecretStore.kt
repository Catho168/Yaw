package com.mengark.yaw.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALIAS = "yaw_api_key"
private const val TRANSFORM = "AES/GCM/NoPadding"
private const val IV_BYTES = 12

class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("yaw_secrets", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _apiKey = MutableStateFlow("")
    val apiKey: StateFlow<String> = _apiKey.asStateFlow()

    init {
        scope.launch { _apiKey.value = read() }
    }

    suspend fun setApiKey(value: String) = withContext(Dispatchers.IO) {
        if (value.isEmpty()) {
            prefs.edit().remove(KEY_API).commit()
        } else {
            prefs.edit().putString(KEY_API, encrypt(value)).commit()
        }
        _apiKey.value = value
    }

    private fun read(): String {
        val stored = prefs.getString(KEY_API, null) ?: return ""
        val plain = runCatching { decrypt(stored) }.getOrDefault("")
        if (plain.isEmpty()) prefs.edit().remove(KEY_API).commit()
        return plain
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val buffer = ByteBuffer.allocate(1 + iv.size + sealed.size)
        buffer.put(iv.size.toByte())
        buffer.put(iv)
        buffer.put(sealed)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val raw = Base64.decode(stored, Base64.NO_WRAP)
        val ivLength = raw[0].toInt()
        require(ivLength in 12..16 && raw.size > 1 + ivLength) { "bad ciphertext" }
        val iv = raw.copyOfRange(1, 1 + ivLength)
        val sealed = raw.copyOfRange(1 + ivLength, raw.size)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(sealed), Charsets.UTF_8)
    }

    private companion object {
        const val KEY_API = "api_key"
    }
}
