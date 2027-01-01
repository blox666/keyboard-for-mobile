package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KlipyClientTest {

  @Test
  fun parsesNormalizedWorkerItemsAndSkipsHttp() {
    val json = """
      {
        "type": "sticker",
        "q": "",
        "items": [
          {
            "id": "8980527267623039",
            "title": "Wink Smiley Sticker",
            "thumbUrl": "https://static.klipy.com/thumb.webp",
            "url": "https://static.klipy.com/full.webp",
            "mime": "image/webp",
            "kind": "sticker"
          },
          {
            "id": "insecure",
            "title": "Bad",
            "thumbUrl": "http://example.com/a.gif",
            "url": "http://example.com/a.gif",
            "mime": "image/gif",
            "kind": "gif"
          }
        ]
      }
    """.trimIndent()

    val items = KlipyClient.parseItemsJson(json)
    assertEquals(1, items.size)
    assertEquals("8980527267623039", items[0].id)
    assertEquals("https://static.klipy.com/thumb.webp", items[0].thumbUrl)
    assertEquals("https://static.klipy.com/full.webp", items[0].url)
    assertEquals("image/webp", items[0].mimeType)
  }

  @Test
  fun buildsEncodedSearchAndTrendingUrls() {
    assertEquals(
      "https://quickkeys-klipy.rohithsunillchaluvila.workers.dev/trending?type=sticker&limit=24&locale=IN",
      KlipyClient.buildTrendingUrl(KlipyClient.KIND_STICKER),
    )
    assertEquals(
      "https://quickkeys-klipy.rohithsunillchaluvila.workers.dev/search?type=gif&q=malayalam%20comedy&limit=20&locale=IN",
      KlipyClient.buildSearchUrl(KlipyClient.KIND_GIF, "malayalam comedy", 20),
    )
    assertEquals(
      "https://quickkeys-klipy.rohithsunillchaluvila.workers.dev/trending?type=meme&limit=24&locale=IN",
      KlipyClient.buildTrendingUrl(KlipyClient.KIND_MEME),
    )
  }

  @Test
  fun cachedFileNameIsSanitized() {
    val item = KlipyItem(
      id = "../id/with spaces!",
      title = "t",
      thumbUrl = "https://static.klipy.com/t.webp",
      url = "https://static.klipy.com/f.webp",
      mimeType = "image/webp",
      kind = "sticker",
    )
    val f = KlipyClient.cachedFileFor(java.io.File("/tmp"), item, isThumb = false)
    assertFalse(f.name.contains(".."))
    assertFalse(f.name.contains(" "))
    assertTrue(f.name.endsWith(".webp"))
  }
}
