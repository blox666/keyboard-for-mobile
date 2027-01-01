package com.example.quickkeys.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class AiRewriteAction(val label: String, val instruction: String) {
  FIX_GRAMMAR(
    label = "Fix",
    instruction = "Fix spelling, grammar, and punctuation only. Keep the meaning and tone the same.",
  ),
  CASUAL(
    label = "Casual",
    instruction = "Rewrite to sound natural, friendly, and casual for texting.",
  ),
  FORMAL(
    label = "Formal",
    instruction = "Rewrite to sound polite, clear, and professional.",
  ),
  SHORTEN(
    label = "Shorten",
    instruction = "Rewrite to be shorter and more concise while keeping the core meaning.",
  ),
}

sealed class AiResult {
  data class Success(val text: String) : AiResult()
  data class Error(val message: String) : AiResult()
}

/**
 * Minimal HTTPS client for Google's Gemini REST API using the user's own encrypted key.
 * Automatically discovers the best available Flash text model for the key via /v1beta/models
 * so it stays compatible even when older model names are retired.
 */
object GeminiClient {
  private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
  private const val CONNECT_TIMEOUT_MS = 10_000
  private const val READ_TIMEOUT_MS = 15_000

  @Volatile private var cachedModel: String? = null

  private val excludedModelTokens = listOf(
    "tts", "image", "audio", "video", "omni", "embedding", "aqa",
    "imagen", "veo", "live", "whisper", "robotics", "computer-use",
  )

  fun validateKey(apiKey: String): AiResult {
    val key = apiKey.trim()
    if (key.isEmpty()) return AiResult.Error("Paste a Gemini API key first")

    // Try top 3 active Flash/text models available for this key until one responds OK
    val candidates = when (val discovered = discoverModels(key)) {
      is ModelDiscovery.Found -> discovered.models
      is ModelDiscovery.Error -> return AiResult.Error(discovered.message)
    }

    var lastError: AiResult.Error? = null
    for (candidate in candidates.take(3)) {
      when (val ping = generateWithModel(key, candidate, "Reply with only the word: OK")) {
        is AiResult.Success -> {
          cachedModel = candidate
          return AiResult.Success("Connected using $candidate")
        }
        is AiResult.Error -> {
          lastError = ping
          // If the key itself is invalid/unauthorized, no need to retry other models
          if (ping.message.startsWith("Key error (")) return ping
        }
      }
    }
    return lastError ?: AiResult.Error("No working Gemini model found for this key")
  }

  fun rewriteText(apiKey: String, inputText: String, action: AiRewriteAction): AiResult {
    val cleanInput = inputText.trim()
    if (cleanInput.isEmpty()) return AiResult.Error("Type or select text first")
    val prompt = "${action.instruction} Return ONLY the rewritten text with no quotes, markdown, or extra explanation.\n\nText:\n$cleanInput"
    return generateWithFallback(apiKey, prompt)
  }

  fun translateText(apiKey: String, inputText: String, targetLanguageName: String): AiResult {
    val cleanInput = inputText.trim()
    if (cleanInput.isEmpty()) return AiResult.Error("Type or select text first")
    val prompt = "Translate the following text naturally into $targetLanguageName using native script. Return ONLY the translated text with no quotes, transliteration, or explanation.\n\nText:\n$cleanInput"
    return generateWithFallback(apiKey, prompt)
  }

  fun answerQuickQuestion(apiKey: String, query: String): AiResult {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return AiResult.Error("Enter a search query")
    val prompt = "Answer this briefly in 2 to 3 short sentences, plain text, no markdown or bullet symbols:\n$cleanQuery"
    return generateWithFallback(apiKey, prompt)
  }

  private fun generateWithFallback(apiKey: String, prompt: String): AiResult {
    val key = apiKey.trim()
    if (key.isEmpty()) return AiResult.Error("Connect a Gemini key first")

    val model = cachedModel ?: when (val discovered = discoverModels(key)) {
      is ModelDiscovery.Found -> discovered.models.first().also { cachedModel = it }
      is ModelDiscovery.Error -> return AiResult.Error(discovered.message)
    }

    val firstTry = generateWithModel(key, model, prompt)
    if (firstTry is AiResult.Success) return firstTry

    if (firstTry is AiResult.Error && (firstTry.message.contains("404") || firstTry.message.contains("429"))) {
      cachedModel = null
      val discovered = discoverModels(key)
      if (discovered is ModelDiscovery.Found) {
        for (alt in discovered.models.filter { it != model }.take(2)) {
          val retry = generateWithModel(key, alt, prompt)
          if (retry is AiResult.Success) {
            cachedModel = alt
            return retry
          }
        }
      }
    }
    return firstTry
  }

  private sealed class ModelDiscovery {
    data class Found(val models: List<String>) : ModelDiscovery()
    data class Error(val message: String) : ModelDiscovery()
  }

  private fun discoverModels(apiKey: String): ModelDiscovery {
    var connection: HttpURLConnection? = null
    return try {
      val url = URL("$BASE_URL/models")
      connection = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        setRequestProperty("x-goog-api-key", apiKey)
      }

      val code = connection.responseCode
      val responseText = readBody(connection, code)
      if (code !in 200..299) {
        return ModelDiscovery.Error(formatHttpError(code, responseText))
      }

      val models = JSONObject(responseText).optJSONArray("models")
        ?: return ModelDiscovery.Error("No models returned for this key")

      val eligible = ArrayList<String>()
      for (i in 0 until models.length()) {
        val obj = models.optJSONObject(i) ?: continue
        val rawName = obj.optString("name").removePrefix("models/")
        if (rawName.isEmpty()) continue
        val methods = obj.optJSONArray("supportedGenerationMethods") ?: continue
        var supportsGenerate = false
        for (j in 0 until methods.length()) {
          if (methods.optString(j) == "generateContent") {
            supportsGenerate = true
            break
          }
        }
        if (!supportsGenerate) continue
        val lower = rawName.lowercase()
        if (!lower.startsWith("gemini-")) continue
        if (excludedModelTokens.any { lower.contains(it) }) continue
        eligible.add(rawName)
      }

      if (eligible.isEmpty()) {
        return ModelDiscovery.Error("No text Gemini model available for this key")
      }

      val sorted = eligible.sortedByDescending { scoreModelName(it) }
      ModelDiscovery.Found(sorted)
    } catch (_: Exception) {
      ModelDiscovery.Error("No internet connection or timeout")
    } finally {
      connection?.disconnect()
    }
  }

  private fun scoreModelName(name: String): Int {
    val lower = name.lowercase()
    var score = 0
    // Prefer lightweight / fast Flash models for keyboard latency
    if (lower.contains("flash-lite")) score += 500
    else if (lower.contains("flash")) score += 450
    else if (lower.contains("pro")) score += 200

    // Prefer stable releases over preview/experimental builds
    if (!lower.contains("exp") && !lower.contains("preview") && !lower.contains("latest")) {
      score += 80
    } else if (lower.contains("latest")) {
      score += 40
    }

    // Prefer higher version numbers (e.g. gemini-3.8-flash > gemini-3.5-flash > gemini-2.5-flash)
    val match = Regex("""gemini-(\d+)(?:\.(\d+))?""").find(lower)
    if (match != null) {
      val major = match.groupValues[1].toIntOrNull() ?: 0
      val minor = match.groupValues[2].toIntOrNull() ?: 0
      score += major * 100 + minor * 10
    }
    return score
  }

  private fun generateWithModel(apiKey: String, model: String, prompt: String): AiResult {
    var connection: HttpURLConnection? = null
    return try {
      val endpoint = URL("$BASE_URL/models/$model:generateContent")
      connection = (endpoint.openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        doOutput = true
        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        setRequestProperty("x-goog-api-key", apiKey)
      }

      val body = JSONObject().apply {
        put(
          "contents",
          JSONArray().put(
            JSONObject().put(
              "parts",
              JSONArray().put(JSONObject().put("text", prompt)),
            )
          ),
        )
        put(
          "generationConfig",
          JSONObject().put("temperature", 0.2),
        )
      }

      connection.outputStream.use { os ->
        os.write(body.toString().toByteArray(Charsets.UTF_8))
      }

      val code = connection.responseCode
      val responseText = readBody(connection, code)
      if (code !in 200..299) {
        return AiResult.Error(formatHttpError(code, responseText))
      }

      val json = JSONObject(responseText)
      val candidates = json.optJSONArray("candidates")
      val text = candidates
        ?.optJSONObject(0)
        ?.optJSONObject("content")
        ?.optJSONArray("parts")
        ?.optJSONObject(0)
        ?.optString("text")
        ?.trim()
        .orEmpty()

      if (text.isEmpty()) {
        AiResult.Error("Empty response from $model")
      } else {
        AiResult.Success(text)
      }
    } catch (_: Exception) {
      AiResult.Error("No internet connection or timeout")
    } finally {
      connection?.disconnect()
    }
  }

  private fun readBody(connection: HttpURLConnection, code: Int): String {
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    return stream?.let {
      BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
    }.orEmpty()
  }

  private fun formatHttpError(code: Int, body: String): String {
    val detail = try {
      JSONObject(body).optJSONObject("error")?.optString("message")?.take(120).orEmpty()
    } catch (_: Exception) {
      ""
    }
    return when {
      code == 400 || code == 403 ->
        if (detail.isNotEmpty()) "Key error ($code): $detail" else "Invalid or unauthorized API key ($code)"
      code == 429 ->
        "Rate limit reached (429) — try again shortly"
      detail.isNotEmpty() ->
        "Gemini error ($code): $detail"
      else ->
        "Gemini error ($code)"
    }
  }
}
