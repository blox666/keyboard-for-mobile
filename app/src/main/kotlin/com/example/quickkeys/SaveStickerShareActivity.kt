package com.example.quickkeys

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import com.example.quickkeys.ime.StickerStore
import com.example.quickkeys.settings.KeyboardPreferences

/**
 * Universal Android Share Sheet target ("Save to QuickKeys Stickers").
 * Lets any user on any Android phone save images, GIFs, or WebP stickers directly
 * from WhatsApp, Telegram, Gallery, Chrome, etc. into QuickKeys' sticker library.
 */
class SaveStickerShareActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val uris = extractSharedUris(intent)
    if (uris.isEmpty()) {
      Toast.makeText(this, "No sticker or image found to save", Toast.LENGTH_SHORT).show()
      finish()
      return
    }

    val appContext = applicationContext
    val filesDir = appContext.filesDir
    val resolver = appContext.contentResolver
    val intentMime = intent?.type

    Thread {
      var added = 0
      var skipped = 0
      uris.forEach { uri ->
        val mime = try {
          resolver.getType(uri) ?: intentMime
        } catch (_: Exception) {
          intentMime
        }
        val saved = try {
          resolver.openInputStream(uri)?.use { stream ->
            StickerStore.addFromStream(filesDir, stream, mime)
          }
        } catch (_: Exception) {
          null
        }
        if (saved != null) added++ else skipped++
      }

      if (added > 0) {
        appContext.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
          .apply()
      }

      val msg = when {
        added > 0 && skipped == 0 -> "Saved $added sticker${if (added == 1) "" else "s"} to QuickKeys!"
        added > 0 -> "Saved $added ($skipped skipped — max 12 MB / 100 total)"
        else -> "Could not save shared image (max 12 MB / 100 total)"
      }
      runOnUiThread {
        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
        finish()
      }
    }.start()
  }

  private fun extractSharedUris(intent: Intent?): List<Uri> {
    if (intent == null) return emptyList()
    return when (intent.action) {
      Intent.ACTION_SEND -> {
        listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
      }
      Intent.ACTION_SEND_MULTIPLE -> {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
          ?.filterNotNull()
          .orEmpty()
      }
      else -> emptyList()
    }
  }
}
