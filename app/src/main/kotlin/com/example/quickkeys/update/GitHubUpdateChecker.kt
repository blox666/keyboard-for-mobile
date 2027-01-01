package com.example.quickkeys.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.quickkeys.settings.KeyboardPreferences
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdateInfo(
  val tagName: String,
  val versionName: String,
  val notes: String,
  val apkDownloadUrl: String?,
  val apkName: String?,
  val apkSizeBytes: Long,
  val htmlUrl: String,
)

sealed class UpdateCheckResult {
  data class UpdateAvailable(val info: ReleaseUpdateInfo) : UpdateCheckResult()
  data class UpToDate(val currentVersion: String) : UpdateCheckResult()
  data object Skipped : UpdateCheckResult()
  data class Error(val message: String) : UpdateCheckResult()
}

/**
 * Checks GitHub Releases once per day for a newer QuickKeys APK and downloads/launches
 * Android's package installer via FileProvider.
 */
object GitHubUpdateChecker {
  const val GITHUB_OWNER = "blox666"
  const val GITHUB_REPO = "keyboard-for-mobile"
  const val LATEST_RELEASE_API =
    "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
  const val RELEASES_PAGE_URL =
    "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

  const val PREF_LAST_CHECK_MS = "github_update_last_check_ms"
  const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
  private const val CONNECT_TIMEOUT_MS = 10_000
  private const val READ_TIMEOUT_MS = 15_000
  private const val DOWNLOAD_TIMEOUT_MS = 60_000

  fun shouldAutoCheck(lastCheckMs: Long, nowMs: Long): Boolean {
    if (lastCheckMs <= 0L) return true
    return (nowMs - lastCheckMs) >= CHECK_INTERVAL_MS
  }

  fun normalizeVersion(raw: String): String {
    val trimmed = raw.trim().removePrefix("v").removePrefix("V")
    return trimmed.substringBefore('-').substringBefore('+').trim()
  }

  fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
    val remoteParts = normalizeVersion(remoteTag).split('.').mapNotNull { it.toIntOrNull() }
    val localParts = normalizeVersion(currentVersion).split('.').mapNotNull { it.toIntOrNull() }
    if (remoteParts.isEmpty() || localParts.isEmpty()) return false
    val maxLen = maxOf(remoteParts.size, localParts.size)
    for (i in 0 until maxLen) {
      val r = remoteParts.getOrElse(i) { 0 }
      val l = localParts.getOrElse(i) { 0 }
      if (r != l) return r > l
    }
    return false
  }

  fun installedVersionName(context: Context): String = try {
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageInfo(
        context.packageName,
        android.content.pm.PackageManager.PackageInfoFlags.of(0),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(context.packageName, 0)
    }
    info.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
  } catch (_: Exception) {
    "1.0"
  }

  fun parseLatestReleaseJson(jsonBody: String): ReleaseUpdateInfo? {
    val root = parseJsonObject(jsonBody) ?: return null
    val tag = root["tag_name"]?.trim().orEmpty()
    if (tag.isEmpty()) return null
    val notes = root["body"]?.trim().orEmpty()
    val htmlUrl = root["html_url"]?.trim().orEmpty().ifBlank { RELEASES_PAGE_URL }

    var apkUrl: String? = null
    var apkName: String? = null
    var apkSize = 0L
    val assetsArray = extractJsonArray(jsonBody, "assets")
    if (assetsArray != null) {
      for (assetObjStr in splitTopLevelObjects(assetsArray)) {
        val asset = parseJsonObject(assetObjStr) ?: continue
        val name = asset["name"].orEmpty()
        if (name.endsWith(".apk", ignoreCase = true)) {
          val url = asset["browser_download_url"].orEmpty()
          if (url.isNotBlank()) {
            if (apkUrl == null || name.contains("arm64", ignoreCase = true)) {
              apkUrl = url
              apkName = name
              apkSize = asset["size"]?.toLongOrNull() ?: 0L
            }
          }
        }
      }
    }

    return ReleaseUpdateInfo(
      tagName = tag,
      versionName = normalizeVersion(tag),
      notes = notes,
      apkDownloadUrl = apkUrl,
      apkName = apkName,
      apkSizeBytes = apkSize,
      htmlUrl = htmlUrl,
    )
  }

  private fun parseJsonObject(raw: String): Map<String, String>? {
    val out = HashMap<String, String>()
    var i = raw.indexOf('{')
    if (i < 0) return null
    i++
    val n = raw.length
    while (i < n) {
      while (i < n && raw[i].isWhitespace()) i++
      if (i >= n || raw[i] == '}') break
      if (raw[i] == ',') { i++; continue }
      if (raw[i] != '"') break
      val (key, afterKey) = readJsonString(raw, i) ?: break
      i = afterKey
      while (i < n && raw[i].isWhitespace()) i++
      if (i >= n || raw[i] != ':') break
      i++
      while (i < n && raw[i].isWhitespace()) i++
      if (i >= n) break
      when (raw[i]) {
        '"' -> {
          val (value, afterVal) = readJsonString(raw, i) ?: break
          out[key] = value
          i = afterVal
        }
        '{', '[' -> {
          i = skipBalanced(raw, i)
        }
        else -> {
          val start = i
          while (i < n && raw[i] != ',' && raw[i] != '}' && !raw[i].isWhitespace()) i++
          out[key] = raw.substring(start, i)
        }
      }
    }
    return out
  }

  private fun extractJsonArray(raw: String, fieldName: String): String? {
    val keyPattern = "\"$fieldName\""
    var idx = raw.indexOf(keyPattern)
    while (idx >= 0) {
      var j = idx + keyPattern.length
      while (j < raw.length && raw[j].isWhitespace()) j++
      if (j < raw.length && raw[j] == ':') {
        j++
        while (j < raw.length && raw[j].isWhitespace()) j++
        if (j < raw.length && raw[j] == '[') {
          val end = skipBalanced(raw, j)
          return raw.substring(j, end)
        }
      }
      idx = raw.indexOf(keyPattern, idx + 1)
    }
    return null
  }

  private fun splitTopLevelObjects(arrayJson: String): List<String> {
    val list = ArrayList<String>()
    var i = 0
    val n = arrayJson.length
    while (i < n) {
      if (arrayJson[i] == '{') {
        val end = skipBalanced(arrayJson, i)
        if (end > i) list.add(arrayJson.substring(i, end))
        i = end
      } else {
        i++
      }
    }
    return list
  }

  private fun readJsonString(raw: String, startQuote: Int): Pair<String, Int>? {
    val sb = StringBuilder()
    var i = startQuote + 1
    val n = raw.length
    while (i < n) {
      val ch = raw[i]
      if (ch == '\\' && i + 1 < n) {
        when (val esc = raw[i + 1]) {
          '"', '\\', '/' -> sb.append(esc)
          'n' -> sb.append('\n')
          'r' -> sb.append('\r')
          't' -> sb.append('\t')
          'u' -> {
            if (i + 5 < n) {
              raw.substring(i + 2, i + 6).toIntOrNull(16)?.let { sb.append(it.toChar()) }
              i += 4
            }
          }
          else -> sb.append(esc)
        }
        i += 2
      } else if (ch == '"') {
        return sb.toString() to (i + 1)
      } else {
        sb.append(ch)
        i++
      }
    }
    return null
  }

  private fun skipBalanced(raw: String, start: Int): Int {
    val open = raw[start]
    val close = if (open == '{') '}' else ']'
    var depth = 0
    var inStr = false
    var i = start
    val n = raw.length
    while (i < n) {
      val ch = raw[i]
      if (inStr) {
        if (ch == '\\') {
          i += 2
          continue
        }
        if (ch == '"') inStr = false
      } else {
        when (ch) {
          '"' -> inStr = true
          open -> depth++
          close -> {
            depth--
            if (depth == 0) return i + 1
          }
        }
      }
      i++
    }
    return n
  }

  fun checkForUpdate(
    context: Context,
    currentVersion: String = installedVersionName(context),
    force: Boolean = false,
  ): UpdateCheckResult {
    val prefs = context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val lastCheck = prefs.getLong(PREF_LAST_CHECK_MS, 0L)
    if (!force && !shouldAutoCheck(lastCheck, now)) {
      return UpdateCheckResult.Skipped
    }

    var conn: HttpURLConnection? = null
    return try {
      conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "QuickKeys-Android/$currentVersion")
      }
      val code = conn.responseCode
      if (code == 404) {
        prefs.edit().putLong(PREF_LAST_CHECK_MS, now).apply()
        return UpdateCheckResult.UpToDate(currentVersion)
      }
      if (code !in 200..299) {
        return UpdateCheckResult.Error("GitHub returned HTTP $code")
      }
      val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
      prefs.edit().putLong(PREF_LAST_CHECK_MS, now).apply()
      val info = parseLatestReleaseJson(body) ?: return UpdateCheckResult.UpToDate(currentVersion)
      if (isNewerVersion(info.tagName, currentVersion)) {
        UpdateCheckResult.UpdateAvailable(info)
      } else {
        UpdateCheckResult.UpToDate(currentVersion)
      }
    } catch (e: Exception) {
      UpdateCheckResult.Error(e.message ?: "Network error checking updates")
    } finally {
      conn?.disconnect()
    }
  }

  fun downloadApk(
    context: Context,
    info: ReleaseUpdateInfo,
    onProgress: (Int) -> Unit = {},
  ): File? {
    val urlStr = info.apkDownloadUrl ?: return null
    val updatesDir = File(context.filesDir, "updates").apply { mkdirs() }
    val dest = File(updatesDir, "QuickKeys-update.apk")
    val tmp = File(updatesDir, "QuickKeys-update.apk.part")

    var conn: HttpURLConnection? = null
    return try {
      var currentUrl = urlStr
      var redirects = 0
      while (true) {
        conn?.disconnect()
        conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
          instanceFollowRedirects = false
          connectTimeout = CONNECT_TIMEOUT_MS
          readTimeout = DOWNLOAD_TIMEOUT_MS
          setRequestProperty("User-Agent", "QuickKeys-Android")
        }
        val code = conn.responseCode
        if (code in setOf(301, 302, 303, 307, 308)) {
          val location = conn.getHeaderField("Location") ?: return null
          redirects++
          if (redirects > 5) return null
          currentUrl = URL(URL(currentUrl), location).toString()
          continue
        }
        if (code !in 200..299) return null
        break
      }
      val activeConn = conn ?: return null
      val total = activeConn.contentLengthLong.takeIf { it > 0L } ?: info.apkSizeBytes
      var downloaded = 0L
      var lastPct = -1

      activeConn.inputStream.use { input ->
        tmp.outputStream().use { output ->
          val buffer = ByteArray(16 * 1024)
          while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            downloaded += read
            if (total > 0L) {
              val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
              if (pct != lastPct) {
                lastPct = pct
                onProgress(pct)
              }
            }
          }
        }
      }
      // Verify file is non-empty, not truncated, and begins with valid ZIP/APK magic bytes (PK\x03\x04)
      val sizeOk = tmp.exists() && tmp.length() > 100_000L && (total <= 0L || tmp.length() == total)
      val headerOk = sizeOk && tmp.inputStream().use { s ->
        val h = ByteArray(4)
        s.read(h) == 4 && h[0] == 0x50.toByte() && h[1] == 0x4B.toByte() && h[2] == 0x03.toByte() && h[3] == 0x04.toByte()
      }
      if (headerOk) {
        if (dest.exists()) dest.delete()
        if (tmp.renameTo(dest)) dest else null
      } else {
        tmp.delete()
        null
      }
    } catch (_: Exception) {
      tmp.delete()
      null
    } finally {
      conn?.disconnect()
    }
  }

  fun canInstallPackages(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      context.packageManager.canRequestPackageInstalls()
    } else {
      true
    }

  fun openUnknownSourcesSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
      ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
    }
  }

  fun installApk(context: Context, apkFile: File): Boolean {
    if (!canInstallPackages(context)) {
      openUnknownSourcesSettings(context)
      return false
    }
    val uri = FileProvider.getUriForFile(
      context,
      "${context.packageName}.fileprovider",
      apkFile,
    )
    val intent = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    return true
  }
}
