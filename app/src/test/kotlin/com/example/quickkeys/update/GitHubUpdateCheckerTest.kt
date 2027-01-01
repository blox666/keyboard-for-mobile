package com.example.quickkeys.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateCheckerTest {

  @Test
  fun versionComparison_handlesTagsAndSegments() {
    assertTrue(GitHubUpdateChecker.isNewerVersion("v1.1", "1.0"))
    assertTrue(GitHubUpdateChecker.isNewerVersion("v1.0.1", "1.0"))
    assertTrue(GitHubUpdateChecker.isNewerVersion("2.0.0", "1.9.9"))
    assertTrue(GitHubUpdateChecker.isNewerVersion("v1.10", "1.2"))
    assertFalse(GitHubUpdateChecker.isNewerVersion("v1.0", "1.0"))
    assertFalse(GitHubUpdateChecker.isNewerVersion("v1.0.0", "1.0"))
    assertFalse(GitHubUpdateChecker.isNewerVersion("v0.9", "1.0"))
  }

  @Test
  fun shouldAutoCheck_respectsDailyInterval() {
    val now = 1_700_000_000_000L
    assertTrue(GitHubUpdateChecker.shouldAutoCheck(0L, now))
    assertFalse(GitHubUpdateChecker.shouldAutoCheck(now - 1_000L, now))
    assertFalse(GitHubUpdateChecker.shouldAutoCheck(now - GitHubUpdateChecker.CHECK_INTERVAL_MS + 60_000L, now))
    assertTrue(GitHubUpdateChecker.shouldAutoCheck(now - GitHubUpdateChecker.CHECK_INTERVAL_MS, now))
  }

  @Test
  fun parseLatestReleaseJson_extractsApkAsset() {
    val json = """
      {
        "tag_name": "v1.2",
        "body": "Added video backgrounds and smoother emojis.",
        "html_url": "https://github.com/blox666/keyboard-for-mobile/releases/tag/v1.2",
        "assets": [
          {
            "name": "QuickKeys-v1.2.apk",
            "size": 75000000,
            "browser_download_url": "https://github.com/blox666/keyboard-for-mobile/releases/download/v1.2/QuickKeys-v1.2.apk"
          }
        ]
      }
    """.trimIndent()
    val info = GitHubUpdateChecker.parseLatestReleaseJson(json)
    assertNotNull(info)
    assertEquals("v1.2", info!!.tagName)
    assertEquals("1.2", info.versionName)
    assertEquals("QuickKeys-v1.2.apk", info.apkName)
    assertEquals(75000000L, info.apkSizeBytes)
    assertTrue(info.apkDownloadUrl!!.endsWith(".apk"))
  }
}
