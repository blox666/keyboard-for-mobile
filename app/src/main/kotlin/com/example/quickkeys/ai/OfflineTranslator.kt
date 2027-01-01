package com.example.quickkeys.ai

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

data class TranslationLanguage(
  val code: String,
  val shortTag: String,
  val label: String,
  val offlineSupported: Boolean = true,
)

/**
 * Translates English text using Google ML Kit On-Device Translation for supported offline
 * languages, and signals callers to use connected Gemini AI for languages not included
 * in ML Kit's offline bundle (such as Malayalam and Punjabi).
 */
class OfflineTranslator {
  private var activeTargetCode: String? = null
  private var activeTranslator: Translator? = null

  fun translateFromEnglish(
    text: String,
    targetCode: String,
    onStatus: (String) -> Unit,
    onResult: (String) -> Unit,
    onNeedsAiFallback: (String) -> Unit,
    onError: (String) -> Unit,
  ) {
    val clean = text.trim()
    if (clean.isEmpty()) {
      onError("Type or select text first")
      return
    }

    val langLabel = labelFor(targetCode)
    val mlkitTarget = TranslateLanguage.fromLanguageTag(targetCode)
    if (mlkitTarget == null) {
      onNeedsAiFallback(langLabel)
      return
    }

    val translator = getOrCreateTranslator(targetCode, mlkitTarget)
    onStatus("Preparing $langLabel…")

    val conditions = DownloadConditions.Builder().build()
    translator.downloadModelIfNeeded(conditions)
      .addOnSuccessListener {
        onStatus("Translating…")
        translator.translate(clean)
          .addOnSuccessListener { translated ->
            onResult(translated)
          }
          .addOnFailureListener {
            onError("Translation failed")
          }
      }
      .addOnFailureListener {
        onError("Connect to internet once to download $langLabel")
      }
  }

  private fun getOrCreateTranslator(targetCode: String, mlkitTarget: String): Translator {
    val current = activeTranslator
    if (current != null && activeTargetCode == targetCode) {
      return current
    }
    current?.close()
    val options = TranslatorOptions.Builder()
      .setSourceLanguage(TranslateLanguage.ENGLISH)
      .setTargetLanguage(mlkitTarget)
      .build()
    val created = Translation.getClient(options)
    activeTargetCode = targetCode
    activeTranslator = created
    return created
  }

  fun close() {
    activeTranslator?.close()
    activeTranslator = null
    activeTargetCode = null
  }

  companion object {
    val SUPPORTED_LANGUAGES: List<TranslationLanguage> = listOf(
      TranslationLanguage("hi", "HI", "Hindi"),
      TranslationLanguage("ml", "ML", "Malayalam", offlineSupported = false),
      TranslationLanguage("ta", "TA", "Tamil"),
      TranslationLanguage("te", "TE", "Telugu"),
      TranslationLanguage("kn", "KN", "Kannada"),
      TranslationLanguage("bn", "BN", "Bengali"),
      TranslationLanguage("mr", "MR", "Marathi"),
      TranslationLanguage("gu", "GU", "Gujarati"),
      TranslationLanguage("ur", "UR", "Urdu"),
      TranslationLanguage("pa", "PA", "Punjabi", offlineSupported = false),
      TranslationLanguage("es", "ES", "Spanish"),
      TranslationLanguage("fr", "FR", "French"),
      TranslationLanguage("de", "DE", "German"),
      TranslationLanguage("ar", "AR", "Arabic"),
      TranslationLanguage("ja", "JA", "Japanese"),
      TranslationLanguage("ko", "KO", "Korean"),
      TranslationLanguage("zh", "ZH", "Chinese"),
      TranslationLanguage("ru", "RU", "Russian"),
      TranslationLanguage("pt", "PT", "Portuguese"),
      TranslationLanguage("it", "IT", "Italian"),
    )

    fun shortTagFor(code: String): String =
      SUPPORTED_LANGUAGES.firstOrNull { it.code == code }?.shortTag ?: code.uppercase()

    fun labelFor(code: String): String =
      SUPPORTED_LANGUAGES.firstOrNull { it.code == code }?.label ?: code.uppercase()

    fun nextLanguageCode(currentCode: String): String {
      val idx = SUPPORTED_LANGUAGES.indexOfFirst { it.code == currentCode }
      val nextIdx = if (idx < 0) 0 else (idx + 1) % SUPPORTED_LANGUAGES.size
      return SUPPORTED_LANGUAGES[nextIdx].code
    }
  }
}
