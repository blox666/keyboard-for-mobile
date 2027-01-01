package com.example.quickkeys.ime

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class KlipyItem(
  val id: String,
  val title: String,
  val thumbUrl: String,
  val url: String,
  val mimeType: String,
  val kind: String,
)

/**
 * Client for QuickKeys' Cloudflare Worker proxy in front of KLIPY API.
 * Keeps the KLIPY API key off the APK, caches trending feeds & media locally,
 * and serves millions of searchable GIFs & animated stickers to every user.
 */
object KlipyClient {
  const val WORKER_BASE_URL = "https://quickkeys-klipy.rohithsunillchaluvila.workers.dev"
  const val KIND_STICKER = "sticker"
  const val KIND_GIF = "gif"
  const val KIND_MEME = "meme"
  const val TRENDING_TTL_MS = 15L * 60L * 1000L // 15 minutes
  const val MAX_MEDIA_BYTES = 12L * 1024L * 1024L

  private const val ROOT_DIR = "klipy_cache"
  private const val THUMBS_DIR = "thumbs"
  private const val FILES_DIR = "files"
  private const val CONNECT_TIMEOUT_MS = 5000
  private const val READ_TIMEOUT_MS = 9000

  fun rootDir(filesDir: File): File = File(filesDir, ROOT_DIR)

  fun thumbsDir(filesDir: File): File = File(rootDir(filesDir), THUMBS_DIR)

  fun mediaFilesDir(filesDir: File): File = File(rootDir(filesDir), FILES_DIR)

  fun trendingCacheFile(filesDir: File, kind: String): File =
    File(rootDir(filesDir), "trending_${safeToken(kind)}.json")

  fun buildTrendingUrl(kind: String, limit: Int = 24): String =
    "$WORKER_BASE_URL/trending?type=${safeToken(kind)}&limit=$limit&locale=IN"

  fun buildSearchUrl(kind: String, query: String, limit: Int = 24): String {
    val encQ = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
    return "$WORKER_BASE_URL/search?type=${safeToken(kind)}&q=$encQ&limit=$limit&locale=IN"
  }

  fun cachedFileFor(filesDir: File, item: KlipyItem, isThumb: Boolean): File {
    val dir = if (isThumb) thumbsDir(filesDir) else mediaFilesDir(filesDir)
    val prefix = if (isThumb) "th" else "kl"
    val safeId = safeToken(item.id).take(32).ifEmpty { item.url.hashCode().toUInt().toString(16) }
    val ext = StickerStore.extensionForMime(item.mimeType)
    return File(dir, "${prefix}_${safeId}.$ext")
  }

  fun loadCachedTrending(filesDir: File, kind: String): List<KlipyItem> {
    val file = trendingCacheFile(filesDir, kind)
    if (!file.exists()) return emptyList()
    return try {
      parseItemsJson(file.readText(Charsets.UTF_8))
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun isTrendingStale(filesDir: File, kind: String, nowMs: Long = System.currentTimeMillis()): Boolean {
    val file = trendingCacheFile(filesDir, kind)
    if (!file.exists() || file.length() == 0L) return true
    return nowMs - file.lastModified() > TRENDING_TTL_MS
  }

  fun fetchTrending(filesDir: File, kind: String, limit: Int = 24): List<KlipyItem>? {
    val text = if (kind == KIND_MEME) {
      // Uses dedicated meme endpoint if deployed; falls back to GIF meme search right away.
      httpGetText(buildTrendingUrl(KIND_MEME, limit))
        ?: httpGetText(buildSearchUrl(KIND_GIF, "meme", limit))
    } else {
      httpGetText(buildTrendingUrl(kind, limit))
    } ?: return null
    val parsed = parseItemsJson(text)
    if (parsed.isNotEmpty()) {
      writeAtomic(trendingCacheFile(filesDir, kind), text.toByteArray(Charsets.UTF_8))
    }
    return parsed
  }

  fun search(kind: String, query: String, limit: Int = 24): List<KlipyItem>? {
    val clean = query.trim()
    if (clean.isEmpty()) return emptyList()
    val text = if (kind == KIND_MEME) {
      val memeQuery = if (clean.contains("meme", ignoreCase = true)) clean else "$clean meme"
      httpGetText(buildSearchUrl(KIND_GIF, memeQuery, limit))
    } else {
      httpGetText(buildSearchUrl(kind, clean, limit))
    } ?: return null
    return parseItemsJson(text)
  }

  fun ensureDownloaded(filesDir: File, item: KlipyItem, isThumb: Boolean): File? {
    val target = cachedFileFor(filesDir, item, isThumb)
    if (target.exists() && target.length() > 0L) return target
    val targetUrl = if (isThumb) item.thumbUrl else item.url
    if (!targetUrl.startsWith("https://")) return null

    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    var conn: HttpURLConnection? = null
    return try {
      conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        requestMethod = "GET"
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "QuickKeys/1.0")
      }
      if (conn.responseCode !in 200..299) return null
      var total = 0L
      val buf = ByteArray(8192)
      conn.inputStream.use { input ->
        tmp.outputStream().use { out ->
          while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > MAX_MEDIA_BYTES) {
              tmp.delete()
              return null
            }
            out.write(buf, 0, read)
          }
        }
      }
      if (total <= 0L) {
        tmp.delete()
        return null
      }
      if (!tmp.renameTo(target)) {
        target.writeBytes(tmp.readBytes())
        tmp.delete()
      }
      target
    } catch (_: Exception) {
      tmp.delete()
      null
    } finally {
      conn?.disconnect()
    }
  }

  private fun httpGetText(urlStr: String): String? {
    var conn: HttpURLConnection? = null
    return try {
      conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        requestMethod = "GET"
        instanceFollowRedirects = true
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "QuickKeys/1.0")
      }
      if (conn.responseCode !in 200..299) return null
      conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Exception) {
      null
    } finally {
      conn?.disconnect()
    }
  }

  private fun writeAtomic(dest: File, bytes: ByteArray) {
    try {
      dest.parentFile?.mkdirs()
      val tmp = File(dest.parentFile, "${dest.name}.tmp")
      tmp.writeBytes(bytes)
      if (!tmp.renameTo(dest)) {
        dest.writeBytes(bytes)
        tmp.delete()
      }
    } catch (_: Exception) {
      // Cache write failure is non-fatal
    }
  }

  private fun safeToken(raw: String): String = raw.replace(Regex("[^A-Za-z0-9_-]"), "")

  /**
   * Minimal dependency-free parser for the normalized Worker JSON `{ "items": [...] }`.
   */
  fun parseItemsJson(json: String): List<KlipyItem> {
    val keyIdx = json.indexOf("\"items\"")
    if (keyIdx < 0) return emptyList()
    val arrStart = json.indexOf('[', keyIdx)
    if (arrStart < 0) return emptyList()

    val out = ArrayList<KlipyItem>()
    var i = arrStart + 1
    var inStr = false
    var escaped = false
    var objStart = -1
    var depth = 0

    while (i < json.length) {
      val ch = json[i]
      if (inStr) {
        if (escaped) {
          escaped = false
        } else if (ch == '\\') {
          escaped = true
        } else if (ch == '"') {
          inStr = false
        }
      } else {
        when (ch) {
          '"' -> inStr = true
          '{' -> {
            if (depth == 0) objStart = i
            depth++
          }
          '}' -> {
            depth--
            if (depth == 0 && objStart >= 0) {
              parseItemObject(json.substring(objStart, i + 1))?.let(out::add)
              objStart = -1
            }
          }
          ']' -> if (depth == 0) break
        }
      }
      i++
    }
    return out
  }

  private fun parseItemObject(obj: String): KlipyItem? {
    val url = extractJsonString(obj, "url")?.trim().orEmpty()
    if (!url.startsWith("https://")) return null
    val thumb = extractJsonString(obj, "thumbUrl")?.trim().orEmpty()
      .takeIf { it.startsWith("https://") } ?: url
    val id = extractJsonString(obj, "id")?.trim().orEmpty()
      .ifEmpty { url.hashCode().toUInt().toString(16) }
    val title = extractJsonString(obj, "title")?.trim().orEmpty()
    val mime = StickerStore.normalizeMimeType(extractJsonString(obj, "mime"))
    val kind = extractJsonString(obj, "kind")?.trim().orEmpty().ifEmpty { KIND_STICKER }
    return KlipyItem(id = id, title = title, thumbUrl = thumb, url = url, mimeType = mime, kind = kind)
  }

  private fun extractJsonString(obj: String, key: String): String? {
    val pattern = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    val raw = pattern.find(obj)?.groupValues?.get(1) ?: return null
    return unescapeJsonString(raw)
  }

  private fun unescapeJsonString(raw: String): String = buildString(raw.length) {
    var i = 0
    while (i < raw.length) {
      val ch = raw[i]
      if (ch == '\\' && i + 1 < raw.length) {
        when (val next = raw[i + 1]) {
          '"', '\\', '/' -> { append(next); i += 2 }
          'n' -> { append('\n'); i += 2 }
          'r' -> { append('\r'); i += 2 }
          't' -> { append('\t'); i += 2 }
          'u' -> if (i + 5 < raw.length) {
            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
            if (code != null) append(code.toChar())
            i += 6
          } else {
            append(next); i += 2
          }
          else -> { append(next); i += 2 }
        }
      } else {
        append(ch)
        i++
      }
    }
  }
}
