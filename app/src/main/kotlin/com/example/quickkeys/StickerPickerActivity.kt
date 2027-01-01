package com.example.quickkeys

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.example.quickkeys.ime.StickerStore
import com.example.quickkeys.settings.KeyboardPreferences

/**
 * Lightweight, invisible overlay activity launched straight from the keyboard's
 * Stickers panel (+ Add). Opens the system photo/sticker picker over WhatsApp or
 * any other app, saves the chosen image(s)/GIF(s) into StickerStore, notifies the
 * keyboard, and finishes immediately to return right back to the chat.
 */
class StickerPickerActivity : ComponentActivity() {
  private val stickerPicker =
    registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)) { uris ->
      if (uris.isEmpty()) {
        appContextOrNull()?.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
          ?.edit()
          ?.putLong(StickerStore.PREF_STICKERS_REOPEN_AT, System.currentTimeMillis())
          ?.apply()
        finish()
        return@registerForActivityResult
      }
      val appContext = applicationContext
      val filesDir = appContext.filesDir
      val resolver = appContext.contentResolver
      Thread {
        var added = 0
        var skipped = 0
        uris.forEach { uri ->
          val mime = try {
            resolver.getType(uri)
          } catch (_: Exception) {
            null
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
        appContext.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
          .putLong(StickerStore.PREF_STICKERS_REOPEN_AT, System.currentTimeMillis())
          .apply()

        val msg = when {
          added > 0 && skipped == 0 -> "Added $added sticker${if (added == 1) "" else "s"}!"
          added > 0 -> "Added $added ($skipped skipped — max 12 MB / 100 total)"
          else -> "Could not add selected image(s) (max 12 MB / 100 total)"
        }
        runOnUiThread {
          Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
          finish()
        }
      }.start()
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (savedInstanceState == null) {
      try {
        stickerPicker.launch(
          PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
      } catch (_: Exception) {
        Toast.makeText(this, "No photo picker available on this device", Toast.LENGTH_SHORT).show()
        finish()
      }
    }
  }

  private fun appContextOrNull(): Context? = try {
    applicationContext
  } catch (_: Exception) {
    null
  }
}
