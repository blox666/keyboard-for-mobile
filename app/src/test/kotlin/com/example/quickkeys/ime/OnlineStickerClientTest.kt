package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineStickerClientTest {

  @Test
  fun parsesEmptyStarterManifest() {
    val json = """{"version": 1, "updatedAt": "2026-12-31T00:00:00Z", "stickers": []}"""
    assertTrue(OnlineStickerClient.parseManifestJson(json).isEmpty())
  }

  @Test
  fun parsesValidEntriesAndSkipsUnsafePaths() {
    val json = """
      {
        "version": 1,
        "stickers": [
          {
            "id": "abc123",
            "name": "Thumbs \"Up\"",
            "file": "stickers/thumbs up.webp",
            "mime": "image/webp",
            "size": 42000
          },
          {
            "id": "evil",
            "name": "Bad",
            "file": "../secret.png",
            "mime": "image/png",
            "size": 100
          },
          {
            "id": "gif1",
            "name": "Happy Cat",
            "file": "stickers/happy_cat.gif",
            "mime": "image/gif",
            "size": 250000
          },
          {
            "id": "txt",
            "name": "Not Image",
            "file": "stickers/readme.txt",
            "mime": "text/plain",
            "size": 50
          }
        ]
      }
    """.trimIndent()

    val entries = OnlineStickerClient.parseManifestJson(json)
    assertEquals(2, entries.size)
    assertEquals("abc123", entries[0].id)
    assertEquals("Thumbs \"Up\"", entries[0].name)
    assertEquals("image/webp", entries[0].mimeType)
    assertEquals("gif1", entries[1].id)
    assertEquals("image/gif", entries[1].mimeType)
  }

  @Test
  fun encodesSpacesAndBuildsCdnAndRawFallbackUrls() {
    val urls = OnlineStickerClient.buildFileUrls("stickers/funny cat.webp")
    assertEquals(2, urls.size)
    assertEquals(
      "https://cdn.jsdelivr.net/gh/blox666/quickkeys-stickers@main/stickers/funny%20cat.webp",
      urls[0],
    )
    assertEquals(
      "https://raw.githubusercontent.com/blox666/quickkeys-stickers/main/stickers/funny%20cat.webp",
      urls[1],
    )
  }

  @Test
  fun safeCacheFileNameAndPathValidation() {
    val entry = OnlineStickerEntry(
      id = "../bad/id!",
      name = "Test",
      file = "stickers/ok.webp",
      mimeType = "image/webp",
    )
    val name = OnlineStickerClient.safeCacheFileName(entry)
    assertFalse(name.contains(".."))
    assertFalse(name.contains("/"))
    assertTrue(name.endsWith(".webp"))
    assertTrue(OnlineStickerClient.isSafeRelativePath("stickers/sub/wave.gif"))
    assertFalse(OnlineStickerClient.isSafeRelativePath("https://evil.com/x.png"))
    assertFalse(OnlineStickerClient.isSafeRelativePath("/abs/x.png"))
  }
}
