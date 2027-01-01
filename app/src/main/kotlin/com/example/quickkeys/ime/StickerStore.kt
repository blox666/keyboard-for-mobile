package com.example.quickkeys.ime

import java.io.File
import java.io.InputStream
import java.util.UUID

data class StickerEntry(
  val id: String,
  val fileName: String,
  val mimeType: String,
  val addedAtMs: Long,
)

/**
 * On-device sticker library storing original image/GIF/WebP files in
 * `filesDir/stickers/` with a lightweight TSV index so animated and transparent
 * stickers stay lossless across restarts and are shared via FileProvider.
 */
object StickerStore {
  const val STICKERS_DIR = "stickers"
  const val AUTHORITY_SUFFIX = ".fileprovider"
  const val PREF_STICKERS_NONCE = "stickers_nonce"
  const val PREF_STICKERS_REOPEN_AT = "stickers_reopen_at"
  const val MAX_STICKERS = 100
  const val MAX_STICKER_BYTES = 12L * 1024L * 1024L // 12 MB safety cap
  private const val INDEX_FILE = "index.tsv"

  fun dirFor(filesDir: File): File = File(filesDir, STICKERS_DIR)

  fun fileFor(filesDir: File, entry: StickerEntry): File = File(dirFor(filesDir), entry.fileName)

  fun list(filesDir: File): List<StickerEntry> {
    val dir = dirFor(filesDir)
    val indexFile = File(dir, INDEX_FILE)
    if (!indexFile.exists()) return emptyList()
    return try {
      indexFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
        lines.mapNotNull { line ->
          if (line.isBlank()) return@mapNotNull null
          val parts = line.split('\t')
          if (parts.size < 4) return@mapNotNull null
          val id = parts[0].trim()
          val fileName = parts[1].trim()
          val mime = parts[2].trim()
          val addedAt = parts[3].trim().toLongOrNull() ?: 0L
          if (id.isEmpty() || fileName.isEmpty() || mime.isEmpty()) return@mapNotNull null
          if (!File(dir, fileName).exists()) return@mapNotNull null
          StickerEntry(id = id, fileName = fileName, mimeType = mime, addedAtMs = addedAt)
        }.sortedByDescending { it.addedAtMs }.toList()
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun addFromStream(
    filesDir: File,
    input: InputStream,
    rawMimeType: String?,
    nowMs: Long = System.currentTimeMillis(),
  ): StickerEntry? {
    val existing = list(filesDir)
    if (existing.size >= MAX_STICKERS) return null

    val mime = normalizeMimeType(rawMimeType)
    val ext = extensionForMime(mime)
    val id = UUID.randomUUID().toString().replace("-", "").take(12)
    val fileName = "sticker_$id.$ext"
    val dir = dirFor(filesDir)
    dir.mkdirs()
    val dest = File(dir, fileName)
    val tmp = File(dir, "$fileName.tmp")

    return try {
      var totalBytes = 0L
      val buffer = ByteArray(8192)
      tmp.outputStream().use { out ->
        while (true) {
          val read = input.read(buffer)
          if (read <= 0) break
          totalBytes += read
          if (totalBytes > MAX_STICKER_BYTES) {
            tmp.delete()
            return null
          }
          out.write(buffer, 0, read)
        }
      }
      if (totalBytes == 0L) {
        tmp.delete()
        return null
      }
      if (!tmp.renameTo(dest)) {
        dest.writeBytes(tmp.readBytes())
        tmp.delete()
      }
      val entry = StickerEntry(id = id, fileName = fileName, mimeType = mime, addedAtMs = nowMs)
      saveIndex(dir, listOf(entry) + existing)
      entry
    } catch (_: Exception) {
      tmp.delete()
      dest.delete()
      null
    }
  }

  fun delete(filesDir: File, id: String): Boolean {
    val dir = dirFor(filesDir)
    val existing = list(filesDir)
    val target = existing.firstOrNull { it.id == id } ?: return false
    File(dir, target.fileName).delete()
    saveIndex(dir, existing.filterNot { it.id == id })
    return true
  }

  fun normalizeMimeType(rawMime: String?): String {
    val clean = rawMime?.trim()?.lowercase().orEmpty()
    return when {
      clean == "image/webp" || clean == "image/png" || clean == "image/gif" || clean == "image/jpeg" -> clean
      clean == "image/jpg" -> "image/jpeg"
      clean.startsWith("image/") -> clean
      else -> "image/png"
    }
  }

  fun extensionForMime(mimeType: String): String = when (mimeType.lowercase()) {
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/jpeg" -> "jpg"
    else -> "png"
  }

  /**
   * Returns true if the target editor accepts [stickerMime] via commitContent().
   */
  fun mimeMatches(acceptedMimeTypes: Array<String>, stickerMime: String): Boolean {
    if (acceptedMimeTypes.isEmpty()) return false
    val target = stickerMime.lowercase()
    val targetType = target.substringBefore('/')
    return acceptedMimeTypes.any { raw ->
      val pattern = raw.trim().lowercase()
      pattern == "*/*" ||
        pattern == target ||
        (pattern.endsWith("/*") && pattern.substringBefore('/') == targetType)
    }
  }

  private fun saveIndex(dir: File, entries: List<StickerEntry>) {
    try {
      dir.mkdirs()
      val indexFile = File(dir, INDEX_FILE)
      val tmp = File(dir, "$INDEX_FILE.tmp")
      tmp.bufferedWriter(Charsets.UTF_8).use { out ->
        entries
          .sortedByDescending { it.addedAtMs }
          .take(MAX_STICKERS)
          .forEach { e ->
            out.write("${e.id}\t${e.fileName}\t${e.mimeType}\t${e.addedAtMs}\n")
          }
      }
      if (!tmp.renameTo(indexFile)) {
        indexFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
        tmp.delete()
      }
    } catch (_: Exception) {
      // Never crash keyboard if index write fails
    }
  }
}
