package com.example.quickkeys.ime

import java.io.File

data class ClipboardEntry(
  val text: String,
  val pinned: Boolean = false,
  val copiedAtMs: Long = 0L,
  val pinnedAtMs: Long = 0L,
)

data class ClipboardSnapshot(
  val latestCopiedText: String?,
  val entries: List<ClipboardEntry>,
)

/**
 * Pure-Kotlin, thread-safe clipboard history storing the latest [maxUnpinned]
 * copied/cut items plus pinned items. Pinning, unpinning, or clearing never
 * alters [latestCopiedText] so pressing Paste always inserts the latest clip.
 */
class ClipboardHistory(
  private val maxUnpinned: Int = MAX_UNPINNED,
  private val maxPinned: Int = MAX_PINNED,
  private val maxItemChars: Int = MAX_ITEM_CHARS,
) {
  private val items = ArrayList<ClipboardEntry>()
  private var latestText: String? = null

  @Synchronized
  fun latestCopiedText(): String? = latestText

  @Synchronized
  fun addClip(rawText: String, timestampMs: Long = System.currentTimeMillis()): Boolean {
    if (rawText.isBlank()) return false
    val text = if (rawText.length > maxItemChars) rawText.substring(0, maxItemChars) else rawText
    latestText = text

    val existingIndex = items.indexOfFirst { it.text == text }
    if (existingIndex >= 0) {
      val existing = items[existingIndex]
      items[existingIndex] = existing.copy(copiedAtMs = timestampMs)
      trimUnpinnedLocked()
      return true
    }

    items.add(ClipboardEntry(text = text, pinned = false, copiedAtMs = timestampMs, pinnedAtMs = 0L))
    trimUnpinnedLocked()
    return true
  }

  /**
   * Toggles the pinned state of [text]. Intentionally does NOT change [latestText]
   * so pressing Paste continues to paste the most recently copied or cut text.
   */
  @Synchronized
  fun togglePin(text: String, nowMs: Long = System.currentTimeMillis()): Boolean {
    val idx = items.indexOfFirst { it.text == text }
    if (idx < 0) return false
    val current = items[idx]
    if (!current.pinned) {
      items[idx] = current.copy(pinned = true, pinnedAtMs = nowMs)
      trimPinnedLocked()
    } else {
      items[idx] = current.copy(pinned = false, pinnedAtMs = 0L)
      trimUnpinnedLocked()
    }
    return true
  }

  @Synchronized
  fun remove(text: String): Boolean = items.removeAll { it.text == text }

  @Synchronized
  fun clearUnpinned(): Int {
    val before = items.size
    items.removeAll { !it.pinned }
    return before - items.size
  }

  @Synchronized
  fun pinnedItems(): List<ClipboardEntry> =
    items
      .filter { it.pinned }
      .sortedWith(compareByDescending<ClipboardEntry> { it.pinnedAtMs }.thenByDescending { it.copiedAtMs })

  @Synchronized
  fun recentItems(): List<ClipboardEntry> =
    items
      .filter { !it.pinned }
      .sortedByDescending { it.copiedAtMs }
      .take(maxUnpinned)

  @Synchronized
  fun snapshot(): ClipboardSnapshot = ClipboardSnapshot(
    latestCopiedText = latestText,
    entries = ArrayList(items),
  )

  @Synchronized
  fun replaceWith(snapshot: ClipboardSnapshot) {
    items.clear()
    items.addAll(snapshot.entries)
    latestText = snapshot.latestCopiedText
    trimPinnedLocked()
    trimUnpinnedLocked()
  }

  private fun trimUnpinnedLocked() {
    val unpinned = items.filter { !it.pinned }.sortedByDescending { it.copiedAtMs }
    if (unpinned.size <= maxUnpinned) return
    val drop = unpinned.drop(maxUnpinned).mapTo(HashSet()) { it.text }
    items.removeAll { !it.pinned && it.text in drop }
  }

  private fun trimPinnedLocked() {
    val pinned = items
      .filter { it.pinned }
      .sortedWith(compareByDescending<ClipboardEntry> { it.pinnedAtMs }.thenByDescending { it.copiedAtMs })
    if (pinned.size <= maxPinned) return
    val drop = pinned.drop(maxPinned).mapTo(HashSet()) { it.text }
    items.removeAll { it.pinned && it.text in drop }
  }

  companion object {
    const val MAX_UNPINNED = 10
    const val MAX_PINNED = 20
    const val MAX_ITEM_CHARS = 2000
  }
}

/**
 * Zero-dependency, atomic on-device TSV persistence for clipboard history.
 * Multi-line clips, tabs, carriage returns, and backslashes round-trip losslessly.
 */
object ClipboardHistoryStore {
  private const val FILE_NAME = "quickkeys_clipboard.tsv"

  fun fileFor(filesDir: File): File = File(filesDir, FILE_NAME)

  fun load(file: File): ClipboardSnapshot {
    if (!file.exists()) return ClipboardSnapshot(latestCopiedText = null, entries = emptyList())
    var latest: String? = null
    val entries = ArrayList<ClipboardEntry>()
    return try {
      file.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
          if (line.isBlank()) continue
          val parts = line.split('\t')
          when (parts[0]) {
            "L" -> if (parts.size >= 2) {
              latest = unescape(parts[1]).ifBlank { null }
            }
            "C" -> if (parts.size >= 5) {
              val pinned = parts[1] == "1"
              val copiedAt = parts[2].toLongOrNull() ?: 0L
              val pinnedAt = parts[3].toLongOrNull() ?: 0L
              val text = unescape(parts[4])
              if (text.isNotBlank()) {
                entries.add(ClipboardEntry(text = text, pinned = pinned, copiedAtMs = copiedAt, pinnedAtMs = pinnedAt))
              }
            }
          }
        }
      }
      ClipboardSnapshot(latestCopiedText = latest, entries = entries)
    } catch (_: Exception) {
      ClipboardSnapshot(latestCopiedText = null, entries = emptyList())
    }
  }

  fun save(file: File, snapshot: ClipboardSnapshot) {
    try {
      file.parentFile?.mkdirs()
      val tmp = File(file.parentFile, "${file.name}.tmp")
      tmp.bufferedWriter(Charsets.UTF_8).use { out ->
        snapshot.latestCopiedText?.takeIf { it.isNotBlank() }?.let { latest ->
          out.write("L\t${escape(latest)}\n")
        }
        snapshot.entries.forEach { entry ->
          val pinFlag = if (entry.pinned) "1" else "0"
          out.write("C\t$pinFlag\t${entry.copiedAtMs}\t${entry.pinnedAtMs}\t${escape(entry.text)}\n")
        }
      }
      if (!tmp.renameTo(file)) {
        file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
        tmp.delete()
      }
    } catch (_: Exception) {
      // Never crash the keyboard if storage write fails
    }
  }

  private fun escape(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
      when (ch) {
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> append(ch)
      }
    }
  }

  private fun unescape(encoded: String): String = buildString(encoded.length) {
    var i = 0
    while (i < encoded.length) {
      val ch = encoded[i]
      if (ch == '\\' && i + 1 < encoded.length) {
        when (encoded[i + 1]) {
          '\\' -> append('\\')
          'n' -> append('\n')
          'r' -> append('\r')
          't' -> append('\t')
          else -> {
            append(ch)
            append(encoded[i + 1])
          }
        }
        i += 2
      } else {
        append(ch)
        i++
      }
    }
  }
}
