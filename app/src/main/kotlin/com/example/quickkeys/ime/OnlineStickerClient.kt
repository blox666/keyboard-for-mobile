package com.example.quickkeys.ime

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class OnlineStickerEntry(
  val id: String,
  val name: String,
  val file: String,
  val mimeType: String,
  val sizeBytes: Long = 0L,
)

/**
 * Fetches and caches the public QuickKeys sticker/GIF pack from GitHub via jsDelivr CDN
 * (zero rate-limit, global edge cache) with raw.githubusercontent.com fallback.
 * Cached files live in `filesDir/online_stickers/` so repeat opens are instant & offline-ready.
 */
object OnlineStickerClient {
  const val REPO_OWNER = "blox666"
  const val REPO_NAME = "quickkeys-stickers"
  const val BRANCH = "main"
  const val REPO_LABEL = "$REPO_OWNER/$REPO_NAME"

  const val CDN_BASE_URL = "https://cdn.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@$BRANCH/"
  const val RAW_BASE_URL = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/$BRANCH/"
  const val MANIFEST_TTL_MS = 10L * 60L * 1000L // 10 minutes
  const val MAX_ONLINE_STICKER_BYTES = 12L * 1024L * 1024L

  private const val ROOT_DIR = "online_stickers"
  private const val FILES_DIR = "files"
  private const val MANIFEST_FILE = "manifest.json"
  private const val CONNECT_TIMEOUT_MS = 5000
  private const val READ_TIMEOUT_MS = 8000

  fun rootDir(filesDir: File): File = File(filesDir, ROOT_DIR)

  fun cacheFilesDir(filesDir: File): File = File(rootDir(filesDir), FILES_DIR)

  fun manifestFile(filesDir: File): File = File(rootDir(filesDir), MANIFEST_FILE)

  fun isSafeRelativePath(path: String): Boolean {
    val clean = path.trim()
    if (clean.isEmpty() || clean.startsWith("/") || clean.contains("://")) return false
    if (clean.contains('\\') || clean.contains('\u0000')) return false
    val segments = clean.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
    val lower = clean.lowercase()
    return lower.endsWith(".png") ||
      lower.endsWith(".webp") ||
      lower.endsWith(".gif") ||
      lower.endsWith(".jpg") ||
      lower.endsWith(".jpeg")
  }

  fun safeCacheFileName(entry: OnlineStickerEntry): String {
    val safeId = entry.id.replace(Regex("[^A-Za-z0-9_-]"), "").take(32).ifEmpty {
      entry.file.hashCode().toUInt().toString(16)
    }
    val ext = StickerStore.extensionForMime(entry.mimeType)
    return "online_$safeId.$ext"
  }

  fun cachedFileFor(filesDir: File, entry: OnlineStickerEntry): File =
    File(cacheFilesDir(filesDir), safeCacheFileName(entry))

  fun buildManifestUrls(cacheBustToken: Long? = null): List<String> {
    val suffix = if (cacheBustToken != null) "?t=$cacheBustToken" else ""
    return listOf(
      "${CDN_BASE_URL}manifest.json$suffix",
      "${RAW_BASE_URL}manifest.json$suffix",
    )
  }

  fun buildFileUrls(relativePath: String): List<String> {
    val encoded = relativePath
      .split('/')
      .joinToString("/") { seg -> URLEncoder.encode(seg, "UTF-8").replace("+", "%20") }
    return listOf(
      "$CDN_BASE_URL$encoded",
      "$RAW_BASE_URL$encoded",
    )
  }

  fun loadCachedManifest(filesDir: File): List<OnlineStickerEntry> {
    val file = manifestFile(filesDir)
    if (!file.exists()) return emptyList()
    return try {
      parseManifestJson(file.readText(Charsets.UTF_8))
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun isManifestStale(filesDir: File, nowMs: Long = System.currentTimeMillis()): Boolean {
    val file = manifestFile(filesDir)
    if (!file.exists() || file.length() == 0L) return true
    return nowMs - file.lastModified() > MANIFEST_TTL_MS
  }

  /**
   * Fetches `manifest.json` from jsDelivr CDN (fallback: raw GitHub), caches it on disk,
   * and returns the parsed sticker entries. Returns null if all endpoints failed.
   */
  fun fetchManifestRemote(filesDir: File, forceRefresh: Boolean = false): List<OnlineStickerEntry>? {
    val bust = if (forceRefresh) System.currentTimeMillis() / 1000L else null
    for (urlStr in buildManifestUrls(bust)) {
      var conn: HttpURLConnection? = null
      try {
        conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
          connectTimeout = CONNECT_TIMEOUT_MS
          readTimeout = READ_TIMEOUT_MS
          requestMethod = "GET"
          instanceFollowRedirects = true
          if (forceRefresh) useCaches = false
          setRequestProperty("User-Agent", "QuickKeys/1.0")
        }
        if (conn.responseCode !in 200..299) continue
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val parsed = parseManifestJson(text)
        writeAtomic(manifestFile(filesDir), text.toByteArray(Charsets.UTF_8))
        return parsed
      } catch (_: Exception) {
        // Try next mirror URL
      } finally {
        conn?.disconnect()
      }
    }
    return null
  }

  /**
   * Returns the locally cached sticker file if already downloaded, or downloads it from
   * jsDelivr CDN (fallback: raw GitHub) and caches it atomically.
   */
  fun ensureDownloaded(filesDir: File, entry: OnlineStickerEntry): File? {
    val target = cachedFileFor(filesDir, entry)
    if (target.exists() && target.length() > 0L) return target
    if (!isSafeRelativePath(entry.file)) return null

    cacheFilesDir(filesDir).mkdirs()
    val tmp = File(cacheFilesDir(filesDir), "${target.name}.tmp")
    for (urlStr in buildFileUrls(entry.file)) {
      var conn: HttpURLConnection? = null
      try {
        conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
          connectTimeout = CONNECT_TIMEOUT_MS
          readTimeout = READ_TIMEOUT_MS
          requestMethod = "GET"
          instanceFollowRedirects = true
          setRequestProperty("User-Agent", "QuickKeys/1.0")
        }
        if (conn.responseCode !in 200..299) continue
        var total = 0L
        val buf = ByteArray(8192)
        conn.inputStream.use { input ->
          tmp.outputStream().use { out ->
            while (true) {
              val read = input.read(buf)
              if (read <= 0) break
              total += read
              if (total > MAX_ONLINE_STICKER_BYTES) {
                tmp.delete()
                return null
              }
              out.write(buf, 0, read)
            }
          }
        }
        if (total <= 0L) {
          tmp.delete()
          continue
        }
        if (!tmp.renameTo(target)) {
          target.writeBytes(tmp.readBytes())
          tmp.delete()
        }
        return target
      } catch (_: Exception) {
        tmp.delete()
      } finally {
        conn?.disconnect()
      }
    }
    return null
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

  /**
   * Minimal dependency-free JSON parser for `manifest.json` so unit tests run on pure JVM.
   */
  fun parseManifestJson(json: String): List<OnlineStickerEntry> {
    val keyIdx = json.indexOf("\"stickers\"")
    if (keyIdx < 0) return emptyList()
    val arrStart = json.indexOf('[', keyIdx)
    if (arrStart < 0) return emptyList()

    val entries = ArrayList<OnlineStickerEntry>()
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
              parseEntryObject(json.substring(objStart, i + 1))?.let(entries::add)
              objStart = -1
            }
          }
          ']' -> if (depth == 0) break
        }
      }
      i++
    }
    return entries
  }

  private fun parseEntryObject(obj: String): OnlineStickerEntry? {
    val file = extractJsonString(obj, "file")?.trim().orEmpty()
    if (!isSafeRelativePath(file)) return null
    val size = extractJsonLong(obj, "size") ?: 0L
    if (size > MAX_ONLINE_STICKER_BYTES) return null
    val id = extractJsonString(obj, "id")?.trim().orEmpty()
      .ifEmpty { file.hashCode().toUInt().toString(16) }
    val name = extractJsonString(obj, "name")?.trim().orEmpty().ifEmpty { file.substringAfterLast('/') }
    val rawMime = extractJsonString(obj, "mime") ?: guessMimeFromFile(file)
    val mime = StickerStore.normalizeMimeType(rawMime)
    return OnlineStickerEntry(id = id, name = name, file = file, mimeType = mime, sizeBytes = size)
  }

  private fun guessMimeFromFile(path: String): String = when (path.substringAfterLast('.').lowercase()) {
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "jpg", "jpeg" -> "image/jpeg"
    else -> "image/png"
  }

  private fun extractJsonString(obj: String, key: String): String? {
    val pattern = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
    val raw = pattern.find(obj)?.groupValues?.get(1) ?: return null
    return unescapeJsonString(raw)
  }

  private fun extractJsonLong(obj: String, key: String): Long? {
    val pattern = Regex("\"$key\"\\s*:\\s*(\\d+)")
    return pattern.find(obj)?.groupValues?.get(1)?.toLongOrNull()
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
