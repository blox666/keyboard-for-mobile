package com.example.quickkeys.ime

import java.io.InputStream
import kotlin.math.ln

data class SuggestionBarItems(
  val left: String = "",
  val center: String = "",
  val right: String = "",
) {
  val isEmpty: Boolean get() = left.isEmpty() && center.isEmpty() && right.isEmpty()

  companion object {
    /**
     * Arranges ranked suggestions [best, second, third] so the most probable
     * word sits in the center slot, with the next two on the left and right.
     */
    fun fromRanked(ranked: List<String>): SuggestionBarItems = when (ranked.size) {
      0 -> SuggestionBarItems()
      1 -> SuggestionBarItems(center = ranked[0])
      2 -> SuggestionBarItems(left = ranked[1], center = ranked[0])
      else -> SuggestionBarItems(left = ranked[1], center = ranked[0], right = ranked[2])
    }
  }
}

class SuggestionEngine private constructor(
  private val words: Array<String>,
  private val freqs: LongArray,
  private val baseScores: DoubleArray,
  private val wordIndexByText: Map<String, Int>,
  private val bucketByFirstChar: Map<Char, IntArray>,
  private val bucketByTwoChars: Map<String, IntArray>,
  private val staticBigrams: Map<String, Map<String, Double>>,
  private val protectedShortcuts: Set<String>,
) {
  private val userWordCounts = HashMap<String, Int>()
  private val userBigrams = HashMap<String, HashMap<String, Int>>()
  private val userTrigrams = HashMap<String, HashMap<String, Int>>()
  private val userPhrases = HashMap<String, Int>()
  private val hiddenSuggestions = HashSet<String>()
  private val suppressedWords = HashSet<String>()

  val wordCount: Int get() = words.size
  val shortcutCount: Int get() = protectedShortcuts.size

  fun isHiddenSuggestion(item: String): Boolean {
    val clean = item.trim().lowercase()
    return clean.isNotEmpty() && synchronized(this) { clean in hiddenSuggestions }
  }

  /**
   * Removes a word or phrase from suggestions permanently until the user types it again in full.
   */
  fun hideSuggestion(item: String) {
    val clean = item.trim().lowercase()
    if (clean.isEmpty()) return
    synchronized(this) {
      hiddenSuggestions.add(clean)
      userWordCounts.remove(clean)
      userPhrases.remove(clean)
      userPhrases.keys.removeAll { it.endsWith(" $clean") }
      if (!clean.contains(' ')) {
        userBigrams.values.forEach { it.remove(clean) }
        userTrigrams.values.forEach { it.remove(clean) }
      }
    }
  }

  fun loadLearningData(data: UserLearningData) {
    synchronized(this) {
      data.wordCounts.forEach { (w, c) -> userWordCounts[w] = maxOf(userWordCounts[w] ?: 0, c) }
      data.bigrams.forEach { (prev, nextMap) ->
        val dest = userBigrams.getOrPut(prev) { HashMap() }
        nextMap.forEach { (n, c) -> dest[n] = maxOf(dest[n] ?: 0, c) }
      }
      data.trigrams.forEach { (key, nextMap) ->
        val dest = userTrigrams.getOrPut(key) { HashMap() }
        nextMap.forEach { (n, c) -> dest[n] = maxOf(dest[n] ?: 0, c) }
      }
      data.phrases.forEach { (p, c) -> userPhrases[p] = maxOf(userPhrases[p] ?: 0, c) }
      hiddenSuggestions.addAll(data.hiddenSuggestions.map { it.trim().lowercase() }.filter { it.isNotEmpty() })
    }
  }

  fun exportLearningData(): UserLearningData = synchronized(this) {
    UserLearningData(
      wordCounts = HashMap(userWordCounts),
      bigrams = userBigrams.mapValues { HashMap(it.value) },
      trigrams = userTrigrams.mapValues { HashMap(it.value) },
      phrases = HashMap(userPhrases),
      hiddenSuggestions = HashSet(hiddenSuggestions),
    )
  }

  fun clearLearningData() {
    synchronized(this) {
      userWordCounts.clear()
      userBigrams.clear()
      userTrigrams.clear()
      userPhrases.clear()
      hiddenSuggestions.clear()
    }
  }

  fun isProtectedShortcut(word: String): Boolean {
    val clean = normalizeToken(word)
    return clean.isNotEmpty() && clean in protectedShortcuts
  }

  fun loadSuppressedWords(words: Collection<String>) {
    synchronized(this) {
      suppressedWords.addAll(words.map { it.trim().lowercase() }.filter { it.isNotEmpty() })
    }
  }

  /**
   * Marks a word so autocorrect will never rewrite it again (e.g. when the user
   * hits Backspace after an autocorrection or picks the literal word).
   */
  fun suppressAutoCorrect(word: String) {
    val clean = normalizeToken(word)
    if (clean.isEmpty()) return
    synchronized(this) {
      suppressedWords.add(clean)
      userWordCounts[clean] = (userWordCounts[clean] ?: 0) + 2
    }
  }

  fun isAutoCorrectSuppressed(word: String): Boolean {
    val clean = normalizeToken(word)
    if (clean.isEmpty()) return false
    return synchronized(this) { clean in suppressedWords }
  }

  fun suggestForContext(
    textBeforeCursor: CharSequence?,
    forceCapitalize: Boolean = false,
  ): SuggestionBarItems {
    val raw = textBeforeCursor?.toString().orEmpty()
    val (prefix, prevWord, prevTwoWord) = parseFullContext(raw)
    val ranked = rankCandidates(
      prefix = prefix,
      prevWord = prevWord,
      prevTwoWord = prevTwoWord,
      limit = 3,
    )

    // If the typed prefix has no exact/prefix matches:
    // - If it's a known modern shortcut (e.g. "pple", "wut"), keep it verbatim in the center.
    // - Otherwise (likely a typo like "whot" or "teh"), show the literal word on the left
    //   and fuzzy typo corrections with the best match in the center slot.
    if (prefix.length >= 2 && ranked.isEmpty()) {
      if (isProtectedShortcut(prefix)) {
        return SuggestionBarItems(center = prefix)
      }
      if (!isAutoCorrectSuppressed(prefix)) {
        val corrections = findCorrections(prefix, prevWord, limit = 2)
        if (corrections.isNotEmpty()) {
          val formattedCorrections = corrections.map {
            applyCase(it, typedPrefix = prefix, forceCapitalize = forceCapitalize)
          }
          return SuggestionBarItems(
            left = prefix,
            center = formattedCorrections[0],
            right = formattedCorrections.getOrElse(1) { "" },
          )
        }
      }
    }

    val formatted = ranked.map { candidate ->
      applyCase(candidate, typedPrefix = prefix, forceCapitalize = forceCapitalize)
    }
    return SuggestionBarItems.fromRanked(formatted)
  }

  /**
   * Returns a case-preserved autocorrection for [typedWord] (e.g. "whot" -> "what",
   * "Whot" -> "What", "helo" -> "hello"), or null if the word should stay as typed.
   */
  fun findAutoCorrection(typedWord: String, prevWord: String? = null): String? {
    val clean = typedWord.lowercase()
    if (clean.length < 2 || clean.length > 24) return null
    if (!clean.all { isWordChar(it) }) return null
    if (clean in protectedShortcuts) return null
    if (isAutoCorrectSuppressed(clean)) return null
    // Do not rewrite deliberately capitalized mid-sentence proper nouns (e.g. "met Rohit", "in Kochi")
    if (!prevWord.isNullOrEmpty() && typedWord[0].isUpperCase() && typedWord.drop(1).any { it.isLowerCase() }) {
      return null
    }

    // If the user explicitly learned this word previously, don't rewrite it
    val userCount = synchronized(this) { userWordCounts[clean] ?: 0 }
    if (userCount > 0) return null

    val existingIndex = wordIndexByText[clean]
    if (existingIndex != null) {
      val existingFreq = freqs[existingIndex]
      // High-confidence dictionary words are never autocorrected
      if (existingFreq >= RARE_WORD_FREQ_THRESHOLD) return null
      // For very rare words (e.g. subtitle typos like "helo" freq 580),
      // only correct if a distance-1 neighbor is vastly more common (>= 50x)
      val best = findCorrections(clean, prevWord?.lowercase(), limit = 1).firstOrNull() ?: return null
      val bestFreq = wordIndexByText[best]?.let { freqs[it] } ?: return null
      if (bestFreq < existingFreq * RARE_CORRECTION_FREQ_RATIO) return null
      return applyCase(best, typedPrefix = typedWord, forceCapitalize = false)
    }

    val best = findCorrections(clean, prevWord?.lowercase(), limit = 1).firstOrNull() ?: return null
    return applyCase(best, typedPrefix = typedWord, forceCapitalize = false)
  }

  fun findCorrections(typedWord: String, prevWord: String? = null, limit: Int = 3): List<String> {
    val clean = typedWord.lowercase()
    if (clean.length < 2 || clean.length > 24) return emptyList()
    val cleanPrev = prevWord?.lowercase()?.takeIf { it.isNotEmpty() }
    val staticNext = cleanPrev?.let { staticBigrams[it] }
    val userNext = synchronized(this) {
      cleanPrev?.let { prev -> userBigrams[prev]?.toMap() }
    }

    // Map candidate word -> best edit adjustment (lower penalty = higher bonus)
    val candidates = HashMap<String, Double>()

    fun offer(word: String, editAdjustment: Double) {
      if (word == clean) return
      if (isHiddenSuggestion(word)) return
      val idx = wordIndexByText[word] ?: return
      if (freqs[idx] < MIN_CORRECTION_CANDIDATE_FREQ) return
      val existing = candidates[word]
      if (existing == null || editAdjustment > existing) {
        candidates[word] = editAdjustment
      }
    }

    // 1. Single-character deletion (handles extra letter: "helllo" -> "hello")
    if (clean.length >= 3) {
      for (i in clean.indices) {
        val candidate = clean.removeRange(i, i + 1)
        val isDuplicateLetter =
          (i > 0 && clean[i] == clean[i - 1]) || (i + 1 < clean.length && clean[i] == clean[i + 1])
        val bonus = if (isDuplicateLetter) 1.6 else 0.7
        offer(candidate, bonus)
      }
    }

    // 2. Adjacent transposition (handles "teh" -> "the", "wrold" -> "world", "recieve" -> "receive")
    for (i in 0 until clean.length - 1) {
      if (clean[i] == clean[i + 1]) continue
      val chars = clean.toCharArray()
      val tmp = chars[i]
      chars[i] = chars[i + 1]
      chars[i + 1] = tmp
      offer(String(chars), 1.8)
    }

    // 3. Single-character substitution (handles "whot" -> "what", "godo" -> "good")
    val chars = clean.toCharArray()
    for (i in chars.indices) {
      val original = chars[i]
      for (ch in 'a'..'z') {
        if (ch == original) continue
        chars[i] = ch
        val keyBonus = when {
          isAdjacentKey(original, ch) -> 1.9
          isVowel(original) && isVowel(ch) -> 1.35
          else -> 0.6
        }
        val firstCharPenalty = if (i == 0) -0.9 else 0.0
        offer(String(chars), keyBonus + firstCharPenalty)
      }
      chars[i] = original
    }

    // 4. Single-character insertion (handles missing letter: "helo" -> "hello", "wrld" -> "world")
    for (i in 0..clean.length) {
      val prefixPart = clean.substring(0, i)
      val suffixPart = clean.substring(i)
      for (ch in 'a'..'z') {
        val candidate = "$prefixPart$ch$suffixPart"
        val isDoubleInsert =
          (i > 0 && clean[i - 1] == ch) || (i < clean.length && clean[i] == ch)
        val bonus = if (isDoubleInsert) 2.5 else 0.9
        offer(candidate, bonus)
      }
      // Also allow missing apostrophe for contractions like "dont" -> "don't"
      if (i in 1 until clean.length) {
        offer("$prefixPart'$suffixPart", 1.7)
      }
    }

    if (candidates.isEmpty()) return emptyList()

    val scored = candidates.entries.map { (word, editBonus) ->
      val idx = wordIndexByText.getValue(word)
      var score = baseScores[idx] + editBonus
      staticNext?.get(word)?.let { score += it * 0.85 }
      userNext?.get(word)?.let { score += ln(it + 1.0) * 6.0 }
      val userCount = synchronized(this) { userWordCounts[word] ?: 0 }
      if (userCount > 0) score += ln(userCount + 1.0) * 2.0
      word to score
    }

    return scored
      .sortedByDescending { it.second }
      .take(limit)
      .map { it.first }
  }

  fun suggestRanked(
    prefix: String,
    prevWord: String? = null,
    limit: Int = 3,
    prevTwoWord: String? = null,
  ): List<String> = rankCandidates(
    prefix = prefix.lowercase(),
    prevWord = prevWord?.lowercase(),
    prevTwoWord = prevTwoWord?.lowercase(),
    limit = limit,
  )

  fun recordWord(word: String, prevWord: String? = null, prevTwoWord: String? = null) {
    val clean = normalizeToken(word)
    if (clean.length < 2 || clean.length > 24) return
    synchronized(this) {
      // Typing the word again in full un-hides it so it can be suggested again
      hiddenSuggestions.remove(clean)
      userWordCounts[clean] = (userWordCounts[clean] ?: 0) + 1
      val cleanPrev = prevWord?.let(::normalizeToken)
      if (!cleanPrev.isNullOrEmpty() && cleanPrev != clean) {
        val nextMap = userBigrams.getOrPut(cleanPrev) { HashMap() }
        nextMap[clean] = (nextMap[clean] ?: 0) + 1

        val cleanPrev2 = prevTwoWord?.let(::normalizeToken)
        if (!cleanPrev2.isNullOrEmpty()) {
          val trigramKey = "$cleanPrev2 $cleanPrev"
          val triMap = userTrigrams.getOrPut(trigramKey) { HashMap() }
          triMap[clean] = (triMap[clean] ?: 0) + 1
        }
      }
    }
  }

  /**
   * Studies a completed phrase/sentence (2..8 words) so frequently repeated sentences
   * surface their next words and full completions in the suggestion bar.
   */
  fun recordSentence(rawSentence: String) {
    val tokens = rawSentence
      .split(Regex("\\s+"))
      .map(::normalizeToken)
      .filter { it.length in 1..24 }
    if (tokens.size < 2) return

    val capped = tokens.takeLast(8)
    val phrase = capped.joinToString(" ")
    synchronized(this) {
      hiddenSuggestions.remove(phrase)
      userPhrases[phrase] = (userPhrases[phrase] ?: 0) + 1
      for (i in capped.indices) {
        val w = capped[i]
        if (w.length >= 2) {
          hiddenSuggestions.remove(w)
          userWordCounts[w] = (userWordCounts[w] ?: 0) + 1
        }
        if (i >= 1 && capped[i - 1] != w) {
          val prev = capped[i - 1]
          userBigrams.getOrPut(prev) { HashMap() }[w] =
            (userBigrams[prev]?.get(w) ?: 0) + 1
        }
        if (i >= 2) {
          val key = "${capped[i - 2]} ${capped[i - 1]}"
          userTrigrams.getOrPut(key) { HashMap() }[w] =
            (userTrigrams[key]?.get(w) ?: 0) + 1
        }
      }
    }
  }

  private fun rankCandidates(
    prefix: String,
    prevWord: String?,
    prevTwoWord: String? = null,
    limit: Int,
  ): List<String> {
    val cleanPrefix = prefix.lowercase()
    val cleanPrev = prevWord?.lowercase()?.takeIf { it.isNotEmpty() }
    val cleanPrev2 = prevTwoWord?.lowercase()?.takeIf { it.isNotEmpty() }
    val trigramKey = if (cleanPrev != null && cleanPrev2 != null) "$cleanPrev2 $cleanPrev" else null

    val staticNext = cleanPrev?.let { staticBigrams[it] }
    val userNext: Map<String, Int>?
    val userTriNext: Map<String, Int>?
    val phraseContinuations: List<Pair<String, Double>>
    val hiddenSnapshot: Set<String>
    synchronized(this) {
      userNext = cleanPrev?.let { prev -> userBigrams[prev]?.toMap() }
      userTriNext = trigramKey?.let { key -> userTrigrams[key]?.toMap() }
      phraseContinuations = if (cleanPrefix.isEmpty() && cleanPrev != null) {
        findPhraseContinuationsLocked(cleanPrev2, cleanPrev)
      } else {
        emptyList()
      }
      hiddenSnapshot = HashSet(hiddenSuggestions)
    }

    if (cleanPrefix.isEmpty()) {
      val candidates = HashMap<String, Double>()
      staticNext?.forEach { (w, weight) ->
        if (w !in hiddenSnapshot) candidates[w] = (candidates[w] ?: baseScoreOf(w)) + weight
      }
      userNext?.forEach { (w, count) ->
        if (w !in hiddenSnapshot) {
          val boost = ln(count + 1.0) * 7.5
          candidates[w] = (candidates[w] ?: baseScoreOf(w)) + boost
        }
      }
      userTriNext?.forEach { (w, count) ->
        if (w !in hiddenSnapshot) {
          val boost = ln(count + 1.0) * 10.5
          candidates[w] = (candidates[w] ?: baseScoreOf(w)) + boost
        }
      }
      // Surface frequently used multi-word sentence completions (2+ uses)
      phraseContinuations.forEach { (continuation, score) ->
        if (continuation !in hiddenSnapshot) {
          candidates[continuation] = maxOf(candidates[continuation] ?: 0.0, score)
        }
      }
      if (candidates.size < limit) {
        DEFAULT_STARTERS.forEachIndexed { index, word ->
          if (word.lowercase() !in hiddenSnapshot) {
            candidates.putIfAbsent(word, 12.0 - index * 0.5)
          }
        }
      }
      return candidates.entries
        .sortedByDescending { it.value }
        .take(limit)
        .map { it.key }
    }

    val candidateIndices = LinkedHashSet<Int>()
    val firstChar = cleanPrefix[0]
    if (cleanPrefix.length >= 2) {
      bucketByTwoChars[cleanPrefix.substring(0, 2)]?.let { bucket ->
        for (idx in bucket) {
          if (words[idx].startsWith(cleanPrefix)) {
            candidateIndices.add(idx)
          }
        }
      }
    } else {
      bucketByFirstChar[firstChar]?.let { bucket ->
        val cap = minOf(bucket.size, SINGLE_CHAR_SCAN_LIMIT)
        for (i in 0 until cap) {
          candidateIndices.add(bucket[i])
        }
      }
    }

    // Ensure bigram/trigram-boosted matches for the current prefix are always considered
    staticNext?.keys?.forEach { w ->
      if (w.startsWith(cleanPrefix)) {
        wordIndexByText[w]?.let { candidateIndices.add(it) }
      }
    }
    userNext?.keys?.forEach { w ->
      if (w.startsWith(cleanPrefix)) {
        wordIndexByText[w]?.let { candidateIndices.add(it) }
      }
    }
    userTriNext?.keys?.forEach { w ->
      if (w.startsWith(cleanPrefix)) {
        wordIndexByText[w]?.let { candidateIndices.add(it) }
      }
    }

    val scored = ArrayList<Pair<String, Double>>(candidateIndices.size + 4)
    val seen = HashSet<String>(candidateIndices.size + 4)

    for (idx in candidateIndices) {
      val word = words[idx]
      if (word in hiddenSnapshot || !seen.add(word)) continue
      var score = baseScores[idx]
      if (word == cleanPrefix) {
        score += EXACT_MATCH_BONUS
      }
      staticNext?.get(word)?.let { score += it }
      userNext?.get(word)?.let { score += ln(it + 1.0) * 7.5 }
      userTriNext?.get(word)?.let { score += ln(it + 1.0) * 10.5 }
      val userCount = synchronized(this) { userWordCounts[word] ?: 0 }
      if (userCount > 0) {
        score += ln(userCount + 1.0) * 3.8
      }
      scored.add(word to score)
    }

    // Include user-typed custom words (e.g. "bumberpack") not present in the base dictionary
    val extraUserWords = synchronized(this) {
      userWordCounts.entries
        .filter { it.key.startsWith(cleanPrefix) && it.key !in seen && it.key !in hiddenSnapshot }
        .map { it.key to it.value }
    }
    for ((word, count) in extraUserWords) {
      var score = 11.5 + ln(count + 1.0) * 4.2
      if (word == cleanPrefix) score += EXACT_MATCH_BONUS
      userNext?.get(word)?.let { score += ln(it + 1.0) * 7.5 }
      userTriNext?.get(word)?.let { score += ln(it + 1.0) * 10.5 }
      scored.add(word to score)
      seen.add(word)
    }

    return scored
      .sortedByDescending { it.second }
      .take(limit)
      .map { it.first }
  }

  private fun findPhraseContinuationsLocked(
    prevTwoWord: String?,
    prevWord: String,
  ): List<Pair<String, Double>> {
    val lead2 = if (prevTwoWord != null) "$prevTwoWord $prevWord " else null
    val lead1 = "$prevWord "
    val out = ArrayList<Pair<String, Double>>()

    for ((phrase, count) in userPhrases) {
      if (count < 2) continue
      val rest = when {
        lead2 != null && phrase.startsWith(lead2) -> phrase.removePrefix(lead2)
        phrase.startsWith(lead1) -> phrase.removePrefix(lead1)
        else -> continue
      }
      val restWords = rest.split(" ").filter { it.isNotEmpty() }
      if (restWords.size !in 2..4) continue
      if (rest in hiddenSuggestions) continue
      val score = 16.0 + ln(count + 1.0) * 8.5 + if (lead2 != null && phrase.startsWith(lead2)) 3.5 else 0.0
      out.add(rest to score)
    }
    return out
  }

  private fun baseScoreOf(word: String): Double =
    wordIndexByText[word]?.let { baseScores[it] } ?: 8.0

  private fun applyCase(word: String, typedPrefix: String, forceCapitalize: Boolean): String {
    if (word == "i") return "I"
    if (word.startsWith("i'")) return "I" + word.substring(1)
    return when {
      typedPrefix.length >= 2 && typedPrefix.all { it.isUpperCase() } -> word.uppercase()
      typedPrefix.isNotEmpty() && typedPrefix[0].isUpperCase() -> word.replaceFirstChar { it.uppercase() }
      typedPrefix.isEmpty() && forceCapitalize -> word.replaceFirstChar { it.uppercase() }
      else -> word
    }
  }

  companion object {
    private const val SINGLE_CHAR_SCAN_LIMIT = 240
    private const val EXACT_MATCH_BONUS = 0.85
    private const val RARE_WORD_FREQ_THRESHOLD = 700L
    private const val RARE_CORRECTION_FREQ_RATIO = 250L
    private const val MIN_CORRECTION_CANDIDATE_FREQ = 500L
    private val DEFAULT_STARTERS = listOf("I", "the", "hello", "hi", "thanks")

    private val QWERTY_NEIGHBORS: Map<Char, String> = mapOf(
      'q' to "wa",
      'w' to "qes",
      'e' to "wrds",
      'r' to "etdf",
      't' to "ryfg",
      'y' to "tugh",
      'u' to "yihj",
      'i' to "uojk",
      'o' to "ipkl",
      'p' to "ol",
      'a' to "qwsz",
      's' to "awedxz",
      'd' to "serfcx",
      'f' to "drtgvc",
      'g' to "ftyhbv",
      'h' to "gyujnb",
      'j' to "huikmn",
      'k' to "jiolm",
      'l' to "kop",
      'z' to "asx",
      'x' to "zsdc",
      'c' to "xdfv",
      'v' to "cfgb",
      'b' to "vghn",
      'n' to "bhjm",
      'm' to "njk",
    )

    private fun isAdjacentKey(a: Char, b: Char): Boolean =
      QWERTY_NEIGHBORS[a]?.contains(b) == true

    private fun isVowel(ch: Char): Boolean =
      ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u'

    fun parseContext(textBeforeCursor: String): Pair<String, String?> {
      val (prefix, prevWord, _) = parseFullContext(textBeforeCursor)
      return prefix to prevWord
    }

    fun parseFullContext(textBeforeCursor: String): Triple<String, String?, String?> {
      if (textBeforeCursor.isEmpty()) return Triple("", null, null)

      val end = textBeforeCursor.length
      var start = end
      while (start > 0 && isWordChar(textBeforeCursor[start - 1])) {
        start--
      }
      val prefix = textBeforeCursor.substring(start, end)

      var prevEnd = start
      while (prevEnd > 0 && textBeforeCursor[prevEnd - 1].isWhitespace()) {
        prevEnd--
      }
      if (prevEnd > 0 && isSentenceBoundary(textBeforeCursor[prevEnd - 1])) {
        return Triple(prefix, null, null)
      }
      var prevStart = prevEnd
      while (prevStart > 0 && isWordChar(textBeforeCursor[prevStart - 1])) {
        prevStart--
      }
      val prevWord = if (prevStart < prevEnd) {
        textBeforeCursor.substring(prevStart, prevEnd).lowercase()
      } else {
        null
      }

      var prev2End = prevStart
      while (prev2End > 0 && textBeforeCursor[prev2End - 1].isWhitespace()) {
        prev2End--
      }
      val prevTwoWord = if (prevWord != null && prev2End > 0 && !isSentenceBoundary(textBeforeCursor[prev2End - 1])) {
        var prev2Start = prev2End
        while (prev2Start > 0 && isWordChar(textBeforeCursor[prev2Start - 1])) {
          prev2Start--
        }
        if (prev2Start < prev2End) {
          textBeforeCursor.substring(prev2Start, prev2End).lowercase()
        } else {
          null
        }
      } else {
        null
      }

      return Triple(prefix, prevWord, prevTwoWord)
    }

    fun isWordChar(ch: Char): Boolean = ch.isLetter() || ch == '\''

    private fun isSentenceBoundary(ch: Char): Boolean =
      ch == '.' || ch == '!' || ch == '?' || ch == '\n'

    private fun normalizeToken(raw: String): String =
      raw.trim().lowercase().trim { !isWordChar(it) }

    fun fromStreams(
      wordsStream: InputStream,
      bigramsStream: InputStream? = null,
      shortcutsStream: InputStream? = null,
    ): SuggestionEngine {
      val entries = ArrayList<Pair<String, Long>>(30500)
      wordsStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
          val tab = line.indexOf('\t')
          if (tab <= 0) continue
          val word = line.substring(0, tab).trim().lowercase()
          val freq = line.substring(tab + 1).trim().toLongOrNull() ?: continue
          if (word.isNotEmpty() && freq > 0) {
            entries.add(word to freq)
          }
        }
      }
      entries.sortByDescending { it.second }

      val bigrams = HashMap<String, HashMap<String, Double>>()
      bigramsStream?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
        for (line in lines) {
          val trimmed = line.trim()
          if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
          val parts = trimmed.split('\t')
          if (parts.size < 3) continue
          val prev = parts[0].lowercase()
          val next = parts[1].lowercase()
          val weight = parts[2].toDoubleOrNull() ?: continue
          bigrams.getOrPut(prev) { HashMap() }[next] = weight
        }
      }

      val shortcuts = HashSet<String>()
      shortcutsStream?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
        for (line in lines) {
          val trimmed = line.trim().lowercase()
          if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
          shortcuts.add(trimmed)
        }
      }

      return fromEntries(entries, bigrams, shortcuts)
    }

    fun fromEntries(
      entries: List<Pair<String, Long>>,
      bigrams: Map<String, Map<String, Double>> = emptyMap(),
      protectedShortcuts: Set<String> = emptySet(),
    ): SuggestionEngine {
      val sorted = entries.sortedByDescending { it.second }
      val words = Array(sorted.size) { sorted[it].first }
      val freqs = LongArray(sorted.size) { sorted[it].second }
      val scores = DoubleArray(sorted.size) { ln(sorted[it].second.toDouble() + 1.0) }
      val indexMap = HashMap<String, Int>(sorted.size)
      val firstCharLists = HashMap<Char, ArrayList<Int>>()
      val twoCharLists = HashMap<String, ArrayList<Int>>()

      for (i in sorted.indices) {
        val w = words[i]
        indexMap.putIfAbsent(w, i)
        firstCharLists.getOrPut(w[0]) { ArrayList() }.add(i)
        if (w.length >= 2) {
          twoCharLists.getOrPut(w.substring(0, 2)) { ArrayList() }.add(i)
        }
      }

      return SuggestionEngine(
        words = words,
        freqs = freqs,
        baseScores = scores,
        wordIndexByText = indexMap,
        bucketByFirstChar = firstCharLists.mapValues { it.value.toIntArray() },
        bucketByTwoChars = twoCharLists.mapValues { it.value.toIntArray() },
        staticBigrams = bigrams,
        protectedShortcuts = protectedShortcuts,
      )
    }
  }
}
