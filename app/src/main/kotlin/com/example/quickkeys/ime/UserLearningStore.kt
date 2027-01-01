package com.example.quickkeys.ime

import java.io.File

data class UserLearningData(
  val wordCounts: Map<String, Int> = emptyMap(),
  val bigrams: Map<String, Map<String, Int>> = emptyMap(),
  val trigrams: Map<String, Map<String, Int>> = emptyMap(),
  val phrases: Map<String, Int> = emptyMap(),
  val hiddenSuggestions: Set<String> = emptySet(),
) {
  val isEmpty: Boolean
    get() = wordCounts.isEmpty() && bigrams.isEmpty() && trigrams.isEmpty() && phrases.isEmpty() && hiddenSuggestions.isEmpty()
}

/**
 * Lightweight, zero-dependency, atomic file store for the user's learned words,
 * bigrams, trigrams, and frequent sentences/phrases. Stored 100% on-device.
 */
object UserLearningStore {
  private const val FILE_NAME = "quickkeys_user_learning.tsv"
  private const val MAX_WORDS = 5000
  private const val MAX_BIGRAMS = 8000
  private const val MAX_TRIGRAMS = 4000
  private const val MAX_PHRASES = 600
  private const val MAX_HIDDEN = 2000

  fun fileFor(filesDir: File): File = File(filesDir, FILE_NAME)

  fun load(file: File): UserLearningData {
    if (!file.exists()) return UserLearningData()
    val words = HashMap<String, Int>()
    val bigrams = HashMap<String, HashMap<String, Int>>()
    val trigrams = HashMap<String, HashMap<String, Int>>()
    val phrases = HashMap<String, Int>()
    val hidden = HashSet<String>()

    return try {
      file.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
          if (line.isBlank()) continue
          val parts = line.split('\t')
          when (parts[0]) {
            "W" -> if (parts.size >= 3) {
              val word = parts[1].lowercase()
              val count = parts[2].toIntOrNull() ?: continue
              if (word.isNotEmpty() && count > 0) words[word] = count
            }
            "B" -> if (parts.size >= 4) {
              val prev = parts[1].lowercase()
              val next = parts[2].lowercase()
              val count = parts[3].toIntOrNull() ?: continue
              if (prev.isNotEmpty() && next.isNotEmpty() && count > 0) {
                bigrams.getOrPut(prev) { HashMap() }[next] = count
              }
            }
            "T" -> if (parts.size >= 4) {
              val key = parts[1].lowercase()
              val next = parts[2].lowercase()
              val count = parts[3].toIntOrNull() ?: continue
              if (key.isNotEmpty() && next.isNotEmpty() && count > 0) {
                trigrams.getOrPut(key) { HashMap() }[next] = count
              }
            }
            "P" -> if (parts.size >= 3) {
              val phrase = parts[1].lowercase()
              val count = parts[2].toIntOrNull() ?: continue
              if (phrase.isNotEmpty() && count > 0) phrases[phrase] = count
            }
            "H" -> if (parts.size >= 2) {
              val item = parts[1].lowercase().trim()
              if (item.isNotEmpty()) hidden.add(item)
            }
          }
        }
      }
      UserLearningData(words, bigrams, trigrams, phrases, hidden)
    } catch (_: Exception) {
      UserLearningData()
    }
  }

  fun save(file: File, data: UserLearningData) {
    try {
      file.parentFile?.mkdirs()
      val tmp = File(file.parentFile, "${file.name}.tmp")
      tmp.bufferedWriter(Charsets.UTF_8).use { out ->
        data.wordCounts.entries
          .sortedByDescending { it.value }
          .take(MAX_WORDS)
          .forEach { (w, c) -> out.write("W\t$w\t$c\n") }

        val flatBigrams = ArrayList<Triple<String, String, Int>>()
        data.bigrams.forEach { (prev, nextMap) ->
          nextMap.forEach { (next, count) ->
            flatBigrams.add(Triple(prev, next, count))
          }
        }
        flatBigrams
          .sortedByDescending { it.third }
          .take(MAX_BIGRAMS)
          .forEach { (p, n, c) -> out.write("B\t$p\t$n\t$c\n") }

        val flatTrigrams = ArrayList<Triple<String, String, Int>>()
        data.trigrams.forEach { (key, nextMap) ->
          nextMap.forEach { (next, count) ->
            flatTrigrams.add(Triple(key, next, count))
          }
        }
        flatTrigrams
          .sortedByDescending { it.third }
          .take(MAX_TRIGRAMS)
          .forEach { (k, n, c) -> out.write("T\t$k\t$n\t$c\n") }

        data.phrases.entries
          .sortedByDescending { it.value }
          .take(MAX_PHRASES)
          .forEach { (p, c) -> out.write("P\t$p\t$c\n") }

        data.hiddenSuggestions
          .sorted()
          .take(MAX_HIDDEN)
          .forEach { h -> out.write("H\t$h\n") }
      }
      if (!tmp.renameTo(file)) {
        file.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
        tmp.delete()
      }
    } catch (_: Exception) {
      // Never crash the keyboard if storage write fails
    }
  }

  fun clear(file: File) {
    try {
      if (file.exists()) file.delete()
    } catch (_: Exception) {
      // Ignore
    }
  }
}
