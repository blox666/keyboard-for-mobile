package com.example.quickkeys

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.quickkeys.ui.theme.QuickKeysTheme

class MainActivity : ComponentActivity() {
  private var openStickerPickerPending = false

  private val micPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    if (intent?.getBooleanExtra(EXTRA_REQUEST_MIC, false) == true) {
      requestMicPermissionIfNeeded()
    }
    if (intent?.getBooleanExtra(EXTRA_ADD_STICKER, false) == true) {
      openStickerPickerPending = true
      intent?.removeExtra(EXTRA_ADD_STICKER)
    }

    enableEdgeToEdge()
    setContent {
      QuickKeysTheme {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background,
        ) {
          MainNavigation()
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
      requestMicPermissionIfNeeded()
    }
    if (intent.getBooleanExtra(EXTRA_ADD_STICKER, false)) {
      openStickerPickerPending = true
      intent.removeExtra(EXTRA_ADD_STICKER)
    }
  }

  fun consumeAddStickerRequest(): Boolean {
    val pending = openStickerPickerPending
    openStickerPickerPending = false
    return pending
  }

  fun requestMicPermissionIfNeeded() {
    val granted = ContextCompat.checkSelfPermission(
      this,
      Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED
    if (!granted) {
      micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  companion object {
    const val EXTRA_REQUEST_MIC = "request_mic"
    const val EXTRA_ADD_STICKER = "add_sticker"
  }
}
