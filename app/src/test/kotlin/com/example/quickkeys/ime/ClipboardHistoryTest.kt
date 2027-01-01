package com.example.quickkeys.ime

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardHistoryTest {

  @Test
  fun storesOnlyLatestTenUnpinnedItemsNewestFirst() {
    val history = ClipboardHistory()
    for (i in 1..14) {
      history.addClip("word$i", timestampMs = i.toLong())
    }
    val recent = history.recentItems().map { it.text }
    assertEquals(10, recent.size)
    assertEquals((14 downTo 5).map { "word$it" }, recent)
    assertEquals("word14", history.latestCopiedText())
  }

  @Test
  fun pinningDoesNotChangeLatestCopiedText() {
    val history = ClipboardHistory()
    history.addClip("first", timestampMs = 1L)
    history.addClip("second", timestampMs = 2L)
    history.addClip("latest", timestampMs = 3L)

    assertTrue(history.togglePin("first", nowMs = 10L))
    assertEquals("latest", history.latestCopiedText())
    assertEquals(listOf("first"), history.pinnedItems().map { it.text })
    assertEquals(listOf("latest", "second"), history.recentItems().map { it.text })

    // Unpinning also keeps latestCopiedText unchanged
    assertTrue(history.togglePin("first", nowMs = 11L))
    assertEquals("latest", history.latestCopiedText())
    assertTrue(history.pinnedItems().isEmpty())
  }

  @Test
  fun pinnedItemsSurviveMoreThanTenNewCopies() {
    val history = ClipboardHistory()
    history.addClip("keep_me", timestampMs = 1L)
    history.togglePin("keep_me", nowMs = 2L)

    for (i in 1..15) {
      history.addClip("clip_$i", timestampMs = (10 + i).toLong())
    }

    assertEquals(listOf("keep_me"), history.pinnedItems().map { it.text })
    assertEquals(10, history.recentItems().size)
    assertEquals("clip_15", history.recentItems().first().text)
    assertEquals("clip_15", history.latestCopiedText())
  }

  @Test
  fun recopyingPinnedItemDeduplicatesAndUpdatesLatest() {
    val history = ClipboardHistory()
    history.addClip("alpha", timestampMs = 1L)
    history.togglePin("alpha", nowMs = 2L)
    history.addClip("beta", timestampMs = 3L)

    history.addClip("alpha", timestampMs = 4L)
    assertEquals(listOf("alpha"), history.pinnedItems().map { it.text })
    assertEquals(listOf("beta"), history.recentItems().map { it.text })
    assertEquals("alpha", history.latestCopiedText())
  }

  @Test
  fun clearUnpinnedAndDeleteKeepPinnedIntact() {
    val history = ClipboardHistory()
    history.addClip("pinned_one", timestampMs = 1L)
    history.togglePin("pinned_one", nowMs = 2L)
    history.addClip("temp_one", timestampMs = 3L)
    history.addClip("temp_two", timestampMs = 4L)

    assertTrue(history.remove("temp_one"))
    assertEquals(listOf("temp_two"), history.recentItems().map { it.text })
    assertEquals(1, history.clearUnpinned())
    assertTrue(history.recentItems().isEmpty())
    assertEquals(listOf("pinned_one"), history.pinnedItems().map { it.text })
    assertEquals("temp_two", history.latestCopiedText())
  }

  @Test
  fun blankClipIgnoredAndLongClipCapped() {
    val history = ClipboardHistory(maxItemChars = 5)
    assertFalse(history.addClip("   \n\t  "))
    assertNull(history.latestCopiedText())

    assertTrue(history.addClip("123456789", timestampMs = 1L))
    assertEquals("12345", history.latestCopiedText())
    assertEquals(listOf("12345"), history.recentItems().map { it.text })
  }

  @Test
  fun persistenceRoundTripsMultilineTabsBackslashesAndPinnedState() {
    val dir = Files.createTempDirectory("qk_clip_test").toFile()
    try {
      val file = ClipboardHistoryStore.fileFor(dir)
      val history = ClipboardHistory()
      val tricky = "line1\nline2\twith\\slash\r\n🔥"
      history.addClip(tricky, timestampMs = 100L)
      history.togglePin(tricky, nowMs = 150L)
      history.addClip("newest", timestampMs = 200L)

      ClipboardHistoryStore.save(file, history.snapshot())

      val restored = ClipboardHistory()
      restored.replaceWith(ClipboardHistoryStore.load(file))

      assertEquals("newest", restored.latestCopiedText())
      assertEquals(listOf(tricky), restored.pinnedItems().map { it.text })
      assertEquals(listOf("newest"), restored.recentItems().map { it.text })
    } finally {
      dir.deleteRecursively()
    }
  }
}
