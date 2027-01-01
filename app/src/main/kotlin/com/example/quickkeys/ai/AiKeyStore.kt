package com.example.quickkeys.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the user's optional Gemini API key on-device using Android Keystore (AES-GCM).
 * No API key is ever bundled inside the APK.
 */
class AiKeyStore(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun hasKey(): Boolean = !getKey().isNullOrBlank()

  fun saveKey(apiKey: String): Boolean {
    val clean = apiKey.trim()
    if (clean.isEmpty()) return false
    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
      val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
      val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
      val payload = Base64.encodeToString(encrypted, Base64.NO_WRAP)
      prefs.edit()
        .putString(KEY_IV, iv)
        .putString(KEY_CIPHER, payload)
        .apply()
      true
    } catch (_: Exception) {
      false
    }
  }

  fun getKey(): String? {
    val ivStr = prefs.getString(KEY_IV, null) ?: return null
    val payloadStr = prefs.getString(KEY_CIPHER, null) ?: return null
    return try {
      val iv = Base64.decode(ivStr, Base64.NO_WRAP)
      val payload = Base64.decode(payloadStr, Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
      String(cipher.doFinal(payload), Charsets.UTF_8).takeIf { it.isNotBlank() }
    } catch (_: Exception) {
      null
    }
  }

  fun clearKey() {
    prefs.edit().remove(KEY_IV).remove(KEY_CIPHER).apply()
  }

  fun maskedKey(): String? {
    val k = getKey() ?: return null
    return if (k.length <= 10) "••••" else "${k.take(6)}••••${k.takeLast(4)}"
  }

  private fun getOrCreateSecretKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null)
    if (existing is SecretKey) return existing

    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    generator.init(spec)
    return generator.generateKey()
  }

  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "quickkeys_gemini_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFS_NAME = "quickkeys_ai_secure_prefs"
    private const val KEY_IV = "iv"
    private const val KEY_CIPHER = "cipher"

    /** Lightweight heuristic to spot a Google AI Studio / Gemini API key in clipboard text. */
    fun looksLikeGeminiKey(raw: String?): Boolean {
      val clean = raw?.trim().orEmpty()
      return clean.startsWith("AIza") && clean.length in 30..60 && clean.none { it.isWhitespace() }
    }
  }
}
