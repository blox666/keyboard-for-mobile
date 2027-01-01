package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SuggestionEngineTest {

  private fun loadAssetEngine(): SuggestionEngine {
    val wordsFile = listOf(
      File("src/main/assets/en_words.txt"),
      File("app/src/main/assets/en_words.txt"),
    ).first { it.exists() }
    val bigramsFile = listOf(
      File("src/main/assets/en_bigrams.txt"),
      File("app/src/main/assets/en_bigrams.txt"),
    ).first { it.exists() }
    val shortcutsFile = listOf(
      File("src/main/assets/slang_shortcuts.txt"),
      File("app/src/main/assets/slang_shortcuts.txt"),
    ).first { it.exists() }
    return SuggestionEngine.fromStreams(
      wordsFile.inputStream(),
      bigramsFile.inputStream(),
      shortcutsFile.inputStream(),
    )
  }

  @Test
  fun dictionaryLoadsLargeVocabulary() {
    val engine = loadAssetEngine()
    assertTrue("Expected at least 20,000 words, got ${engine.wordCount}", engine.wordCount >= 20000)
  }

  @Test
  fun prefixWo_suggestsCommonWoWordsWithBestInCenter() {
    val engine = loadAssetEngine()
    val items = engine.suggestForContext("wo")
    val all = listOf(items.left, items.center, items.right)
    assertTrue("All 3 slots should be filled for 'wo': $items", all.all { it.isNotEmpty() })
    assertTrue("Expected all suggestions to start with 'wo': $items", all.all { it.lowercase().startsWith("wo") })
    // Most probable overall word ('would') should be placed in the middle slot
    assertEquals("would", items.center.lowercase())
  }

  @Test
  fun sentenceContext_placesMostProbableWordInMiddle() {
    val engine = loadAssetEngine()

    val helloWo = engine.suggestForContext("hello wo")
    assertEquals("world", helloWo.center)

    val oneWo = engine.suggestForContext("one wo")
    assertEquals("word", oneWo.center)

    val hardWo = engine.suggestForContext("hard wo")
    assertEquals("work", hardWo.center)

    val newYo = engine.suggestForContext("new yo")
    assertEquals("york", newYo.center)
  }

  @Test
  fun afterSpace_predictsNextWordInMiddle() {
    val engine = loadAssetEngine()
    val items = engine.suggestForContext("thank ")
    assertEquals("you", items.center)
  }

  @Test
  fun capitalization_matchesTypedPrefix() {
    val engine = loadAssetEngine()
    val titleCase = engine.suggestForContext("Hello Wo")
    assertEquals("World", titleCase.center)

    val upperCase = engine.suggestForContext("HELLO WO")
    assertEquals("WORLD", upperCase.center)
  }

  @Test
  fun learning_boostsRepeatedWordAndBigram() {
    val engine = loadAssetEngine()
    repeat(6) { engine.recordWord("quickkeys", prevWord = "open") }
    val items = engine.suggestForContext("open qu")
    assertEquals("quickkeys", items.center)
  }

  @Test
  fun autoCorrect_fixesCommonTyposAndPreservesCase() {
    val engine = loadAssetEngine()
    assertEquals("what", engine.findAutoCorrection("whot"))
    assertEquals("What", engine.findAutoCorrection("Whot"))
    assertEquals("WHAT", engine.findAutoCorrection("WHOT"))
    assertEquals("the", engine.findAutoCorrection("teh"))
    assertEquals("hello", engine.findAutoCorrection("helo"))
    assertEquals("help", engine.findAutoCorrection("helo", prevWord = "please"))
    assertEquals("world", engine.findAutoCorrection("wrold"))
    assertEquals("world", engine.findAutoCorrection("wrld"))
    assertEquals("you", engine.findAutoCorrection("yuo"))
    assertEquals("because", engine.findAutoCorrection("becuase"))
    assertEquals("receive", engine.findAutoCorrection("recieve"))
    assertEquals("don't", engine.findAutoCorrection("dont"))
  }

  @Test
  fun autoCorrect_doesNotModifyValidCommonWords() {
    val engine = loadAssetEngine()
    assertEquals(null, engine.findAutoCorrection("word"))
    assertEquals(null, engine.findAutoCorrection("world"))
    assertEquals(null, engine.findAutoCorrection("what"))
    assertEquals(null, engine.findAutoCorrection("hello"))
    assertEquals(null, engine.findAutoCorrection("work"))
    // Everyday short/modern/Indian-English words that must never be autocorrected
    val mustKeep = listOf(
      "fest", "fests", "hype", "vibe", "flex", "fam", "chai", "spam", "neon",
      "icon", "tile", "tabs", "todo", "repo", "meme", "memes", "wifi", "otp",
      "gif", "vlog", "bestie", "noob", "simp", "sus", "cringe", "naan", "roti",
      "dosa", "idli", "paneer", "yaar", "onam", "bday", "pdf", "api", "url",
      "upi", "gpay", "emoji", "blur", "hugs", "pads", "hindi", "merge", "moth",
    )
    for (w in mustKeep) {
      assertEquals("Word '$w' should not be autocorrected", null, engine.findAutoCorrection(w))
    }
    // Mid-sentence capitalized proper nouns must stay untouched
    assertEquals(null, engine.findAutoCorrection("Rohit", prevWord = "met"))
    assertEquals(null, engine.findAutoCorrection("Kochi", prevWord = "in"))
    assertEquals(null, engine.findAutoCorrection("Ananya", prevWord = "hi"))
  }

  @Test
  fun autoCorrect_showsLiteralWordOnLeftAndCorrectionInCenter() {
    val engine = loadAssetEngine()
    val items = engine.suggestForContext("whot")
    assertEquals("whot", items.left)
    assertEquals("what", items.center)
  }

  @Test
  fun suppressAutoCorrect_preventsFutureCorrection() {
    val engine = loadAssetEngine()
    assertEquals("what", engine.findAutoCorrection("whot"))
    engine.suppressAutoCorrect("whot")
    assertEquals(null, engine.findAutoCorrection("whot"))
  }

  @Test
  fun modernShortcuts_areLoadedAndNeverAutoCorrected() {
    val engine = loadAssetEngine()
    assertTrue("Expected at least 500 shortcuts, got ${engine.shortcutCount}", engine.shortcutCount >= 500)
    val shortcuts = listOf(
      "pple", "ppl", "wut", "wat", "wht", "whut",
      "idk", "tbh", "ngl", "fr", "brb", "omw", "smh",
      "wyd", "hbu", "thx", "plz", "pls", "bc", "cuz",
      "rn", "tmrw", "imo", "fyi", "btw", "asap", "lmk",
      "nvm", "ikr", "ily", "np", "prolly", "defo",
      "gonna", "wanna", "gotta", "dunno", "yall",
      "abt", "tho", "sry", "msg", "txt", "bday", "wknd",
    )
    for (s in shortcuts) {
      assertEquals("Shortcut '$s' should not be autocorrected", null, engine.findAutoCorrection(s))
    }
  }

  @Test
  fun modernShortcuts_stayVerbatimInSuggestionBar() {
    val engine = loadAssetEngine()
    assertEquals("pple", engine.suggestForContext("pple").center)
    assertEquals("wut", engine.suggestForContext("wut").center)
  }

  @Test
  fun learnsFrequentCustomWordAndProtectsFromAutoCorrect() {
    val engine = loadAssetEngine()
    repeat(3) { engine.recordWord("bumberpack") }
    assertEquals("bumberpack", engine.suggestForContext("bum").center)
    assertEquals("bumberpack", engine.suggestForContext("bumber").center)
    assertEquals(null, engine.findAutoCorrection("bumberpack"))
  }

  @Test
  fun learnsFrequentWordPairsAndSentences() {
    val engine = loadAssetEngine()
    repeat(3) { engine.recordSentence("bumber pack delivery") }
    val afterBumber = engine.suggestForContext("bumber ")
    val allAfterBumber = listOf(afterBumber.left, afterBumber.center, afterBumber.right)
    assertTrue("Expected 'pack delivery' or 'pack' in $afterBumber", allAfterBumber.any { it.contains("pack") })
    assertEquals("pack delivery", afterBumber.center)

    repeat(3) { engine.recordSentence("on my way home now") }
    val afterOnMy = engine.suggestForContext("on my ")
    val allAfterOnMy = listOf(afterOnMy.left, afterOnMy.center, afterOnMy.right)
    assertEquals("way", afterOnMy.center)
    assertTrue("Expected phrase completion 'way home now' in $afterOnMy", "way home now" in allAfterOnMy)
  }

  @Test
  fun learningDataRoundTripsThroughStore() {
    val tmp = File.createTempFile("quickkeys_learn_test", ".tsv")
    try {
      val engine = loadAssetEngine()
      repeat(2) { engine.recordWord("bumberpack") }
      repeat(2) { engine.recordSentence("bumber pack ready") }
      UserLearningStore.save(tmp, engine.exportLearningData())

      val restored = loadAssetEngine()
      restored.loadLearningData(UserLearningStore.load(tmp))
      assertEquals("bumberpack", restored.suggestForContext("bumb").center)
      assertEquals("pack ready", restored.suggestForContext("bumber ").center)
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun deletedSuggestion_staysHiddenUntilTypedAgainInFull() {
    val tmp = File.createTempFile("quickkeys_hide_test", ".tsv")
    try {
      val engine = loadAssetEngine()
      // Verify "would" is initially suggested for "wo"
      assertEquals("would", engine.suggestForContext("wo").center)

      // Long-press delete "would"
      engine.hideSuggestion("would")
      val afterDelete = engine.suggestForContext("wo")
      val allAfterDelete = listOf(afterDelete.left, afterDelete.center, afterDelete.right)
      assertTrue("'would' should not be suggested after delete: $afterDelete", "would" !in allAfterDelete)

      // Verify deletion persists across restart
      UserLearningStore.save(tmp, engine.exportLearningData())
      val restored = loadAssetEngine()
      restored.loadLearningData(UserLearningStore.load(tmp))
      val restoredAfterDelete = restored.suggestForContext("wo")
      assertTrue(
        "'would' should remain hidden after reload: $restoredAfterDelete",
        "would" !in listOf(restoredAfterDelete.left, restoredAfterDelete.center, restoredAfterDelete.right),
      )

      // Typing "would" again in full un-hides it and brings it back
      restored.recordWord("would")
      assertEquals("would", restored.suggestForContext("wo").center)
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun censoredWords_areNeverSuggestedOrAutoCorrected() {
    val engine = loadAssetEngine()
    val blocked = listOf("fuck", "motherfucker", "shit", "bitch", "lesbian", "lesboan", "porn", "wtf", "stfu")
    for (bad in blocked) {
      val items = engine.suggestForContext(bad.take(3))
      val suggested = if (items.left.equals(bad, ignoreCase = true)) {
        listOf(items.center, items.right)
      } else {
        listOf(items.left, items.center, items.right)
      }.map { it.lowercase() }
      assertTrue("Blocked word '$bad' appeared in suggestions for '${bad.take(3)}': $items", bad !in suggested)
    }
    assertTrue(engine.findAutoCorrection("fuk") !in setOf("fuck", "fucks"))
    assertTrue(engine.findAutoCorrection("shlt") !in setOf("shit", "shits"))
    assertTrue(engine.findAutoCorrection("lesboan") !in setOf("lesbian", "lesbo"))
  }
}
