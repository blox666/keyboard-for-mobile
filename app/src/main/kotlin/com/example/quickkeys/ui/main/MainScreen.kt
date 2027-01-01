package com.example.quickkeys.ui.main

import android.Manifest
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavKey
import com.example.quickkeys.MainActivity
import com.example.quickkeys.R
import com.example.quickkeys.ai.AiKeyStore
import com.example.quickkeys.ai.AiResult
import com.example.quickkeys.ai.GeminiClient
import com.example.quickkeys.ai.OfflineTranslator
import com.example.quickkeys.ime.QuickKeysImeService
import com.example.quickkeys.ime.StickerEntry
import com.example.quickkeys.ime.StickerStore
import com.example.quickkeys.ime.UserLearningData
import com.example.quickkeys.ime.UserLearningStore
import com.example.quickkeys.settings.CustomGradientTheme
import com.example.quickkeys.settings.KeyHeightMode
import com.example.quickkeys.settings.KeyboardPreferences
import com.example.quickkeys.settings.KeyboardSettings
import com.example.quickkeys.settings.KeyboardThemeMode
import com.example.quickkeys.update.GitHubUpdateChecker
import com.example.quickkeys.update.ReleaseUpdateInfo
import com.example.quickkeys.update.UpdateCheckResult
import com.example.quickkeys.ui.theme.QuickKeysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MainScreen(
  onItemClick: (NavKey) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()
  val prefs = remember(context) { KeyboardPreferences(context) }
  val keyStore = remember(context) { AiKeyStore(context) }

  var settings by remember { mutableStateOf(prefs.load()) }
  var isEnabled by remember { mutableStateOf(isQuickKeysEnabled(context)) }
  var isSelected by remember { mutableStateOf(isQuickKeysSelected(context)) }
  var isMicGranted by remember { mutableStateOf(hasMicPermission(context)) }
  var maskedAiKey by remember { mutableStateOf(keyStore.maskedKey()) }
  var clipboardCandidateKey by remember { mutableStateOf<String?>(null) }
  var aiKeyInput by remember { mutableStateOf("") }
  var aiStatus by remember { mutableStateOf<String?>(null) }
  var isValidatingAi by remember { mutableStateOf(false) }
  var learningData by remember { mutableStateOf(UserLearningStore.load(UserLearningStore.fileFor(context.filesDir))) }
  var customThemes by remember { mutableStateOf(prefs.loadCustomThemes()) }
  var hasCustomMedia by remember { mutableStateOf(prefs.hasCustomBackgroundMedia()) }
  var hasCustomVideo by remember { mutableStateOf(prefs.hasCustomVideoBackground()) }
  var bgMediaStatus by remember { mutableStateOf<String?>(null) }

  val installedVersion = remember(context) { GitHubUpdateChecker.installedVersionName(context) }
  var availableUpdate by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
  var updateStatus by remember { mutableStateOf<String?>(null) }
  var isCheckingUpdate by remember { mutableStateOf(false) }
  var isDownloadingUpdate by remember { mutableStateOf(false) }
  var downloadProgress by remember { mutableStateOf(0) }
  var downloadedApkFile by remember { mutableStateOf<java.io.File?>(null) }

  fun runUpdateCheck(force: Boolean) {
    if (isCheckingUpdate) return
    isCheckingUpdate = true
    if (force) updateStatus = "Checking GitHub for updates…"
    scope.launch {
      val result = withContext(Dispatchers.IO) {
        GitHubUpdateChecker.checkForUpdate(context, installedVersion, force = force)
      }
      isCheckingUpdate = false
      when (result) {
        is UpdateCheckResult.UpdateAvailable -> {
          availableUpdate = result.info
          downloadedApkFile = null
          updateStatus = "New version ${result.info.tagName} is available!"
        }
        is UpdateCheckResult.UpToDate -> {
          availableUpdate = null
          if (force) updateStatus = "You're up to date (v${result.currentVersion})"
        }
        UpdateCheckResult.Skipped -> Unit
        is UpdateCheckResult.Error -> {
          if (force) updateStatus = "Couldn't check updates: ${result.message}"
        }
      }
    }
  }

  LaunchedEffect(Unit) {
    runUpdateCheck(force = false)
  }
  var showThemeCreator by remember { mutableStateOf(false) }
  var stickers by remember { mutableStateOf(StickerStore.list(context.filesDir)) }
  var stickerStatus by remember { mutableStateOf<String?>(null) }
  var testText by remember { mutableStateOf("") }

  val stickerPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20),
  ) { uris ->
    if (uris.isNotEmpty()) {
      scope.launch(Dispatchers.IO) {
        var addedCount = 0
        var skippedCount = 0
        uris.forEach { uri ->
          val mime = context.contentResolver.getType(uri)
          val saved = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
              StickerStore.addFromStream(context.filesDir, stream, mime)
            }
          } catch (_: Exception) {
            null
          }
          if (saved != null) addedCount++ else skippedCount++
        }
        val refreshed = StickerStore.list(context.filesDir)
        withContext(Dispatchers.Main) {
          stickers = refreshed
          context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
            .apply()
          stickerStatus = when {
            addedCount > 0 && skippedCount == 0 -> "Saved $addedCount sticker${if (addedCount == 1) "" else "s"}!"
            addedCount > 0 -> "Saved $addedCount ($skippedCount skipped — max 12 MB / 100 total)"
            else -> "Could not save selected image(s) (max 12 MB / 100 total)"
          }
        }
      }
    }
  }

  val videoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    if (uri != null) {
      bgMediaStatus = "Saving video background…"
      scope.launch(Dispatchers.IO) {
        val dest = prefs.customVideoBackgroundFile()
        val tmp = java.io.File(dest.parentFile, "${dest.name}.tmp")
        val maxBytes = 50L * 1024L * 1024L
        var tooLarge = false
        val copied = try {
          context.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { output ->
              val buffer = ByteArray(16 * 1024)
              var total = 0L
              while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                  tooLarge = true
                  break
                }
                output.write(buffer, 0, read)
              }
            }
          } != null && !tooLarge && tmp.exists() && tmp.length() > 0L
        } catch (_: Exception) {
          false
        }
        if (copied) {
          if (dest.exists()) dest.delete()
          tmp.renameTo(dest)
          withContext(Dispatchers.Main) {
            val updated = settings.copy(
              themeMode = KeyboardThemeMode.CUSTOM,
              activeCustomThemeId = KeyboardPreferences.CUSTOM_VIDEO_ID,
            )
            settings = updated
            prefs.update(updated)
            prefs.bumpThemeNonce()
            hasCustomVideo = true
            bgMediaStatus = "Video background set!"
          }
        } else {
          tmp.delete()
          withContext(Dispatchers.Main) {
            bgMediaStatus = if (tooLarge) {
              "Video too large (max 50 MB). Trim or pick a shorter loop."
            } else {
              "Could not load that video."
            }
          }
        }
      }
    }
  }

  val mediaPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    if (uri != null) {
      scope.launch(Dispatchers.IO) {
        val dest = prefs.customBackgroundFile()
        val copied = try {
          context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
          } != null
        } catch (_: Exception) {
          false
        }
        if (copied) {
          withContext(Dispatchers.Main) {
            val updated = settings.copy(
              themeMode = KeyboardThemeMode.CUSTOM,
              activeCustomThemeId = KeyboardPreferences.CUSTOM_MEDIA_ID,
            )
            settings = updated
            prefs.update(updated)
            prefs.bumpThemeNonce()
            hasCustomMedia = true
          }
        }
      }
    }
  }

  fun connectKey(rawKey: String) {
    val clean = rawKey.trim()
    if (clean.isEmpty()) {
      aiStatus = "Paste a Gemini API key first"
      return
    }
    isValidatingAi = true
    aiStatus = "Checking key…"
    scope.launch {
      val result = withContext(Dispatchers.IO) { GeminiClient.validateKey(clean) }
      isValidatingAi = false
      when (result) {
        is AiResult.Success -> {
          if (keyStore.saveKey(clean)) {
            maskedAiKey = keyStore.maskedKey()
            clipboardCandidateKey = null
            aiKeyInput = ""
            val modelLabel = result.text.removePrefix("Connected using ")
            aiStatus = "Connected ($modelLabel)! Tap ✨ on the keyboard anytime."
          } else {
            aiStatus = "Could not save key securely on this device"
          }
        }
        is AiResult.Error -> {
          aiStatus = result.message
        }
      }
    }
  }

  DisposableEffect(lifecycleOwner, context) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        isEnabled = isQuickKeysEnabled(context)
        isSelected = isQuickKeysSelected(context)
        isMicGranted = hasMicPermission(context)
        settings = prefs.load()
        learningData = UserLearningStore.load(UserLearningStore.fileFor(context.filesDir))
        customThemes = prefs.loadCustomThemes()
        hasCustomMedia = prefs.hasCustomBackgroundMedia()
        hasCustomVideo = prefs.hasCustomVideoBackground()
        stickers = StickerStore.list(context.filesDir)
        maskedAiKey = keyStore.maskedKey()
        if ((context as? MainActivity)?.consumeAddStickerRequest() == true) {
          stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        if (maskedAiKey == null) {
          val clip = readClipboardText(context)
          clipboardCandidateKey = if (AiKeyStore.looksLikeGeminiKey(clip)) clip?.trim() else null
        } else {
          clipboardCandidateKey = null
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  QuickKeysHomeContent(
    isEnabled = isEnabled,
    isSelected = isSelected,
    isMicGranted = isMicGranted,
    settings = settings,
    testText = testText,
    maskedAiKey = maskedAiKey,
    clipboardCandidateKey = clipboardCandidateKey,
    aiKeyInput = aiKeyInput,
    aiStatus = aiStatus,
    isValidatingAi = isValidatingAi,
    learningData = learningData,
    customThemes = customThemes,
    hasCustomMedia = hasCustomMedia,
    hasCustomVideo = hasCustomVideo,
    bgMediaStatus = bgMediaStatus,
    installedVersion = installedVersion,
    availableUpdate = availableUpdate,
    updateStatus = updateStatus,
    isCheckingUpdate = isCheckingUpdate,
    isDownloadingUpdate = isDownloadingUpdate,
    downloadProgress = downloadProgress,
    onCheckUpdatesClick = { runUpdateCheck(force = true) },
    onDownloadInstallUpdateClick = {
      val info = availableUpdate ?: return@QuickKeysHomeContent
      val existing = downloadedApkFile
      if (existing != null && existing.exists()) {
        val launched = GitHubUpdateChecker.installApk(context, existing)
        if (!launched) {
          updateStatus = "Allow 'Install unknown apps' for QuickKeys, then tap Install again."
        }
        return@QuickKeysHomeContent
      }
      if (info.apkDownloadUrl.isNullOrBlank()) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl)))
        return@QuickKeysHomeContent
      }
      if (isDownloadingUpdate) return@QuickKeysHomeContent
      isDownloadingUpdate = true
      downloadProgress = 0
      updateStatus = "Downloading ${info.tagName}…"
      scope.launch {
        val file = withContext(Dispatchers.IO) {
          GitHubUpdateChecker.downloadApk(context, info) { pct ->
            downloadProgress = pct
          }
        }
        isDownloadingUpdate = false
        if (file != null && file.exists()) {
          downloadedApkFile = file
          val launched = GitHubUpdateChecker.installApk(context, file)
          updateStatus = if (launched) {
            "Opening installer for ${info.tagName}…"
          } else {
            "Allow 'Install unknown apps' for QuickKeys, then tap Install again."
          }
        } else {
          updateStatus = "Download failed — tap Open Release to download in browser."
        }
      }
    },
    onOpenReleasePageClick = {
      val url = availableUpdate?.htmlUrl ?: GitHubUpdateChecker.RELEASES_PAGE_URL
      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    },
    showThemeCreator = showThemeCreator,
    stickers = stickers,
    stickerStatus = stickerStatus,
    onAddStickersClick = {
      stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    },
    onDeleteStickerClick = { id ->
      scope.launch(Dispatchers.IO) {
        StickerStore.delete(context.filesDir, id)
        val refreshed = StickerStore.list(context.filesDir)
        withContext(Dispatchers.Main) {
          stickers = refreshed
          stickerStatus = "Sticker removed"
          context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
            .apply()
        }
      }
    },
    onToggleThemeCreator = { showThemeCreator = !showThemeCreator },
    onPickCustomMediaClick = {
      mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    },
    onRemoveCustomMediaClick = {
      prefs.clearCustomBackgroundMedia()
      hasCustomMedia = false
      settings = prefs.load()
      prefs.bumpThemeNonce()
    },
    onPickCustomVideoClick = {
      videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    },
    onRemoveCustomVideoClick = {
      prefs.clearCustomVideoBackground()
      hasCustomVideo = false
      bgMediaStatus = "Video background removed"
      settings = prefs.load()
      prefs.bumpThemeNonce()
    },
    onAddCustomGradient = { name, cA, cB, cC, accent ->
      val created = prefs.addCustomTheme(name, cA, cB, cC, accent)
      customThemes = prefs.loadCustomThemes()
      val updated = settings.copy(
        themeMode = KeyboardThemeMode.CUSTOM,
        activeCustomThemeId = created.id,
      )
      settings = updated
      prefs.update(updated)
      prefs.bumpThemeNonce()
      showThemeCreator = false
    },
    onDeleteCustomGradient = { id ->
      prefs.deleteCustomTheme(id)
      customThemes = prefs.loadCustomThemes()
      settings = prefs.load()
      prefs.bumpThemeNonce()
    },
    onTestTextChange = { testText = it },
    onEnableClick = {
      context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    },
    onSelectClick = {
      val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
      imm.showInputMethodPicker()
    },
    onRequestMicClick = {
      (context as? MainActivity)?.requestMicPermissionIfNeeded()
    },
    onOpenAiStudioClick = {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
      context.startActivity(intent)
    },
    onUseClipboardKeyClick = {
      clipboardCandidateKey?.let { connectKey(it) }
    },
    onAiKeyInputChange = { aiKeyInput = it },
    onConnectAiKeyClick = { connectKey(aiKeyInput) },
    onDisconnectAiClick = {
      keyStore.clearKey()
      maskedAiKey = null
      aiStatus = "Disconnected"
    },
    onResetLearningClick = {
      UserLearningStore.clear(UserLearningStore.fileFor(context.filesDir))
      context.getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putLong("learning_reset_nonce", System.currentTimeMillis())
        .apply()
      learningData = UserLearningData()
    },
    onSettingsChange = { updated ->
      settings = updated
      prefs.update(updated)
    },
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun QuickKeysHomeContent(
  isEnabled: Boolean,
  isSelected: Boolean,
  isMicGranted: Boolean,
  settings: KeyboardSettings,
  testText: String,
  maskedAiKey: String?,
  clipboardCandidateKey: String?,
  aiKeyInput: String,
  aiStatus: String?,
  isValidatingAi: Boolean,
  learningData: UserLearningData = UserLearningData(),
  customThemes: List<CustomGradientTheme> = emptyList(),
  hasCustomMedia: Boolean = false,
  hasCustomVideo: Boolean = false,
  bgMediaStatus: String? = null,
  installedVersion: String = "1.0",
  availableUpdate: ReleaseUpdateInfo? = null,
  updateStatus: String? = null,
  isCheckingUpdate: Boolean = false,
  isDownloadingUpdate: Boolean = false,
  downloadProgress: Int = 0,
  onCheckUpdatesClick: () -> Unit = {},
  onDownloadInstallUpdateClick: () -> Unit = {},
  onOpenReleasePageClick: () -> Unit = {},
  showThemeCreator: Boolean = false,
  stickers: List<StickerEntry> = emptyList(),
  stickerStatus: String? = null,
  onAddStickersClick: () -> Unit = {},
  onDeleteStickerClick: (String) -> Unit = {},
  onToggleThemeCreator: () -> Unit = {},
  onPickCustomMediaClick: () -> Unit = {},
  onRemoveCustomMediaClick: () -> Unit = {},
  onPickCustomVideoClick: () -> Unit = {},
  onRemoveCustomVideoClick: () -> Unit = {},
  onAddCustomGradient: (String, Int, Int, Int, Int) -> Unit = { _, _, _, _, _ -> },
  onDeleteCustomGradient: (String) -> Unit = {},
  onTestTextChange: (String) -> Unit,
  onEnableClick: () -> Unit,
  onSelectClick: () -> Unit,
  onRequestMicClick: () -> Unit,
  onOpenAiStudioClick: () -> Unit,
  onUseClipboardKeyClick: () -> Unit,
  onAiKeyInputChange: (String) -> Unit,
  onConnectAiKeyClick: () -> Unit,
  onDisconnectAiClick: () -> Unit,
  onResetLearningClick: () -> Unit = {},
  onSettingsChange: (KeyboardSettings) -> Unit,
  modifier: Modifier = Modifier,
) {
  Scaffold(
    modifier = modifier,
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Text(
            text = stringResource(R.string.app_name),
            fontWeight = FontWeight.SemiBold,
          )
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.primaryContainer,
          titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (availableUpdate != null) {
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(20.dp),
          colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
          ),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Update available: ${availableUpdate.tagName}",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            if (availableUpdate.notes.isNotBlank()) {
              Text(
                text = availableUpdate.notes.take(240),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
            if (isDownloadingUpdate) {
              LinearProgressIndicator(
                progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
              )
            }
            if (!updateStatus.isNullOrBlank()) {
              Text(
                text = updateStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Button(
                onClick = onDownloadInstallUpdateClick,
                enabled = !isDownloadingUpdate,
                modifier = Modifier.weight(1f),
              ) {
                Text(
                  if (isDownloadingUpdate) "Downloading $downloadProgress%"
                  else "Download & Install",
                )
              }
              TextButton(onClick = onOpenReleasePageClick) {
                Text("GitHub")
              }
            }
          }
        }
      }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
          containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = "Setup",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )

          StatusRow(label = "Enabled in system settings", active = isEnabled)
          StatusRow(label = "Selected as active keyboard", active = isSelected)
          StatusRow(label = "Microphone for voice typing", active = isMicGranted)

          Spacer(modifier = Modifier.height(2.dp))

          Button(
            onClick = onEnableClick,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(if (isEnabled) "1. Manage Keyboards" else "1. Enable QuickKeys")
          }

          OutlinedButton(
            onClick = onSelectClick,
            modifier = Modifier.fillMaxWidth(),
            enabled = isEnabled,
          ) {
            Text(if (isSelected) "2. Switch Keyboard" else "2. Select QuickKeys")
          }

          if (!isMicGranted) {
            OutlinedButton(
              onClick = onRequestMicClick,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("3. Allow Microphone (Voice Typing)")
            }
          }

          HorizontalDivider()

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text(
                text = "QuickKeys v$installedVersion",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = updateStatus ?: "Auto-checks GitHub for updates daily",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            OutlinedButton(
              onClick = onCheckUpdatesClick,
              enabled = !isCheckingUpdate && !isDownloadingUpdate,
            ) {
              Text(if (isCheckingUpdate) "Checking…" else "Check")
            }
          }
        }
      }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Try Your Keyboard",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          OutlinedTextField(
            value = testText,
            onValueChange = onTestTextChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Tap here to test QuickKeys") },
            placeholder = { Text("Try typing fast, speaking with 🎤, or translating with 🌐!") },
            minLines = 3,
          )
          Text(
            text = "Toolbar: 🎤 Voice typing (no key needed) • 🌐 Offline translate (50+ languages ready, downloads small pack once) • ✨ Optional Gemini AI grammar & rewrite.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      KeyboardHeightCard(
        settings = settings,
        onSettingsChange = onSettingsChange,
      )

      SavedStickersCard(
        stickers = stickers,
        status = stickerStatus,
        onAddClick = onAddStickersClick,
        onDeleteClick = onDeleteStickerClick,
      )

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Translation Language",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Tap the globe inside Options (or quick bar) to translate. Languages marked (AI) like Malayalam & Punjabi use your connected Gemini AI; all others work offline.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            OfflineTranslator.SUPPORTED_LANGUAGES.forEach { lang ->
              FilterChip(
                selected = settings.translateTargetCode == lang.code,
                onClick = { onSettingsChange(settings.copy(translateTargetCode = lang.code)) },
                label = { Text(if (lang.offlineSupported) lang.label else "${lang.label} (AI)") },
              )
            }
          }
        }
      }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Optional: Connect Gemini AI (✨)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Voice typing, offline translation, and autocorrect work with zero API key. To add ✨ grammar fix & tone rewrite, tap below to copy a free personal key from Google AI Studio. Text is only sent when you tap ✨; passwords and OTP fields are never sent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (maskedAiKey != null) {
            StatusRow(label = "Gemini connected ($maskedAiKey)", active = true)
            OutlinedButton(
              onClick = onDisconnectAiClick,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Disconnect Gemini AI")
            }
          } else {
            if (clipboardCandidateKey != null) {
              Button(
                onClick = onUseClipboardKeyClick,
                modifier = Modifier.fillMaxWidth(),
                enabled = !isValidatingAi,
              ) {
                Text(if (isValidatingAi) "Checking key…" else "Use Copied Gemini Key")
              }
            }
            OutlinedButton(
              onClick = onOpenAiStudioClick,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Open Google AI Studio (Copy Key)")
            }
            OutlinedTextField(
              value = aiKeyInput,
              onValueChange = onAiKeyInputChange,
              modifier = Modifier.fillMaxWidth(),
              label = { Text("Or paste key here (encrypted on-device)") },
              singleLine = true,
            )
            TextButton(
              onClick = onConnectAiKeyClick,
              enabled = !isValidatingAi && aiKeyInput.isNotBlank(),
              modifier = Modifier.align(Alignment.End),
            ) {
              Text(if (isValidatingAi) "Validating…" else "Save & Verify")
            }
          }

          if (aiStatus != null) {
            Text(
              text = aiStatus,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "Learned Words & Sentences",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          val pairCount = learningData.bigrams.values.sumOf { it.size } +
            learningData.trigrams.values.sumOf { it.size }
          Text(
            text = "${learningData.wordCounts.size} words • $pairCount word pairs • ${learningData.phrases.size} phrases saved on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          val topWords = learningData.wordCounts.entries
            .sortedByDescending { it.value }
            .take(8)
          if (topWords.isNotEmpty()) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              topWords.forEach { (word, count) ->
                FilterChip(
                  selected = false,
                  onClick = {},
                  label = { Text("$word ($count)") },
                )
              }
            }
          }
          if (!learningData.isEmpty) {
            OutlinedButton(
              onClick = onResetLearningClick,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Reset Learned Data")
            }
          }
        }
      }

      Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Text(
            text = "Themes & Animated Backgrounds",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Pick a colorful animated live background or add your own photo, GIF, video, or custom gradient!",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            KeyboardThemeMode.entries
              .filter { it != KeyboardThemeMode.CUSTOM }
              .forEach { mode ->
                ThemeSwatchChip(
                  label = if (mode.isAnimated) "✦ ${mode.label}" else mode.label,
                  colors = swatchColorsFor(mode),
                  selected = settings.themeMode == mode,
                  onClick = {
                    onSettingsChange(settings.copy(themeMode = mode, activeCustomThemeId = null))
                  },
                )
              }

            if (hasCustomMedia) {
              ThemeSwatchChip(
                label = "Photo/GIF",
                colors = listOf(Color(0xFF4F46E5), Color(0xFF06B6D4)),
                selected = settings.themeMode == KeyboardThemeMode.CUSTOM &&
                  settings.activeCustomThemeId == KeyboardPreferences.CUSTOM_MEDIA_ID,
                onClick = {
                  onSettingsChange(
                    settings.copy(
                      themeMode = KeyboardThemeMode.CUSTOM,
                      activeCustomThemeId = KeyboardPreferences.CUSTOM_MEDIA_ID,
                    )
                  )
                },
                onDelete = onRemoveCustomMediaClick,
              )
            }

            if (hasCustomVideo) {
              ThemeSwatchChip(
                label = "▶ Video",
                colors = listOf(Color(0xFF059669), Color(0xFF10B981), Color(0xFF064E3B)),
                selected = settings.themeMode == KeyboardThemeMode.CUSTOM &&
                  settings.activeCustomThemeId == KeyboardPreferences.CUSTOM_VIDEO_ID,
                onClick = {
                  onSettingsChange(
                    settings.copy(
                      themeMode = KeyboardThemeMode.CUSTOM,
                      activeCustomThemeId = KeyboardPreferences.CUSTOM_VIDEO_ID,
                    )
                  )
                },
                onDelete = onRemoveCustomVideoClick,
              )
            }

            customThemes.forEach { ct ->
              ThemeSwatchChip(
                label = "✦ ${ct.name}",
                colors = listOf(Color(ct.colorA), Color(ct.colorB), Color(ct.colorC)),
                selected = settings.themeMode == KeyboardThemeMode.CUSTOM &&
                  settings.activeCustomThemeId == ct.id,
                onClick = {
                  onSettingsChange(
                    settings.copy(
                      themeMode = KeyboardThemeMode.CUSTOM,
                      activeCustomThemeId = ct.id,
                    )
                  )
                },
                onDelete = { onDeleteCustomGradient(ct.id) },
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = onPickCustomMediaClick,
              modifier = Modifier.weight(1f),
            ) {
              Text("+ Photo / GIF")
            }
            OutlinedButton(
              onClick = onPickCustomVideoClick,
              modifier = Modifier.weight(1f),
            ) {
              Text("+ Video")
            }
          }

          Button(
            onClick = onToggleThemeCreator,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(if (showThemeCreator) "Close Gradient Creator" else "+ New Custom Gradient")
          }

          if (!bgMediaStatus.isNullOrBlank()) {
            Text(
              text = bgMediaStatus,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }

          if (showThemeCreator) {
            CustomGradientCreator(onSave = onAddCustomGradient)
          }

          HorizontalDivider()

          SettingToggleRow(
            title = "Fast typing mode",
            subtitle = "Instant multi-touch commit on touch-down (turn off to slide between keys before lifting)",
            checked = settings.fastTypingMode,
            onCheckedChange = { onSettingsChange(settings.copy(fastTypingMode = it)) },
          )
          SettingToggleRow(
            title = "Key preview popup",
            subtitle = "Show floating letter above pressed key (off by default for max speed)",
            checked = settings.keyPopupEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(keyPopupEnabled = it)) },
          )
          SettingToggleRow(
            title = "Word suggestions",
            subtitle = "30,000-word dictionary with context prediction",
            checked = settings.suggestionsEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(suggestionsEnabled = it)) },
          )
          SettingToggleRow(
            title = "Auto-correct typos",
            subtitle = "Fixes typos like \"whot\" → \"what\" (Backspace undoes & remembers)",
            checked = settings.autoCorrectEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(autoCorrectEnabled = it)) },
          )
          SettingToggleRow(
            title = "Number row",
            subtitle = "Show 1–0 above the letter keys",
            checked = settings.showNumberRow,
            onCheckedChange = { onSettingsChange(settings.copy(showNumberRow = it)) },
          )
          SettingToggleRow(
            title = "Haptic feedback",
            subtitle = "Subtle vibration on key press",
            checked = settings.hapticsEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(hapticsEnabled = it)) },
          )
          SettingToggleRow(
            title = "Key press sound",
            subtitle = "Play click audio when typing",
            checked = settings.soundEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(soundEnabled = it)) },
          )
          SettingToggleRow(
            title = "Auto-capitalization",
            subtitle = "Capitalize the start of sentences",
            checked = settings.autoCapEnabled,
            onCheckedChange = { onSettingsChange(settings.copy(autoCapEnabled = it)) },
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardHeightCard(
  settings: KeyboardSettings,
  onSettingsChange: (KeyboardSettings) -> Unit,
) {
  val screenHeightDp = LocalConfiguration.current.screenHeightDp.coerceAtLeast(480)
  val percent = settings.clampedHeightPercent
  val estimatedKbDp = settings.estimatedTotalHeightDp()
  val screenCoveragePercent = ((estimatedKbDp / screenHeightDp.toFloat()) * 100f).toInt().coerceIn(15, 75)
  val coverageFraction = (screenCoveragePercent / 100f).coerceIn(0.18f, 0.72f)

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(20.dp),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Keyboard Size & Height",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        if (percent != 100) {
          TextButton(
            onClick = {
              onSettingsChange(
                settings.copy(
                  keyboardHeightPercent = 100,
                  keyHeightMode = KeyHeightMode.NORMAL,
                )
              )
            },
          ) {
            Text("Reset")
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // Mini phone silhouette preview showing how much of the screen the keyboard covers
        Box(
          modifier = Modifier
            .width(46.dp)
            .height(88.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(9.dp)),
        ) {
          Box(
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .fillMaxWidth()
              .height((88f * coverageFraction).dp)
              .clip(RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp, topStart = 4.dp, topEnd = 4.dp))
              .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
          )
        }

        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "$percent% height • ~$screenCoveragePercent% of screen",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
          )
          Text(
            text = "Key row: ${settings.effectiveRowHeightDp()} dp • Estimated total: ~$estimatedKbDp dp",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Slider(
            value = percent.toFloat(),
            onValueChange = { raw ->
              val rounded = ((raw / 2f).let { kotlin.math.round(it) } * 2f).toInt()
                .coerceIn(KeyboardSettings.MIN_HEIGHT_PERCENT, KeyboardSettings.MAX_HEIGHT_PERCENT)
              if (rounded != percent) {
                onSettingsChange(
                  settings.copy(
                    keyboardHeightPercent = rounded,
                    keyHeightMode = KeyHeightMode.closestForPercent(rounded),
                  )
                )
              }
            },
            valueRange = KeyboardSettings.MIN_HEIGHT_PERCENT.toFloat()..KeyboardSettings.MAX_HEIGHT_PERCENT.toFloat(),
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        KeyHeightMode.entries.forEach { preset ->
          FilterChip(
            selected = kotlin.math.abs(percent - preset.scalePercent) <= 2,
            onClick = {
              onSettingsChange(
                settings.copy(
                  keyboardHeightPercent = preset.scalePercent,
                  keyHeightMode = preset,
                )
              )
            },
            label = { Text("${preset.label} (${preset.scalePercent}%)") },
          )
        }
      }

      Text(
        text = "Resizes the keys, suggestion bar, and Emoji / Fonts / Clipboard panels together. Tap \"Try Your Keyboard\" above to test immediately.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavedStickersCard(
  stickers: List<StickerEntry>,
  status: String?,
  onAddClick: () -> Unit,
  onDeleteClick: (String) -> Unit,
) {
  val context = LocalContext.current
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(20.dp),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "My Stickers (${stickers.size})",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Button(onClick = onAddClick) {
          Text("+ Add Stickers")
        }
      }
      Text(
        text = "Save PNG, transparent WebP, GIF, or photo stickers — or Share any image from WhatsApp, Telegram, or Gallery → \"Save to QuickKeys Stickers\". Open QuickKeys' peeling Sticker icon for both your Saved stickers and the Online pack (github.com/blox666/quickkeys-stickers).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (status != null) {
        Text(
          text = status,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      if (stickers.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(vertical = 20.dp, horizontal = 12.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "No stickers saved yet. Tap \"+ Add Stickers\" to pick images or GIFs from your gallery.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          stickers.forEach { entry ->
            val file = remember(entry.id, entry.fileName) {
              StickerStore.fileFor(context.filesDir, entry)
            }
            var bmp by remember(entry.id) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(entry.id, file.lastModified()) {
              bmp = withContext(Dispatchers.IO) { decodeStickerPreview(file.absolutePath, 180) }
            }
            Box(
              modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
              contentAlignment = Alignment.Center,
            ) {
              val loaded = bmp
              if (loaded != null) {
                Image(
                  bitmap = loaded.asImageBitmap(),
                  contentDescription = "Saved sticker",
                  contentScale = ContentScale.Fit,
                  modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
                )
              }
              Box(
                modifier = Modifier
                  .align(Alignment.TopEnd)
                  .padding(3.dp)
                  .size(20.dp)
                  .clip(CircleShape)
                  .background(Color.Black.copy(alpha = 0.68f))
                  .clickable { onDeleteClick(entry.id) },
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "✕",
                  color = Color.White,
                  style = MaterialTheme.typography.labelSmall,
                )
              }
            }
          }
        }
      }
    }
  }
}

private fun decodeStickerPreview(path: String, maxSizePx: Int): Bitmap? = try {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(path, bounds)
  var sample = 1
  while (bounds.outWidth / sample > maxSizePx || bounds.outHeight / sample > maxSizePx) {
    sample *= 2
  }
  val opts = BitmapFactory.Options().apply { inSampleSize = sample }
  BitmapFactory.decodeFile(path, opts)
} catch (_: Exception) {
  null
}

@Composable
private fun ThemeSwatchChip(
  label: String,
  colors: List<Color>,
  selected: Boolean,
  onClick: () -> Unit,
  onDelete: (() -> Unit)? = null,
) {
  val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(14.dp))
      .background(Brush.horizontalGradient(colors))
      .border(if (selected) 2.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    val isLight = colors.firstOrNull()?.let {
      (0.299f * it.red + 0.587f * it.green + 0.114f * it.blue) > 0.65f
    } ?: false
    val fg = if (isLight) Color(0xFF1A1D23) else Color.White
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      color = fg,
    )
    if (onDelete != null) {
      Text(
        text = "✕",
        style = MaterialTheme.typography.labelMedium,
        color = fg.copy(alpha = 0.85f),
        modifier = Modifier.clickable(onClick = onDelete),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomGradientCreator(
  onSave: (String, Int, Int, Int, Int) -> Unit,
) {
  var name by remember { mutableStateOf("My Glow") }
  var colorCount by remember { mutableStateOf(3) }
  var selectedSlot by remember { mutableStateOf(0) }

  // Store each slot as HSV so dragging on the spectrum keeps hue/sat/val smooth and exact
  var hue0 by remember { mutableStateOf(165f) }
  var sat0 by remember { mutableStateOf(1f) }
  var val0 by remember { mutableStateOf(0.95f) }

  var hue1 by remember { mutableStateOf(285f) }
  var sat1 by remember { mutableStateOf(0.88f) }
  var val1 by remember { mutableStateOf(0.92f) }

  var hue2 by remember { mutableStateOf(200f) }
  var sat2 by remember { mutableStateOf(0.95f) }
  var val2 by remember { mutableStateOf(0.98f) }

  fun hsvToInt(h: Float, s: Float, v: Float): Int =
    android.graphics.Color.HSVToColor(floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))

  fun setSlotFromColor(slot: Int, argb: Int) {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    when (slot) {
      0 -> { hue0 = hsv[0]; sat0 = hsv[1]; val0 = hsv[2] }
      1 -> { hue1 = hsv[0]; sat1 = hsv[1]; val1 = hsv[2] }
      else -> { hue2 = hsv[0]; sat2 = hsv[1]; val2 = hsv[2] }
    }
  }

  val activeHue = when (selectedSlot) {
    0 -> hue0
    1 -> hue1
    else -> hue2
  }
  val activeSat = when (selectedSlot) {
    0 -> sat0
    1 -> sat1
    else -> sat2
  }
  val activeVal = when (selectedSlot) {
    0 -> val0
    1 -> val1
    else -> val2
  }

  fun updateActiveHsv(h: Float = activeHue, s: Float = activeSat, v: Float = activeVal) {
    when (selectedSlot) {
      0 -> { hue0 = h; sat0 = s; val0 = v }
      1 -> { hue1 = h; sat1 = s; val1 = v }
      else -> { hue2 = h; sat2 = s; val2 = v }
    }
  }

  val c0 = hsvToInt(hue0, sat0, val0)
  val c1 = hsvToInt(hue1, sat1, val1)
  val c2 = if (colorCount == 3) {
    hsvToInt(hue2, sat2, val2)
  } else {
    // Smooth mid-blend between Color 1 and Color 2 so 2-color themes still flow seamlessly
    android.graphics.Color.rgb(
      (android.graphics.Color.red(c0) + android.graphics.Color.red(c1)) / 2,
      (android.graphics.Color.green(c0) + android.graphics.Color.green(c1)) / 2,
      (android.graphics.Color.blue(c0) + android.graphics.Color.blue(c1)) / 2,
    )
  }
  val activeArgb = hsvToInt(activeHue, activeSat, activeVal)
  val hexText = remember(activeArgb) {
    String.format("#%06X", 0xFFFFFF and activeArgb)
  }

  val presets = remember {
    listOf(
      "Neon Mint" to Triple(0xFF00F5A0.toInt(), 0xFF7B2CBF.toInt(), 0xFF00D9F5.toInt()),
      "Hyper Pink" to Triple(0xFFFF007F.toInt(), 0xFF7928CA.toInt(), 0xFF00F0FF.toInt()),
      "Gold Rush" to Triple(0xFFFFB703.toInt(), 0xFFFB8500.toInt(), 0xFFFF006E.toInt()),
      "Ice Storm" to Triple(0xFF00B4D8.toInt(), 0xFF3A86FF.toInt(), 0xFFCAF0F8.toInt()),
      "Blood Moon" to Triple(0xFFE5383B.toInt(), 0xFF660708.toInt(), 0xFFFF6D00.toInt()),
      "Emerald Sky" to Triple(0xFF2EC4B6.toInt(), 0xFF3A86FF.toInt(), 0xFF00F5D4.toInt()),
    )
  }

  // Smooth live animated preview mimicking Aurora/Cyber drifting orbs
  val transition = rememberInfiniteTransition(label = "customGradientPreview")
  val phase by transition.animateFloat(
    initialValue = 0f,
    targetValue = (2.0 * kotlin.math.PI).toFloat(),
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 6500, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "phase",
  )

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(MaterialTheme.colorScheme.surfaceVariant)
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    OutlinedTextField(
      value = name,
      onValueChange = { name = it },
      label = { Text("Theme name") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )

    // 2 vs 3 colors toggle
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FilterChip(
        selected = colorCount == 2,
        onClick = {
          colorCount = 2
          if (selectedSlot > 1) selectedSlot = 1
        },
        label = { Text("2 Colors") },
      )
      FilterChip(
        selected = colorCount == 3,
        onClick = { colorCount = 3 },
        label = { Text("3 Colors") },
      )
      Spacer(modifier = Modifier.weight(1f))
      Text(
        text = hexText,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // Color slot selector chips
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val slotColors = if (colorCount == 3) listOf(c0, c1, c2) else listOf(c0, c1)
      slotColors.forEachIndexed { idx, argb ->
        val isSelected = selectedSlot == idx
        Row(
          modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(
              if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
              else MaterialTheme.colorScheme.surface
            )
            .border(
              width = if (isSelected) 2.dp else 1.dp,
              color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
              shape = RoundedCornerShape(10.dp),
            )
            .clickable { selectedSlot = idx }
            .padding(horizontal = 8.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(
            modifier = Modifier
              .size(20.dp)
              .clip(CircleShape)
              .background(Color(argb))
              .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
          )
          Text(
            text = "Color ${idx + 1}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
          )
        }
      }
    }

    // 2D Saturation / Brightness Spectrum Pad for the selected color
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(140.dp)
        .clip(RoundedCornerShape(12.dp))
        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
        .pointerInput(selectedSlot) {
          detectTapGestures { offset ->
            val s = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
            val v = (1f - offset.y / size.height.toFloat()).coerceIn(0f, 1f)
            updateActiveHsv(s = s, v = v)
          }
        }
        .pointerInput(selectedSlot) {
          detectDragGestures { change, _ ->
            change.consume()
            val s = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
            val v = (1f - change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
            updateActiveHsv(s = s, v = v)
          }
        },
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val pureHue = Color(hsvToInt(activeHue, 1f, 1f))
        // Left (white) -> Right (pure selected hue)
        drawRect(
          brush = Brush.horizontalGradient(listOf(Color.White, pureHue)),
        )
        // Top (transparent) -> Bottom (black)
        drawRect(
          brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
        )
        // Thumb indicator
        val tx = (activeSat * size.width).coerceIn(0f, size.width)
        val ty = ((1f - activeVal) * size.height).coerceIn(0f, size.height)
        drawCircle(color = Color.Black.copy(alpha = 0.55f), radius = 12.dp.toPx(), center = Offset(tx, ty))
        drawCircle(color = Color(activeArgb), radius = 9.dp.toPx(), center = Offset(tx, ty))
        drawCircle(color = Color.White, radius = 10.dp.toPx(), center = Offset(tx, ty), style = Stroke(width = 2.dp.toPx()))
      }
    }

    // Rainbow Hue Spectrum Bar
    val hueColors = remember {
      listOf(
        Color.Red,
        Color(0xFFFFFF00),
        Color.Green,
        Color.Cyan,
        Color.Blue,
        Color.Magenta,
        Color.Red,
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(28.dp)
        .clip(RoundedCornerShape(14.dp))
        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
        .pointerInput(selectedSlot) {
          detectTapGestures { offset ->
            val h = ((offset.x / size.width.toFloat()).coerceIn(0f, 1f)) * 360f
            updateActiveHsv(h = h)
          }
        }
        .pointerInput(selectedSlot) {
          detectDragGestures { change, _ ->
            change.consume()
            val h = ((change.position.x / size.width.toFloat()).coerceIn(0f, 1f)) * 360f
            updateActiveHsv(h = h)
          }
        },
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(brush = Brush.horizontalGradient(hueColors))
        val tx = ((activeHue / 360f).coerceIn(0f, 1f)) * size.width
        val cy = size.height / 2f
        drawCircle(color = Color.Black.copy(alpha = 0.45f), radius = 11.dp.toPx(), center = Offset(tx, cy))
        drawCircle(color = Color(hsvToInt(activeHue, 1f, 1f)), radius = 8.dp.toPx(), center = Offset(tx, cy))
        drawCircle(color = Color.White, radius = 9.dp.toPx(), center = Offset(tx, cy), style = Stroke(width = 2.dp.toPx()))
      }
    }

    // Live flowing preview matching Aurora/Cyber motion across the keyboard
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(62.dp)
        .clip(RoundedCornerShape(12.dp)),
      contentAlignment = Alignment.Center,
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val s1 = kotlin.math.sin(phase)
        val cCos = kotlin.math.cos(phase)
        val colA = Color(c0)
        val colB = Color(c1)
        val colC = Color(c2)

        drawRect(
          brush = Brush.linearGradient(
            colors = listOf(colA.copy(alpha = 0.85f), colB.copy(alpha = 0.85f), colC.copy(alpha = 0.85f)),
            start = Offset(w * (0.1f + 0.3f * s1), 0f),
            end = Offset(w * (0.9f - 0.3f * s1), h),
          ),
        )
        drawCircle(
          brush = Brush.radialGradient(
            colors = listOf(colA.copy(alpha = 0.88f), Color.Transparent),
            center = Offset(w * (0.22f + 0.28f * s1), h * (0.35f + 0.25f * cCos)),
            radius = w * 0.48f,
          ),
          radius = w * 0.48f,
          center = Offset(w * (0.22f + 0.28f * s1), h * (0.35f + 0.25f * cCos)),
        )
        drawCircle(
          brush = Brush.radialGradient(
            colors = listOf(colB.copy(alpha = 0.88f), Color.Transparent),
            center = Offset(w * (0.78f + 0.22f * cCos), h * (0.65f + 0.22f * s1)),
            radius = w * 0.48f,
          ),
          radius = w * 0.48f,
          center = Offset(w * (0.78f + 0.22f * cCos), h * (0.65f + 0.22f * s1)),
        )
        drawCircle(
          brush = Brush.radialGradient(
            colors = listOf(colC.copy(alpha = 0.78f), Color.Transparent),
            center = Offset(w * (0.50f + 0.32f * kotlin.math.sin(phase + 2f)), h * 0.5f),
            radius = w * 0.42f,
          ),
          radius = w * 0.42f,
          center = Offset(w * (0.50f + 0.32f * kotlin.math.sin(phase + 2f)), h * 0.5f),
        )
        drawRect(color = Color(0x45080B14))
      }
      Text(
        text = "Live Animated Preview",
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
      )
    }

    // Quick preset starting points
    Text(
      text = "Quick presets (tap to load & customize)",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      presets.forEach { (presetName, triple) ->
        ThemeSwatchChip(
          label = presetName,
          colors = listOf(Color(triple.first), Color(triple.second), Color(triple.third)),
          selected = false,
          onClick = {
            name = presetName
            colorCount = 3
            setSlotFromColor(0, triple.first)
            setSlotFromColor(1, triple.second)
            setSlotFromColor(2, triple.third)
          },
        )
      }
    }

    Button(
      onClick = {
        val cleanName = name.trim().ifEmpty { "My Glow" }
        onSave(cleanName, c0, c1, c2, c1)
      },
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text("Save & Apply Animated Gradient")
    }
  }
}

private fun swatchColorsFor(mode: KeyboardThemeMode): List<Color> = when (mode) {
  KeyboardThemeMode.SYSTEM -> listOf(Color(0xFF2B303A), Color(0xFFCBD3DF))
  KeyboardThemeMode.LIGHT -> listOf(Color(0xFFE6EAF0), Color(0xFFFFFFFF))
  KeyboardThemeMode.DARK -> listOf(Color(0xFF14171D), Color(0xFF2B303A))
  KeyboardThemeMode.OCEAN -> listOf(Color(0xFF0C1B2A), Color(0xFF00B4D8))
  KeyboardThemeMode.AURORA -> listOf(Color(0xFF06131D), Color(0xFF00F5D4), Color(0xFF7B2CBF))
  KeyboardThemeMode.CYBERPUNK -> listOf(Color(0xFF14002E), Color(0xFFFF2E93), Color(0xFF00F0FF))
  KeyboardThemeMode.LAVA -> listOf(Color(0xFF190404), Color(0xFFFF3D00), Color(0xFFFFAB00))
  KeyboardThemeMode.GALAXY -> listOf(Color(0xFF050414), Color(0xFF6200EA), Color(0xFF0091EA))
  KeyboardThemeMode.RGB_WAVE -> listOf(Color(0xFFFF006E), Color(0xFF8338EC), Color(0xFF00E5FF))
  KeyboardThemeMode.MATRIX -> listOf(Color(0xFF020A05), Color(0xFF00E676), Color(0xFF043B1B))
  KeyboardThemeMode.FIREFLIES -> listOf(Color(0xFF041214), Color(0xFF0B2A26), Color(0xFFFFD54F))
  KeyboardThemeMode.CUSTOM -> listOf(Color(0xFF4F46E5), Color(0xFF06B6D4))
}

@Composable
private fun StatusRow(label: String, active: Boolean) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(10.dp)
        .clip(CircleShape)
        .background(if (active) Color(0xFF2E7D32) else Color(0xFF9E9E9E)),
    )
    Text(
      text = if (active) "$label (Ready)" else "$label (Pending)",
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}

@Composable
private fun SettingToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

private fun isQuickKeysEnabled(context: Context): Boolean {
  val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
  val component = ComponentName(context, QuickKeysImeService::class.java)
  return imm.enabledInputMethodList.any { it.component == component }
}

private fun isQuickKeysSelected(context: Context): Boolean {
  val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
  val component = ComponentName(context, QuickKeysImeService::class.java).flattenToShortString()
  return current == component
}

private fun hasMicPermission(context: Context): Boolean =
  ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
    PackageManager.PERMISSION_GRANTED

private fun readClipboardText(context: Context): String? = try {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
  cm.primaryClip?.getItemAt(0)?.text?.toString()
} catch (_: Exception) {
  null
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MainScreenPreview() {
  QuickKeysTheme {
    QuickKeysHomeContent(
      isEnabled = true,
      isSelected = false,
      isMicGranted = false,
      settings = KeyboardSettings(),
      testText = "",
      maskedAiKey = null,
      clipboardCandidateKey = null,
      aiKeyInput = "",
      aiStatus = null,
      isValidatingAi = false,
      onTestTextChange = {},
      onEnableClick = {},
      onSelectClick = {},
      onRequestMicClick = {},
      onOpenAiStudioClick = {},
      onUseClipboardKeyClick = {},
      onAiKeyInputChange = {},
      onConnectAiKeyClick = {},
      onDisconnectAiClick = {},
      onSettingsChange = {},
    )
  }
}
