package com.example.quickkeys.ime

import java.io.ByteArrayInputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerStoreTest {

  @Test
  fun saveListNewestFirstAndDelete() {
    val dir = Files.createTempDirectory("qk_sticker_test").toFile()
    try {
      val s1 = StickerStore.addFromStream(dir, ByteArrayInputStream(byteArrayOf(1, 2, 3)), "image/png", nowMs = 10L)
      val s2 = StickerStore.addFromStream(dir, ByteArrayInputStream(byteArrayOf(4, 5, 6)), "image/webp", nowMs = 20L)
      assertNotNull(s1)
      assertNotNull(s2)

      val listed = StickerStore.list(dir)
      assertEquals(listOf(s2!!.id, s1!!.id), listed.map { it.id })
      assertTrue(StickerStore.fileFor(dir, s2).name.endsWith(".webp"))
      assertTrue(StickerStore.fileFor(dir, s1).name.endsWith(".png"))

      assertTrue(StickerStore.delete(dir, s2.id))
      assertFalse(StickerStore.fileFor(dir, s2).exists())
      assertEquals(listOf(s1.id), StickerStore.list(dir).map { it.id })
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun rejectsEmptyStream() {
    val dir = Files.createTempDirectory("qk_sticker_empty").toFile()
    try {
      assertNull(StickerStore.addFromStream(dir, ByteArrayInputStream(byteArrayOf()), "image/gif"))
      assertTrue(StickerStore.list(dir).isEmpty())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun mimeMatchingCoversExactWildcardAndRejectsTextOnly() {
    assertTrue(StickerStore.mimeMatches(arrayOf("image/webp"), "image/webp"))
    assertTrue(StickerStore.mimeMatches(arrayOf("image/*"), "image/gif"))
    assertTrue(StickerStore.mimeMatches(arrayOf("*/*"), "image/png"))
    assertFalse(StickerStore.mimeMatches(emptyArray(), "image/png"))
    assertFalse(StickerStore.mimeMatches(arrayOf("text/plain"), "image/webp"))
    assertFalse(StickerStore.mimeMatches(arrayOf("image/jpeg"), "image/gif"))
  }

  @Test
  fun normalizesJpgAndExtensions() {
    assertEquals("image/jpeg", StickerStore.normalizeMimeType("image/jpg"))
    assertEquals("jpg", StickerStore.extensionForMime("image/jpeg"))
    assertEquals("gif", StickerStore.extensionForMime("image/gif"))
    assertEquals("webp", StickerStore.extensionForMime("image/webp"))
    assertEquals("png", StickerStore.extensionForMime("application/octet-stream"))
  }
}
