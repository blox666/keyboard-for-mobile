package com.example.quickkeys.ime

import android.Manifest
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.example.quickkeys.MainActivity
import com.example.quickkeys.QuickSearchActivity
import com.example.quickkeys.R
import com.example.quickkeys.StickerPickerActivity
import com.example.quickkeys.ai.AiKeyStore
import com.example.quickkeys.ai.AiResult
import com.example.quickkeys.ai.AiRewriteAction
import com.example.quickkeys.ai.GeminiClient
import com.example.quickkeys.ai.OfflineTranslator
import com.example.quickkeys.settings.CustomGradientTheme
import com.example.quickkeys.settings.KeyboardPreferences
import com.example.quickkeys.settings.KeyboardSettings
import com.example.quickkeys.settings.KeyboardThemeMode
import java.io.File
import java.text.BreakIterator
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class QuickKeysImeService : InputMethodService() {
  private enum class TopBarMode {
    DIALPAD_OTP,
    QUICK_ICONS,
    SUGGESTIONS,
    SAVE_CLIPBOARD_IMAGE,
    KLIPY_SEARCH_INPUT,
    OPTIONS,
    FONTS,
    CLIPBOARD,
    STICKERS,
    AI_MENU,
    DELETE_SUGGESTION,
    STATUS,
  }

  private lateinit var keyboardPrefs: KeyboardPreferences
  private lateinit var sharedPrefs: SharedPreferences
  private lateinit var audioManager: AudioManager
  private lateinit var clipboardManager: ClipboardManager
  private lateinit var aiKeyStore: AiKeyStore
  private lateinit var offlineTranslator: OfflineTranslator
  private lateinit var voiceHelper: VoiceInputHelper

  private var settings = KeyboardSettings()
  private var mode = KeyboardMode.ALPHA
  private var shiftState = ShiftState.OFF
  private var currentEnterAction = EditorInfo.IME_ACTION_NONE
  private var currentIsPhoneField = false
  private var isAwaitingOtp = false
  private var pendingOtpAfterPermission = false
  private var otpStatusMessage: String? = null
  private val otpTimeoutRunnable = Runnable {
    if (isAwaitingOtp) {
      stopOtpWait("No OTP received yet. Tap to retry")
    }
  }
  private val clearOtpStatusRunnable = Runnable {
    otpStatusMessage = null
    if (mode == KeyboardMode.DIALPAD && !isServiceDestroyed) {
      refreshTopBarIfNeeded(force = true)
    }
  }
  private var isOptionsMenuOpen = false
  private var isFontsPanelOpen = false
  private var isClipboardPanelOpen = false
  private var isStickersPanelOpen = false
  private var stickersReopenDeadlineMs = 0L
  private var isAiMenuOpen = false
  private var isAtSentenceStart = true
  private var pendingDeleteSuggestion: String? = null
  private enum class StickerTab {
    SAVED,
    STICKERS,
    GIFS,
    MEMES,
  }

  private var pendingDeleteStickerId: String? = null
  private var pendingSaveOnlineSticker: OnlineStickerEntry? = null
  private var pendingSaveKlipyItem: KlipyItem? = null
  private var activeStickerTab: StickerTab = StickerTab.SAVED
  private var hasPickedStickersTab = false
  private var activeKlipyQuery: String = ""
  private var isKlipySearchTyping = false
  private var klipySearchDraft: String = ""
  private var isLoadingOnlineManifest = false
  private var isLoadingKlipy = false
  private var onlineStickers: List<OnlineStickerEntry> = emptyList()
  private var onlineStickersError: String? = null
  private var klipyStickers: List<KlipyItem> = emptyList()
  private var klipyGifs: List<KlipyItem> = emptyList()
  private var klipyMemes: List<KlipyItem> = emptyList()
  private var klipySearchResults: List<KlipyItem> = emptyList()
  private var klipyError: String? = null
  private var pendingClipboardImageUri: Uri? = null
  private var pendingClipboardImageMime: String? = null
  private var pendingClipboardImageKey: String? = null
  private var dismissedClipboardImageKey: String? = null
  private var lastStatusMessage: String? = null
  private var lastRewriteUndo: Pair<String, String>? = null
  private var activeTopBarMode: TopBarMode? = null

  private var rootFrame: FrameLayout? = null
  private var animatedBgView: AnimatedBackgroundView? = null
  private var videoBgView: VideoBackgroundView? = null
  private var rootContainer: LinearLayout? = null
  private var topBarContainer: LinearLayout? = null
  private var suggestionLeftView: TextView? = null
  private var suggestionCenterView: TextView? = null
  private var suggestionRightView: TextView? = null
  private var keyboardView: FastKeyboardView? = null
  private var emojiPanelView: View? = null
  private var selectedEmojiCategoryId: String = "smileys"
  private val filteredEmojiCache = HashMap<String, List<String>>()
  private val emojiCheckPaint by lazy { Paint().apply { textSize = dpF(25f) } }
  private var optionsPanelView: View? = null
  private var fontsPanelView: View? = null
  private var clipboardPanelView: View? = null
  private var stickersPanelView: View? = null
  private val stickerThumbCache = LruCache<String, Bitmap>(28)
  private var currentSuggestions = SuggestionBarItems()

  private val mainHandler = Handler(Looper.getMainLooper())
  private val suggestionExecutor = Executors.newSingleThreadExecutor()
  private val aiExecutor = Executors.newSingleThreadExecutor()
  private val networkExecutor = Executors.newFixedThreadPool(3)
  private val suggestionRequestId = AtomicInteger(0)
  @Volatile private var isServiceDestroyed = false
  @Volatile private var suggestionEngine: SuggestionEngine? = null
  private val learningFile by lazy { UserLearningStore.fileFor(filesDir) }
  private val clipboardFile by lazy { ClipboardHistoryStore.fileFor(filesDir) }
  private val clipboardHistory = ClipboardHistory()
  private var lastKnownResetNonce = 0L

  private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
    captureCurrentClip(refreshUi = true)
  }

  private var lastShiftTapTime = 0L
  private var lastSpaceTapTime = 0L
  private var lastKeyCommitMs = 0L
  private var bottomInsetPx = 0

  private data class AutoCorrectUndo(
    val originalWord: String,
    val correctedWord: String,
    val trigger: String,
  )

  private var pendingUndo: AutoCorrectUndo? = null
  private var pendingUndoSetAtMs = 0L
  private var lastCorrectionOriginal: String? = null
  private var wordsSinceLastCorrection = 0

  private val saveLearningRunnable = Runnable {
    persistLearningAsync()
  }

  private val clearStatusRunnable = Runnable {
    lastStatusMessage = null
    refreshTopBarIfNeeded(force = true)
  }

  private val refreshSuggestionsRunnable = Runnable {
    runSuggestionLookupAsync()
  }

  private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
    if (key == "learning_reset_nonce") {
      val nonce = sharedPrefs.getLong("learning_reset_nonce", 0L)
      if (nonce != lastKnownResetNonce) {
        lastKnownResetNonce = nonce
        suggestionEngine?.clearLearningData()
        scheduleSuggestionRefresh(delayMs = 0L)
      }
      return@OnSharedPreferenceChangeListener
    }
    if (key == KeyboardPreferences.KEY_RECENT_EMOJIS) {
      return@OnSharedPreferenceChangeListener
    }
    if (key == StickerStore.PREF_STICKERS_NONCE) {
      stickerThumbCache.evictAll()
      if (isStickersPanelOpen) applyFullUiState()
      return@OnSharedPreferenceChangeListener
    }
    if (key == StickerStore.PREF_STICKERS_REOPEN_AT) {
      val requestedAt = sharedPrefs.getLong(StickerStore.PREF_STICKERS_REOPEN_AT, 0L)
      if (requestedAt > 0L && System.currentTimeMillis() - requestedAt in 0L..5000L) {
        stickersReopenDeadlineMs = System.currentTimeMillis() + 5000L
        stickerThumbCache.evictAll()
        isStickersPanelOpen = true
        applyFullUiState()
      }
      return@OnSharedPreferenceChangeListener
    }
    settings = keyboardPrefs.load()
    applyFullUiState()
  }

  private val keyboardListener = object : FastKeyboardView.Listener {
    override fun onTouchDownFeedback(anchorView: View) {
      triggerFeedback(anchorView)
    }

    override fun onKeyPress(spec: KeySpec, anchorView: View) {
      handleKeyAction(spec)
    }

    override fun onBackspaceDown(anchorView: View) {
      if (!tryUndoAutoCorrectOnBackspace()) {
        handleBackspace()
      }
    }

    override fun onBackspaceRepeat() {
      handleBackspace()
    }

    override fun onSpaceTap() {
      handleSpaceTap()
    }

    override fun onCursorMove(steps: Int) {
      moveCursorBy(steps)
    }
  }

  override fun onCreate() {
    super.onCreate()
    keyboardPrefs = KeyboardPreferences(this)
    sharedPrefs = getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
    audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboardHistory.replaceWith(ClipboardHistoryStore.load(clipboardFile))
    captureCurrentClip(refreshUi = false)
    clipboardManager.addPrimaryClipChangedListener(primaryClipListener)
    aiKeyStore = AiKeyStore(this)
    offlineTranslator = OfflineTranslator()
    voiceHelper = VoiceInputHelper(
      context = this,
      onStatus = { msg -> showTransientStatus(msg, autoClearMs = 3500L) },
      onTextResult = { spoken ->
        val ic = currentInputConnection ?: return@VoiceInputHelper
        ic.commitText("$spoken ", 1)
        isAtSentenceStart = false
        showTransientStatus("Inserted voice text", autoClearMs = 1500L)
        scheduleSuggestionRefresh(delayMs = 0L)
      },
      onFinished = {
        mainHandler.post { refreshTopBarIfNeeded(force = true) }
      },
    )
    settings = keyboardPrefs.load()
    lastKnownResetNonce = sharedPrefs.getLong("learning_reset_nonce", 0L)
    sharedPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
    onlineStickers = OnlineStickerClient.loadCachedManifest(filesDir)
    klipyStickers = KlipyClient.loadCachedTrending(filesDir, KlipyClient.KIND_STICKER)
    klipyGifs = KlipyClient.loadCachedTrending(filesDir, KlipyClient.KIND_GIF)
    klipyMemes = KlipyClient.loadCachedTrending(filesDir, KlipyClient.KIND_MEME)
    loadDictionaryAsync()
  }

  private fun submitTask(executor: ExecutorService, task: () -> Unit) {
    if (isServiceDestroyed || executor.isShutdown) return
    try {
      executor.execute(task)
    } catch (_: RejectedExecutionException) {
      // Service is shutting down; ignore late background work
    }
  }

  private fun loadDictionaryAsync() {
    submitTask(suggestionExecutor) {
      try {
        val engine = assets.open("en_words.txt").use { wordsStream ->
          assets.open("en_bigrams.txt").use { bigramsStream ->
            assets.open("slang_shortcuts.txt").use { shortcutsStream ->
              SuggestionEngine.fromStreams(wordsStream, bigramsStream, shortcutsStream)
            }
          }
        }
        engine.loadSuppressedWords(keyboardPrefs.loadSuppressedWords())
        engine.loadLearningData(UserLearningStore.load(learningFile))
        suggestionEngine = engine
        mainHandler.post {
          if (!isServiceDestroyed) {
            scheduleSuggestionRefresh(delayMs = 0L)
          }
        }
      } catch (e: Exception) {
        android.util.Log.e("QuickKeys", "Failed to load suggestion dictionary", e)
      }
    }
  }

  private fun scheduleSaveLearning() {
    if (isServiceDestroyed) return
    mainHandler.removeCallbacks(saveLearningRunnable)
    mainHandler.postDelayed(saveLearningRunnable, SAVE_LEARNING_DEBOUNCE_MS)
  }

  private fun persistLearningAsync() {
    val engine = suggestionEngine ?: return
    val snapshot = engine.exportLearningData()
    submitTask(suggestionExecutor) {
      UserLearningStore.save(learningFile, snapshot)
    }
  }

  override fun onDestroy() {
    isServiceDestroyed = true
    mainHandler.removeCallbacks(refreshSuggestionsRunnable)
    mainHandler.removeCallbacks(clearStatusRunnable)
    mainHandler.removeCallbacks(saveLearningRunnable)
    mainHandler.removeCallbacks(otpTimeoutRunnable)
    mainHandler.removeCallbacks(clearOtpStatusRunnable)
    OtpNotificationListenerService.stopWaiting()
    isAwaitingOtp = false
    try {
      clipboardManager.removePrimaryClipChangedListener(primaryClipListener)
    } catch (_: Exception) {
      // Ignore if listener was already removed
    }
    ClipboardHistoryStore.save(clipboardFile, clipboardHistory.snapshot())
    suggestionEngine?.let { UserLearningStore.save(learningFile, it.exportLearningData()) }
    voiceHelper.destroy()
    offlineTranslator.close()
    stickerThumbCache.evictAll()
    videoBgView?.releasePlayer()
    keyboardView?.cancelAllPointers()
    sharedPrefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
    // Call super.onDestroy() before shutting down executors because InputMethodService.onDestroy()
    // triggers onFinishInputView().
    super.onDestroy()
    suggestionExecutor.shutdownNow()
    aiExecutor.shutdownNow()
    networkExecutor.shutdownNow()
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    applyFullUiState()
  }

  override fun onCreateInputView(): View {
    // Clear cached child view references whenever Android recreates the input view so
    // the top bar and panels are always attached to the new rootContainer.
    topBarContainer = null
    suggestionLeftView = null
    suggestionCenterView = null
    suggestionRightView = null
    emojiPanelView = null
    optionsPanelView = null
    fontsPanelView = null
    clipboardPanelView = null
    stickersPanelView = null
    activeTopBarMode = null

    val bgView = AnimatedBackgroundView(this).apply {
      layoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      )
    }

    val container = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      clipChildren = false
      clipToPadding = false
      setBackgroundColor(Color.TRANSPARENT)
      layoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    // Measure content (container) first and lock the animated & video backgrounds to its EXACT height
    // so the keyboard never stretches or glides upward on any Android version.
    val vidView = VideoBackgroundView(this)
    val frame = object : FrameLayout(this) {
      override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val childWidthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        container.measure(childWidthSpec, childHeightSpec)
        val exactHeight = container.measuredHeight
        bgView.measure(
          MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
          MeasureSpec.makeMeasureSpec(exactHeight, MeasureSpec.EXACTLY),
        )
        vidView.measure(
          MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
          MeasureSpec.makeMeasureSpec(exactHeight, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, exactHeight)
      }
    }.apply {
      clipChildren = false
      clipToPadding = false
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    videoBgView?.releasePlayer()
    animatedBgView = bgView
    videoBgView = vidView
    frame.addView(bgView)
    frame.addView(vidView)

    ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
      val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
      if (navBars.bottom != bottomInsetPx) {
        bottomInsetPx = navBars.bottom
        applyRootPadding(view)
      }
      insets
    }

    rootFrame = frame
    rootContainer = container
    frame.addView(container)

    val kbView = FastKeyboardView(this).apply {
      listener = keyboardListener
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }
    keyboardView = kbView

    container.addView(kbView)
    applyFullUiState()
    return frame
  }

  override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
    super.onStartInputView(editorInfo, restarting)
    settings = keyboardPrefs.load()
    val isNumeric = isNumericField(editorInfo)
    currentIsPhoneField = isPhoneField(editorInfo)
    mode = if (isNumeric) KeyboardMode.DIALPAD else KeyboardMode.ALPHA
    if (mode == KeyboardMode.DIALPAD && pendingOtpAfterPermission &&
      OtpNotificationListenerService.isNotificationAccessEnabled(this)
    ) {
      pendingOtpAfterPermission = false
      startOtpWait(refreshUi = false)
    } else if (!isNumeric && isAwaitingOtp) {
      stopOtpWait(null, refreshUi = false)
    }
    isOptionsMenuOpen = false
    isFontsPanelOpen = false
    isClipboardPanelOpen = false
    val shouldReopenStickers = !isNumeric && System.currentTimeMillis() < stickersReopenDeadlineMs
    isStickersPanelOpen = shouldReopenStickers
    isKlipySearchTyping = false
    if (shouldReopenStickers) {
      stickerThumbCache.evictAll()
    }
    isAiMenuOpen = false
    captureCurrentClip(refreshUi = false)
    pendingDeleteSuggestion = null
    pendingDeleteStickerId = null
    lastStatusMessage = null
    lastRewriteUndo = null
    pendingUndo = null
    pendingUndoSetAtMs = 0L
    lastCorrectionOriginal = null
    wordsSinceLastCorrection = 0
    currentEnterAction = extractImeAction(editorInfo)
    updateAutoCap(editorInfo)
    isAtSentenceStart = detectSentenceStart()
    applyFullUiState()
    if (mode != KeyboardMode.DIALPAD) {
      scheduleSuggestionRefresh(delayMs = 0L)
    }
  }

  override fun onUpdateSelection(
    oldSelStart: Int,
    oldSelEnd: Int,
    newSelStart: Int,
    newSelEnd: Int,
    candidatesStart: Int,
    candidatesEnd: Int,
  ) {
    super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
    val now = System.currentTimeMillis()
    val withinOwnCommit = now - pendingUndoSetAtMs < 250L
    if (!withinOwnCommit && (oldSelStart != newSelStart || oldSelEnd != newSelEnd)) {
      pendingUndo = null
    }
    val justCommitted = now - lastKeyCommitMs < 120L
    if (!justCommitted && mode != KeyboardMode.EMOJI && mode != KeyboardMode.DIALPAD && !isSensitiveField()) {
      scheduleSuggestionRefresh(delayMs = 40L)
    }
  }

  override fun onFinishInputView(finishingInput: Boolean) {
    mainHandler.removeCallbacks(refreshSuggestionsRunnable)
    mainHandler.removeCallbacks(clearStatusRunnable)
    mainHandler.removeCallbacks(saveLearningRunnable)
    mainHandler.removeCallbacks(clearOtpStatusRunnable)
    persistLearningAsync()
    voiceHelper.stop()
    videoBgView?.pausePlayback()
    keyboardView?.cancelAllPointers()
    super.onFinishInputView(finishingInput)
  }

  private fun applyRootPadding(view: View) {
    view.setPadding(dp(4), dp(6), dp(4), dp(8) + bottomInsetPx)
  }

  private fun detectSentenceStart(): Boolean {
    val before = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString().orEmpty()
    if (before.isBlank()) return true
    val (prefix, prevWord, _) = SuggestionEngine.parseFullContext(before)
    return prefix.isEmpty() && prevWord == null
  }

  private fun isPhoneField(info: EditorInfo?): Boolean {
    if (info == null) return false
    val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
    if (inputClass == InputType.TYPE_CLASS_PHONE) return true
    if (inputClass == InputType.TYPE_CLASS_NUMBER) {
      val hint = buildFieldHintText(info)
      return PHONE_HINT_REGEX.containsMatchIn(hint)
    }
    return false
  }

  private fun isNumericField(info: EditorInfo?): Boolean {
    if (info == null) return false
    val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
    if (inputClass == InputType.TYPE_CLASS_PHONE ||
      inputClass == InputType.TYPE_CLASS_NUMBER ||
      inputClass == InputType.TYPE_CLASS_DATETIME
    ) {
      return true
    }
    if (inputClass == InputType.TYPE_CLASS_TEXT) {
      val variation = info.inputType and InputType.TYPE_MASK_VARIATION
      val isExcludedVariation = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
        variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
        variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
        variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
        variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
        variation == InputType.TYPE_TEXT_VARIATION_URI
      val isMultiLine = (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
      val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
      val isSearch = action == EditorInfo.IME_ACTION_SEARCH
      if (!isExcludedVariation && !isMultiLine && !isSearch) {
        val hint = buildFieldHintText(info)
        if (hint.isNotEmpty() && !NON_NUMERIC_HINT_REGEX.containsMatchIn(hint) &&
          OTP_HINT_REGEX.containsMatchIn(hint)
        ) {
          return true
        }
      }
    }
    return false
  }

  private fun buildFieldHintText(info: EditorInfo): String {
    val parts = ArrayList<String>(4)
    info.hintText?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    info.label?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    info.fieldName?.let { if (it.isNotBlank()) parts.add(it) }
    info.privateImeOptions?.let { if (it.isNotBlank()) parts.add(it) }
    return parts.joinToString(" ").lowercase()
  }

  private fun isSensitiveField(): Boolean {
    val info = currentInputEditorInfo ?: return false
    val inputType = info.inputType
    val inputClass = inputType and InputType.TYPE_MASK_CLASS
    if (inputClass != InputType.TYPE_CLASS_TEXT) return true
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
      variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
      variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
      variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
      variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
      variation == InputType.TYPE_TEXT_VARIATION_URI
  }

  private fun desiredTopBarMode(): TopBarMode = when {
    mode == KeyboardMode.DIALPAD -> TopBarMode.DIALPAD_OTP
    lastStatusMessage != null -> TopBarMode.STATUS
    isKlipySearchTyping -> TopBarMode.KLIPY_SEARCH_INPUT
    pendingDeleteSuggestion != null -> TopBarMode.DELETE_SUGGESTION
    isAiMenuOpen -> TopBarMode.AI_MENU
    isStickersPanelOpen -> TopBarMode.STICKERS
    isClipboardPanelOpen -> TopBarMode.CLIPBOARD
    isFontsPanelOpen -> TopBarMode.FONTS
    isOptionsMenuOpen -> TopBarMode.OPTIONS
    pendingClipboardImageUri != null && (isAtSentenceStart || !settings.suggestionsEnabled) -> TopBarMode.SAVE_CLIPBOARD_IMAGE
    !settings.suggestionsEnabled || isAtSentenceStart -> TopBarMode.QUICK_ICONS
    else -> TopBarMode.SUGGESTIONS
  }

  private fun resolveActiveCustomGradient(): CustomGradientTheme? {
    if (settings.themeMode != KeyboardThemeMode.CUSTOM) return null
    val activeId = settings.activeCustomThemeId ?: return null
    if (activeId == KeyboardPreferences.CUSTOM_MEDIA_ID ||
      activeId == KeyboardPreferences.CUSTOM_VIDEO_ID
    ) {
      return null
    }
    return keyboardPrefs.loadCustomThemes().firstOrNull { it.id == activeId }
  }

  private fun currentPalette(): KeyboardPalette =
    KeyboardThemePalette.resolve(
      settings.themeMode,
      resources.configuration,
      resolveActiveCustomGradient(),
    )

  private fun applyFullUiState() {
    val container = rootContainer ?: return
    val customGrad = resolveActiveCustomGradient()
    val palette = KeyboardThemePalette.resolve(settings.themeMode, resources.configuration, customGrad)
    container.setBackgroundColor(Color.TRANSPARENT)
    val isVideoBg = settings.themeMode == KeyboardThemeMode.CUSTOM &&
      settings.activeCustomThemeId == KeyboardPreferences.CUSTOM_VIDEO_ID &&
      keyboardPrefs.hasCustomVideoBackground()
    if (isVideoBg) {
      animatedBgView?.configure(
        mode = KeyboardThemeMode.DARK,
        solidFallbackColor = Color.parseColor("#0B0E17"),
        customGradient = null,
        mediaFile = null,
      )
      videoBgView?.configure(keyboardPrefs.customVideoBackgroundFile())
    } else {
      videoBgView?.configure(null)
      animatedBgView?.configure(
        mode = settings.themeMode,
        solidFallbackColor = palette.background,
        customGradient = customGrad,
        mediaFile = keyboardPrefs.customBackgroundFile().takeIf { it.exists() },
      )
    }
    applyRootPadding(container)

    if (mode == KeyboardMode.EMOJI) {
      topBarContainer?.visibility = View.GONE
      keyboardView?.visibility = View.GONE
      optionsPanelView?.visibility = View.GONE
      fontsPanelView?.visibility = View.GONE
      clipboardPanelView?.visibility = View.GONE
      stickersPanelView?.visibility = View.GONE
      emojiPanelView?.let { container.removeView(it) }
      val emoji = buildEmojiPanel(palette)
      emojiPanelView = emoji
      container.addView(emoji)
      return
    }

    emojiPanelView?.visibility = View.GONE

    if (mode == KeyboardMode.DIALPAD || !isSensitiveField()) {
      ensureTopBar(container, palette)
      topBarContainer?.visibility = View.VISIBLE
      refreshTopBarIfNeeded(force = true)
    } else {
      topBarContainer?.visibility = View.GONE
    }

    when {
      isStickersPanelOpen && !isSensitiveField() -> {
        keyboardView?.visibility = View.GONE
        optionsPanelView?.visibility = View.GONE
        fontsPanelView?.visibility = View.GONE
        clipboardPanelView?.visibility = View.GONE
        stickersPanelView?.let { container.removeView(it) }
        val panel = buildStickersPanel(palette)
        stickersPanelView = panel
        container.addView(panel)
      }
      isClipboardPanelOpen && !isSensitiveField() -> {
        keyboardView?.visibility = View.GONE
        optionsPanelView?.visibility = View.GONE
        fontsPanelView?.visibility = View.GONE
        stickersPanelView?.visibility = View.GONE
        clipboardPanelView?.let { container.removeView(it) }
        val panel = buildClipboardPanel(palette)
        clipboardPanelView = panel
        container.addView(panel)
      }
      isFontsPanelOpen && !isSensitiveField() -> {
        keyboardView?.visibility = View.GONE
        optionsPanelView?.visibility = View.GONE
        clipboardPanelView?.visibility = View.GONE
        stickersPanelView?.visibility = View.GONE
        fontsPanelView?.let { container.removeView(it) }
        val panel = buildFontsPanel(palette)
        fontsPanelView = panel
        container.addView(panel)
      }
      isOptionsMenuOpen && !isSensitiveField() -> {
        keyboardView?.visibility = View.GONE
        fontsPanelView?.visibility = View.GONE
        clipboardPanelView?.visibility = View.GONE
        stickersPanelView?.visibility = View.GONE
        optionsPanelView?.let { container.removeView(it) }
        val panel = buildOptionsPanel(palette)
        optionsPanelView = panel
        container.addView(panel)
      }
      else -> {
        optionsPanelView?.visibility = View.GONE
        fontsPanelView?.visibility = View.GONE
        clipboardPanelView?.visibility = View.GONE
        stickersPanelView?.visibility = View.GONE
        keyboardView?.visibility = View.VISIBLE
        updateKeyboardKeys(palette)
      }
    }
  }

  private fun ensureTopBar(container: LinearLayout, palette: KeyboardPalette) {
    val existing = topBarContainer
    val desiredBarHeight = dp(settings.effectiveTopBarHeightDp())
    if (existing == null || existing.parent !== container) {
      (existing?.parent as? ViewGroup)?.removeView(existing)
      val bar = existing ?: LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        layoutParams = LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          desiredBarHeight,
        ).apply {
          bottomMargin = dp(6)
        }
      }
      topBarContainer = bar
      container.addView(bar, 0)
    }
    topBarContainer?.let { bar ->
      val lp = bar.layoutParams as? LinearLayout.LayoutParams
      if (lp != null && lp.height != desiredBarHeight) {
        lp.height = desiredBarHeight
        bar.layoutParams = lp
      }
      bar.background = GradientDrawable().apply {
        setColor(if (palette.isTranslucent) Color.TRANSPARENT else palette.background)
      }
    }
  }

  private fun refreshTopBarIfNeeded(force: Boolean) {
    val bar = topBarContainer ?: return
    if (mode == KeyboardMode.EMOJI || (isSensitiveField() && mode != KeyboardMode.DIALPAD)) return
    val targetMode = desiredTopBarMode()
    if (!force && activeTopBarMode == targetMode) {
      if (targetMode == TopBarMode.SUGGESTIONS) {
        applySuggestionsToViews(currentSuggestions)
      }
      return
    }

    val palette = currentPalette()
    bar.removeAllViews()
    suggestionLeftView = null
    suggestionCenterView = null
    suggestionRightView = null
    activeTopBarMode = targetMode

    when (targetMode) {
      TopBarMode.DIALPAD_OTP -> populateDialpadOtpBar(bar, palette)
      TopBarMode.STATUS -> populateStatusBar(bar, palette)
      TopBarMode.DELETE_SUGGESTION -> populateDeleteSuggestionBar(bar, palette)
      TopBarMode.KLIPY_SEARCH_INPUT -> populateKlipySearchInputBar(bar, palette)
      TopBarMode.SAVE_CLIPBOARD_IMAGE -> populateSaveClipboardImageBar(bar, palette)
      TopBarMode.AI_MENU -> populateAiMenuBar(bar, palette)
      TopBarMode.STICKERS -> populateStickersBar(bar, palette)
      TopBarMode.CLIPBOARD -> populateClipboardBar(bar, palette)
      TopBarMode.FONTS -> populateFontsBar(bar, palette)
      TopBarMode.OPTIONS -> populateOptionsBar(bar, palette)
      TopBarMode.QUICK_ICONS -> populateQuickIconsBar(bar, palette)
      TopBarMode.SUGGESTIONS -> {
        populateSuggestionsBar(bar, palette)
        applySuggestionsToViews(currentSuggestions)
      }
    }
  }

  private fun populateDialpadOtpBar(bar: LinearLayout, palette: KeyboardPalette) {
    val active = isAwaitingOtp
    val status = otpStatusMessage
    val labelText = when {
      status != null -> status
      active -> "Waiting for OTP… (Tap to cancel)"
      else -> "Auto-Enter OTP"
    }
    val fillColor = when {
      active -> palette.accentKeyBg
      else -> palette.keyBg
    }
    val pressedFill = when {
      active -> palette.accentKeyPressedBg
      else -> palette.keyPressedBg
    }
    val fgColor = if (active) palette.textOnAccent else palette.textPrimary

    val normalBg = createKeyDrawable(fillColor, palette.keyShadow, shadowDepth = dp(2))
    val pressedBg = createKeyDrawable(pressedFill, palette.keyShadow, shadowDepth = dp(1))

    val pill = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER
      isBaselineAligned = false
      background = normalBg
      setPadding(dp(12), 0, dp(12), dp(2))
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ).apply {
        setMargins(dp(3), 0, dp(3), 0)
      }
      addView(ImageView(this@QuickKeysImeService).apply {
        setImageResource(R.drawable.ic_otp)
        setColorFilter(fgColor)
        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
          rightMargin = dp(6)
        }
      })
      addView(TextView(this@QuickKeysImeService).apply {
        text = labelText
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setTextColor(fgColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
      })
      setOnTouchListener { view, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            view.background = pressedBg
            triggerFeedback(view)
            true
          }
          MotionEvent.ACTION_UP -> {
            view.background = normalBg
            onAutoEnterOtpTap()
            true
          }
          MotionEvent.ACTION_CANCEL -> {
            view.background = normalBg
            true
          }
          else -> false
        }
      }
    }
    bar.addView(pill)
  }

  private fun onAutoEnterOtpTap() {
    if (isAwaitingOtp) {
      stopOtpWait("OTP auto-enter cancelled")
      return
    }
    if (!OtpNotificationListenerService.isNotificationAccessEnabled(this)) {
      pendingOtpAfterPermission = true
      showOtpStatus("Enable Notification Access → QuickKeys", autoClearMs = 4500L)
      OtpNotificationListenerService.openNotificationAccessSettings(this)
      return
    }
    startOtpWait(refreshUi = true)
  }

  private fun startOtpWait(refreshUi: Boolean = true) {
    mainHandler.removeCallbacks(otpTimeoutRunnable)
    mainHandler.removeCallbacks(clearOtpStatusRunnable)
    otpStatusMessage = null
    isAwaitingOtp = true
    OtpNotificationListenerService.startWaiting { otp ->
      onOtpDetected(otp)
    }
    mainHandler.postDelayed(otpTimeoutRunnable, OTP_WAIT_TIMEOUT_MS)
    if (refreshUi && !isServiceDestroyed && mode == KeyboardMode.DIALPAD) {
      refreshTopBarIfNeeded(force = true)
    }
  }

  private fun stopOtpWait(message: String?, refreshUi: Boolean = true) {
    mainHandler.removeCallbacks(otpTimeoutRunnable)
    OtpNotificationListenerService.stopWaiting()
    isAwaitingOtp = false
    if (message != null) {
      showOtpStatus(message, autoClearMs = 2500L)
    } else if (refreshUi && !isServiceDestroyed && mode == KeyboardMode.DIALPAD) {
      refreshTopBarIfNeeded(force = true)
    }
  }

  private fun showOtpStatus(message: String, autoClearMs: Long = 2500L) {
    mainHandler.removeCallbacks(clearOtpStatusRunnable)
    otpStatusMessage = message
    if (!isServiceDestroyed && mode == KeyboardMode.DIALPAD) {
      refreshTopBarIfNeeded(force = true)
    }
    mainHandler.postDelayed(clearOtpStatusRunnable, autoClearMs)
  }

  private fun onOtpDetected(otp: String) {
    mainHandler.removeCallbacks(otpTimeoutRunnable)
    OtpNotificationListenerService.stopWaiting()
    isAwaitingOtp = false
    if (isServiceDestroyed) return
    val ic = currentInputConnection
    if (ic != null) {
      ic.commitText(otp, 1)
      showOtpStatus("OTP entered: $otp", autoClearMs = 2500L)
    } else {
      showOtpStatus("OTP ready: $otp", autoClearMs = 3500L)
    }
  }

  /**
   * Solid, modern quick-access icon bar shown at the start of an empty box / new sentence:
   * [ Options ] [ Clipboard ] [ Mic ] [ Translate ] [ AI ]
   */
  private fun populateQuickIconsBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_options,
        contentDesc = "Options",
        palette = palette,
        weight = 1f,
      ) {
        isOptionsMenuOpen = true
        isAiMenuOpen = false
        applyFullUiState()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_clipboard,
        contentDesc = "Paste from clipboard",
        palette = palette,
        weight = 1f,
      ) {
        onClipboardButtonClick()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_mic,
        contentDesc = "Voice typing",
        palette = palette,
        weight = 1.15f,
        accent = true,
      ) {
        onVoiceButtonClick()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_search,
        contentDesc = "Quick Google search",
        palette = palette,
        weight = 1f,
      ) {
        onGoogleSearchClick()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_sticker,
        contentDesc = "Stickers",
        palette = palette,
        weight = 1f,
      ) {
        onStickersButtonClick()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_dialpad,
        contentDesc = "Dialpad",
        palette = palette,
        weight = 1f,
      ) {
        isOptionsMenuOpen = false
        isAiMenuOpen = false
        isFontsPanelOpen = false
        isClipboardPanelOpen = false
        isStickersPanelOpen = false
        mode = KeyboardMode.DIALPAD
        applyFullUiState()
      }
    )
  }

  /**
   * Active typing bar: solid Options button on the left + 3 suggestion slots
   * (most probable word highlighted in the middle).
   */
  private fun populateSuggestionsBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_options,
        contentDesc = "Options",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isOptionsMenuOpen = true
        isAiMenuOpen = false
        applyFullUiState()
      }
    )

    val leftView = createSuggestionSlot(isCenter = false, palette = palette)
    val centerView = createSuggestionSlot(isCenter = true, palette = palette)
    val rightView = createSuggestionSlot(isCenter = false, palette = palette)

    suggestionLeftView = leftView
    suggestionCenterView = centerView
    suggestionRightView = rightView

    bar.addView(leftView)
    bar.addView(createSuggestionDivider(palette))
    bar.addView(centerView)
    bar.addView(createSuggestionDivider(palette))
    bar.addView(rightView)
  }

  private fun populateOptionsBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.isBaselineAligned = false
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Close options",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isOptionsMenuOpen = false
        applyFullUiState()
      }
    )
    bar.addView(
      TextView(this).apply {
        text = "Tools & Options"
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    bar.addView(
      buildSolidTextChip(
        label = resolveActiveCustomGradient()?.name ?: settings.themeMode.label,
        palette = palette,
        iconRes = R.drawable.ic_theme,
      ) {
        cycleNextTheme()
      }
    )
  }

  private fun cycleNextTheme() {
    val customList = keyboardPrefs.loadCustomThemes()
    val hasMedia = keyboardPrefs.hasCustomBackgroundMedia()
    val hasVideo = keyboardPrefs.hasCustomVideoBackground()
    val builtIns = KeyboardThemeMode.entries.filter { it != KeyboardThemeMode.CUSTOM }
    val cycle = ArrayList<Pair<KeyboardThemeMode, String?>>()
    builtIns.forEach { cycle.add(it to null) }
    customList.forEach { cycle.add(KeyboardThemeMode.CUSTOM to it.id) }
    if (hasMedia) cycle.add(KeyboardThemeMode.CUSTOM to KeyboardPreferences.CUSTOM_MEDIA_ID)
    if (hasVideo) cycle.add(KeyboardThemeMode.CUSTOM to KeyboardPreferences.CUSTOM_VIDEO_ID)

    val currentIdx = cycle.indexOfFirst { (m, id) ->
      m == settings.themeMode && (m != KeyboardThemeMode.CUSTOM || id == settings.activeCustomThemeId)
    }
    val (nextMode, nextCustomId) = cycle[(currentIdx + 1) % cycle.size]
    settings = settings.copy(themeMode = nextMode, activeCustomThemeId = nextCustomId)
    keyboardPrefs.update(settings)
    applyFullUiState()
  }

  private fun populateFontsBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Close fonts",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isFontsPanelOpen = false
        applyFullUiState()
      }
    )
    val activeStyle = FontStyles.byId(settings.fontStyleId)
    bar.addView(
      TextView(this).apply {
        text = "Fonts (${activeStyle.name})"
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    if (settings.fontStyleId != "normal") {
      bar.addView(
        buildSolidTextChip("Reset", palette, accent = true) {
          settings = settings.copy(fontStyleId = "normal")
          keyboardPrefs.update(settings)
          showTransientStatus("Font reset to Normal", autoClearMs = 1300L)
          applyFullUiState()
        }
      )
    }
  }

  private fun buildFontsPanel(palette: KeyboardPalette): View {
    val wrapper = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(4), dp(2), dp(4), 0)
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    val scroll = ScrollView(this).apply {
      isVerticalScrollBarEnabled = false
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(settings.effectivePanelScrollHeightDp()),
      )
    }

    val rowsContainer = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    val cardHeightPx = dp(58)
    FontStyles.ALL.chunked(2).forEach { rowStyles ->
      val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        layoutParams = LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          cardHeightPx,
        ).apply {
          bottomMargin = dp(6)
        }
      }

      rowStyles.forEach { style ->
        val isActive = settings.fontStyleId == style.id
        val normalBg = createKeyDrawable(
          color = if (isActive) palette.accentKeyBg else palette.keyBg,
          shadowColor = palette.keyShadow,
          shadowDepth = dp(2),
        )
        val pressedBg = createKeyDrawable(
          color = if (isActive) palette.accentKeyPressedBg else palette.keyPressedBg,
          shadowColor = palette.keyShadow,
          shadowDepth = dp(1),
        )
        val fgColor = if (isActive) palette.textOnAccent else palette.textPrimary
        val subColor = if (isActive) palette.textOnAccent else palette.textSpecial

        val card = LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          gravity = Gravity.CENTER
          isBaselineAligned = false
          background = normalBg
          setPadding(dp(8), dp(4), dp(8), dp(6))
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
          }
          addView(TextView(this@QuickKeysImeService).apply {
            text = style.preview()
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            gravity = Gravity.CENTER
          })
          addView(TextView(this@QuickKeysImeService).apply {
            text = "${style.name} • ${style.category}"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setTextColor(subColor)
            alpha = if (isActive) 0.92f else 0.72f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
              topMargin = dp(2)
            }
          })
          setOnTouchListener { view, event ->
            when (event.actionMasked) {
              MotionEvent.ACTION_DOWN -> {
                view.background = pressedBg
                triggerFeedback(view)
                true
              }
              MotionEvent.ACTION_UP -> {
                view.background = normalBg
                selectFontStyle(style)
                true
              }
              MotionEvent.ACTION_CANCEL -> {
                view.background = normalBg
                true
              }
              else -> false
            }
          }
        }
        row.addView(card)
      }

      if (rowStyles.size < 2) {
        repeat(2 - rowStyles.size) {
          row.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
              setMargins(dp(3), 0, dp(3), 0)
            }
          })
        }
      }

      rowsContainer.addView(row)
    }

    scroll.addView(rowsContainer)
    wrapper.addView(scroll)

    val bottomRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      ).apply {
        topMargin = dp(6)
      }
    }
    bottomRow.addView(buildSimpleEmojiKey("Normal", 0.9f, palette) {
      settings = settings.copy(fontStyleId = "normal")
      keyboardPrefs.update(settings)
      isFontsPanelOpen = false
      showTransientStatus("Font: Normal", autoClearMs = 1200L)
      applyFullUiState()
    })
    bottomRow.addView(buildSimpleEmojiKey("Back to Keyboard", 1.6f, palette) {
      isFontsPanelOpen = false
      applyFullUiState()
    })
    wrapper.addView(bottomRow)

    return wrapper
  }

  private fun selectFontStyle(style: KeyboardFontStyle) {
    settings = settings.copy(fontStyleId = style.id)
    keyboardPrefs.update(settings)

    // If the user has text selected, restyle it right away!
    val ic = currentInputConnection
    val selected = ic?.getSelectedText(0)?.toString().orEmpty()
    if (selected.isNotEmpty() && !isSensitiveField()) {
      ic?.commitText(style.transform(selected), 1)
    }

    isFontsPanelOpen = false
    showTransientStatus("Font: ${style.name}", autoClearMs = 1500L)
    applyFullUiState()
  }

  private fun transformWithActiveFont(text: String): String {
    if (settings.fontStyleId == "normal" || mode == KeyboardMode.DIALPAD || isSensitiveField()) return text
    return FontStyles.byId(settings.fontStyleId).transform(text)
  }

  /**
   * Spacious 3x3 Options panel displayed directly inside the keyboard area
   * (same height as the keys) when the user taps the Options icon.
   */
  private fun buildOptionsPanel(palette: KeyboardPalette): View {
    val langLabel = OfflineTranslator.labelFor(settings.translateTargetCode)
    val wrapper = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(4), dp(4), dp(4), 0)
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    data class OptionTile(
      val iconRes: Int,
      val label: String,
      val accent: Boolean = false,
      val onClick: () -> Unit,
    )

    val tiles = listOf(
      OptionTile(R.drawable.ic_mic, if (voiceHelper.isListening) "Stop Mic" else "Voice", accent = voiceHelper.isListening) {
        isOptionsMenuOpen = false
        applyFullUiState()
        onVoiceButtonClick()
      },
      OptionTile(R.drawable.ic_clipboard, "Clipboard") {
        isOptionsMenuOpen = false
        applyFullUiState()
        onClipboardButtonClick()
      },
      OptionTile(R.drawable.ic_search, "Google") {
        isOptionsMenuOpen = false
        applyFullUiState()
        onGoogleSearchClick()
      },
      OptionTile(R.drawable.ic_translate, langLabel) {
        isOptionsMenuOpen = false
        applyFullUiState()
        onTranslateButtonClick()
      },
      OptionTile(R.drawable.ic_swap, "Language") {
        val next = OfflineTranslator.nextLanguageCode(settings.translateTargetCode)
        settings = settings.copy(translateTargetCode = next)
        keyboardPrefs.update(settings)
        showTransientStatus("Translate → ${OfflineTranslator.labelFor(next)}", autoClearMs = 1500L)
        applyFullUiState()
      },
      OptionTile(R.drawable.ic_sparkles, "AI Rewrite") {
        isOptionsMenuOpen = false
        applyFullUiState()
        onAiButtonClick()
      },
      OptionTile(R.drawable.ic_fonts, if (settings.fontStyleId == "normal") "Fonts" else FontStyles.byId(settings.fontStyleId).name, accent = settings.fontStyleId != "normal") {
        isOptionsMenuOpen = false
        isFontsPanelOpen = true
        applyFullUiState()
      },
      OptionTile(R.drawable.ic_emoji, "Emoji") {
        isOptionsMenuOpen = false
        mode = KeyboardMode.EMOJI
        applyFullUiState()
      },
      OptionTile(R.drawable.ic_settings, "Settings") {
        isOptionsMenuOpen = false
        applyFullUiState()
        openSettingsActivity(requestMic = false)
      },
    )

    val tileHeightDp = settings.effectiveOptionTileHeightDp()
    val tileHeightPx = dp(tileHeightDp)
    val iconSizePx = dp(if (tileHeightDp < 54) 18 else 22)
    val iconGapPx = dp(if (tileHeightDp < 54) 2 else 4)
    val labelSp = if (tileHeightDp < 54) 11f else 12f
    val padTopPx = dp(if (tileHeightDp < 54) 3 else 5)
    val padBottomPx = padTopPx + dp(2) // balance bottom 2dp key shadow so icon+label stay visually centered

    tiles.chunked(3).forEach { rowTiles ->
      val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        layoutParams = LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          tileHeightPx,
        ).apply {
          bottomMargin = dp(6)
        }
      }

      rowTiles.forEach { tile ->
        val normalBg = createKeyDrawable(
          color = if (tile.accent) palette.accentKeyBg else palette.keyBg,
          shadowColor = palette.keyShadow,
          shadowDepth = dp(2),
        )
        val pressedBg = createKeyDrawable(
          color = if (tile.accent) palette.accentKeyPressedBg else palette.keyPressedBg,
          shadowColor = palette.keyShadow,
          shadowDepth = dp(1),
        )
        val fgColor = if (tile.accent) palette.textOnAccent else palette.textPrimary

        val card = LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          gravity = Gravity.CENTER
          isBaselineAligned = false
          background = normalBg
          setPadding(dp(4), padTopPx, dp(4), padBottomPx)
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            setMargins(dp(3), 0, dp(3), 0)
          }
          addView(ImageView(this@QuickKeysImeService).apply {
            setImageResource(tile.iconRes)
            setColorFilter(fgColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx).apply {
              bottomMargin = iconGapPx
            }
          })
          addView(TextView(this@QuickKeysImeService).apply {
            text = tile.label
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.WRAP_CONTENT,
            )
          })
          setOnTouchListener { view, event ->
            when (event.actionMasked) {
              MotionEvent.ACTION_DOWN -> {
                view.background = pressedBg
                triggerFeedback(view)
                true
              }
              MotionEvent.ACTION_UP -> {
                view.background = normalBg
                tile.onClick()
                true
              }
              MotionEvent.ACTION_CANCEL -> {
                view.background = normalBg
                true
              }
              else -> false
            }
          }
        }
        row.addView(card)
      }

      if (rowTiles.size < 3) {
        repeat(3 - rowTiles.size) {
          row.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
              setMargins(dp(3), 0, dp(3), 0)
            }
          })
        }
      }

      wrapper.addView(row)
    }

    val bottomRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      isBaselineAligned = false
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      )
    }
    bottomRow.addView(buildSimpleEmojiKey("Dialpad", 1.0f, palette) {
      isOptionsMenuOpen = false
      mode = KeyboardMode.DIALPAD
      applyFullUiState()
    })
    bottomRow.addView(buildSimpleEmojiKey("Stickers", 1.0f, palette) {
      isOptionsMenuOpen = false
      isStickersPanelOpen = true
      applyFullUiState()
    })
    bottomRow.addView(buildSimpleEmojiKey("Back", 1.0f, palette) {
      isOptionsMenuOpen = false
      applyFullUiState()
    })
    wrapper.addView(bottomRow)

    return wrapper
  }

  private fun populateAiMenuBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Close AI menu",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isAiMenuOpen = false
        refreshTopBarIfNeeded(force = true)
      }
    )
    AiRewriteAction.entries.forEach { action ->
      bar.addView(
        buildSolidTextChip(action.label, palette, weight = 1f) {
          runAiRewrite(action)
        }
      )
    }
    if (lastRewriteUndo != null) {
      bar.addView(
        buildSolidTextChip("Undo", palette, accent = true) {
          undoLastRewrite()
        }
      )
    }
  }

  private fun populateDeleteSuggestionBar(bar: LinearLayout, palette: KeyboardPalette) {
    val target = pendingDeleteSuggestion.orEmpty()
    bar.addView(
      TextView(this).apply {
        text = "Delete \"$target\"?"
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), 0, dp(6), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    bar.addView(
      buildSolidTextChip("Delete", palette, accent = true) {
        if (target.isNotEmpty()) {
          suggestionEngine?.hideSuggestion(target)
          scheduleSaveLearning()
          pendingDeleteSuggestion = null
          showTransientStatus("Removed \"$target\"", autoClearMs = 1500L)
          scheduleSuggestionRefresh(delayMs = 0L)
        }
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Cancel",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        pendingDeleteSuggestion = null
        refreshTopBarIfNeeded(force = true)
      }
    )
  }

  private fun populateStatusBar(bar: LinearLayout, palette: KeyboardPalette) {
    val statusText = TextView(this).apply {
      text = lastStatusMessage.orEmpty()
      setTextColor(palette.textPrimary)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
      typeface = Typeface.DEFAULT_BOLD
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dp(10), 0, dp(8), 0)
      layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    }
    bar.addView(statusText)

    when {
      voiceHelper.isListening -> bar.addView(
        buildSolidTextChip("Stop", palette, accent = true) { voiceHelper.stop() }
      )
      lastRewriteUndo != null -> bar.addView(
        buildSolidTextChip("Undo", palette, accent = true) { undoLastRewrite() }
      )
      else -> bar.addView(
        buildSolidIconButton(
          iconRes = R.drawable.ic_close,
          contentDesc = "Dismiss",
          palette = palette,
          fixedWidthDp = 38,
        ) {
          lastStatusMessage = null
          refreshTopBarIfNeeded(force = true)
        }
      )
    }
  }

  private fun solidSurfaceDrawable(
    fillColor: Int,
    strokeColor: Int,
    radiusDp: Float = 9f,
    strokeWidthDp: Int = 1,
  ): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dpF(radiusDp)
    setColor(fillColor)
    if (strokeWidthDp > 0) {
      setStroke(dp(strokeWidthDp), strokeColor)
    }
  }

  private fun buildSolidIconButton(
    @DrawableRes iconRes: Int,
    contentDesc: String,
    palette: KeyboardPalette,
    weight: Float = 0f,
    fixedWidthDp: Int = 0,
    accent: Boolean = false,
    onClick: () -> Unit,
  ): ImageView {
    val normalBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(9f)
      setColor(Color.TRANSPARENT)
    }
    val pressedBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(9f)
      setColor(palette.keyPressedBg)
    }
    val iconTint = if (accent) palette.accentKeyBg else palette.textPrimary

    return ImageView(this).apply {
      setImageResource(iconRes)
      setColorFilter(iconTint)
      scaleType = ImageView.ScaleType.CENTER_INSIDE
      setPadding(dp(7), dp(7), dp(7), dp(7))
      contentDescription = contentDesc
      background = normalBg
      layoutParams = if (weight > 0f) {
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
      } else {
        LinearLayout.LayoutParams(dp(fixedWidthDp), ViewGroup.LayoutParams.MATCH_PARENT)
      }.apply {
        setMargins(dpF(2.5f).toInt(), 0, dpF(2.5f).toInt(), 0)
      }
      setOnTouchListener { view, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            view.background = pressedBg
            triggerFeedback(view)
            true
          }
          MotionEvent.ACTION_UP -> {
            view.background = normalBg
            onClick()
            true
          }
          MotionEvent.ACTION_CANCEL -> {
            view.background = normalBg
            true
          }
          else -> false
        }
      }
    }
  }

  private fun buildSolidTextChip(
    label: String,
    palette: KeyboardPalette,
    @DrawableRes iconRes: Int = 0,
    accent: Boolean = false,
    weight: Float = 0f,
    onClick: () -> Unit,
  ): View {
    val normalBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(9f)
      setColor(Color.TRANSPARENT)
    }
    val pressedBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(9f)
      setColor(palette.keyPressedBg)
    }
    val fgColor = if (accent) palette.accentKeyBg else palette.textPrimary

    val container = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER
      setPadding(dp(6), 0, dp(6), 0)
      background = normalBg
      layoutParams = if (weight > 0f) {
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight)
      } else {
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
      }.apply {
        setMargins(dpF(2.5f).toInt(), 0, dpF(2.5f).toInt(), 0)
      }
    }

    if (iconRes != 0) {
      container.addView(ImageView(this).apply {
        setImageResource(iconRes)
        setColorFilter(fgColor)
        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
          rightMargin = dp(4)
        }
      })
    }

    container.addView(TextView(this).apply {
      text = label
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      includeFontPadding = false
      setTextColor(fgColor)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
      typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
    })

    container.setOnTouchListener { view, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          view.background = pressedBg
          triggerFeedback(view)
          true
        }
        MotionEvent.ACTION_UP -> {
          view.background = normalBg
          onClick()
          true
        }
        MotionEvent.ACTION_CANCEL -> {
          view.background = normalBg
          true
        }
        else -> false
      }
    }
    return container
  }

  private fun showTransientStatus(message: String, autoClearMs: Long = 0L) {
    mainHandler.removeCallbacks(clearStatusRunnable)
    lastStatusMessage = message
    mainHandler.post { refreshTopBarIfNeeded(force = true) }
    if (autoClearMs > 0L) {
      mainHandler.postDelayed(clearStatusRunnable, autoClearMs)
    }
  }

  private fun onGoogleSearchClick() {
    val ic = currentInputConnection
    val selected = ic?.getSelectedText(0)?.toString()?.trim().orEmpty()
    val query = if (selected.isNotEmpty()) {
      selected.take(200)
    } else {
      val before = ic?.getTextBeforeCursor(200, 0)?.toString().orEmpty()
      val lineStart = before.lastIndexOf('\n')
      val currentLine = if (lineStart >= 0) before.substring(lineStart + 1) else before
      currentLine.trim().take(200)
    }

    // Launch the real system Google / Gemini power-button overlay directly (instant, native).
    val attempts = buildList {
      if (query.isNotEmpty()) {
        add(
          Intent(Intent.ACTION_WEB_SEARCH).apply {
            setPackage(GOOGLE_SEARCH_PACKAGE)
            putExtra(SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          }
        )
      }
      add(
        Intent(Intent.ACTION_ASSIST).apply {
          setPackage(GOOGLE_SEARCH_PACKAGE)
          if (query.isNotEmpty()) putExtra(SearchManager.QUERY, query)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      )
      add(
        Intent(Intent.ACTION_ASSIST).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      )
      add(
        Intent(this@QuickKeysImeService, QuickSearchActivity::class.java).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          putExtra(QuickSearchActivity.EXTRA_QUERY, query)
        }
      )
    }

    for (intent in attempts) {
      try {
        startActivity(intent)
        return
      } catch (_: Exception) {
        // Try next handler
      }
    }
    showTransientStatus("Could not open Google search", autoClearMs = 2000L)
  }

  private fun populateStickersBar(bar: LinearLayout, palette: KeyboardPalette) {
    val deleteTargetId = pendingDeleteStickerId
    if (deleteTargetId != null) {
      bar.addView(
        TextView(this).apply {
          text = "Delete this sticker?"
          setTextColor(palette.textPrimary)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
          typeface = Typeface.DEFAULT_BOLD
          gravity = Gravity.CENTER_VERTICAL
          setPadding(dp(10), 0, dp(6), 0)
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
      )
      bar.addView(
        buildSolidTextChip("Delete", palette, accent = true) {
          StickerStore.delete(filesDir, deleteTargetId)
          stickerThumbCache.remove(deleteTargetId)
          pendingDeleteStickerId = null
          showTransientStatus("Sticker deleted", autoClearMs = 1300L)
          applyFullUiState()
        }
      )
      bar.addView(
        buildSolidIconButton(R.drawable.ic_close, "Cancel", palette, fixedWidthDp = 38) {
          pendingDeleteStickerId = null
          refreshTopBarIfNeeded(force = true)
        }
      )
      return
    }

    val saveOnlineTarget = pendingSaveOnlineSticker
    if (saveOnlineTarget != null) {
      bar.addView(
        TextView(this).apply {
          text = "Save to My Stickers?"
          setTextColor(palette.textPrimary)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
          typeface = Typeface.DEFAULT_BOLD
          gravity = Gravity.CENTER_VERTICAL
          setPadding(dp(10), 0, dp(6), 0)
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
      )
      bar.addView(
        buildSolidTextChip("Save", palette, accent = true) {
          pendingSaveOnlineSticker = null
          saveOnlineStickerToLocal(saveOnlineTarget)
        }
      )
      bar.addView(
        buildSolidIconButton(R.drawable.ic_close, "Cancel", palette, fixedWidthDp = 38) {
          pendingSaveOnlineSticker = null
          refreshTopBarIfNeeded(force = true)
        }
      )
      return
    }

    val saveKlipyTarget = pendingSaveKlipyItem
    if (saveKlipyTarget != null) {
      bar.addView(
        TextView(this).apply {
          text = "Save to My Stickers?"
          setTextColor(palette.textPrimary)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
          typeface = Typeface.DEFAULT_BOLD
          gravity = Gravity.CENTER_VERTICAL
          setPadding(dp(10), 0, dp(6), 0)
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
      )
      bar.addView(
        buildSolidTextChip("Save", palette, accent = true) {
          pendingSaveKlipyItem = null
          saveKlipyItemToLocal(saveKlipyTarget)
        }
      )
      bar.addView(
        buildSolidIconButton(R.drawable.ic_close, "Cancel", palette, fixedWidthDp = 38) {
          pendingSaveKlipyItem = null
          refreshTopBarIfNeeded(force = true)
        }
      )
      return
    }

    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Close stickers",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isStickersPanelOpen = false
        stickersReopenDeadlineMs = 0L
        pendingDeleteStickerId = null
        pendingSaveOnlineSticker = null
        pendingSaveKlipyItem = null
        applyFullUiState()
      }
    )

    if (activeStickerTab != StickerTab.SAVED) {
      val label = when {
        isLoadingKlipy || isLoadingOnlineManifest -> "Loading…"
        activeKlipyQuery.isNotEmpty() -> activeKlipyQuery
        else -> ""
      }
      val searchPillBg = solidSurfaceDrawable(
        fillColor = palette.suggestionCenterBg,
        strokeColor = palette.suggestionDivider,
        radiusDp = 12f,
      )
      bar.addView(
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          background = searchPillBg
          setPadding(dp(10), 0, dp(10), 0)
          layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            setMargins(dp(4), dp(2), dp(4), dp(2))
          }
          addView(
            ImageView(this@QuickKeysImeService).apply {
              setImageResource(R.drawable.ic_search)
              setColorFilter(palette.textSpecial)
              layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                rightMargin = dp(6)
              }
            }
          )
          addView(
            TextView(this@QuickKeysImeService).apply {
              text = label
              maxLines = 1
              ellipsize = TextUtils.TruncateAt.END
              setTextColor(if (activeKlipyQuery.isNotEmpty()) palette.textPrimary else palette.textSpecial)
              setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
              gravity = Gravity.CENTER_VERTICAL
              layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }
          )
          setOnClickListener { v ->
            triggerFeedback(v)
            klipySearchDraft = activeKlipyQuery
            isKlipySearchTyping = true
            isStickersPanelOpen = false
            mode = KeyboardMode.ALPHA
            shiftState = ShiftState.OFF
            applyFullUiState()
          }
        }
      )
      bar.addView(
        buildSolidTextChip("↻", palette, accent = true) {
          if (activeStickerTab == StickerTab.STICKERS) {
            refreshOnlineStickersIfNeeded(force = true)
          }
          if (activeKlipyQuery.isNotEmpty()) {
            runKlipySearch(activeKlipyQuery)
          } else {
            refreshKlipyTrendingIfNeeded(activeKlipyKind(), force = true)
          }
        }
      )
      return
    }

    val count = StickerStore.list(filesDir).size
    bar.addView(
      TextView(this).apply {
        text = "Saved ($count)"
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    if (pendingClipboardImageUri != null) {
      bar.addView(
        buildSolidTextChip("Save Copied", palette, accent = true) {
          savePendingClipboardImage()
        }
      )
    }
    bar.addView(
      buildSolidTextChip("+ Add", palette, accent = pendingClipboardImageUri == null) {
        openStickerPickerOverlay()
      }
    )
  }

  private fun populateKlipySearchInputBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Cancel search",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isKlipySearchTyping = false
        isStickersPanelOpen = true
        applyFullUiState()
      }
    )
    val boxBg = solidSurfaceDrawable(
      fillColor = palette.suggestionCenterBg,
      strokeColor = palette.accentKeyBg,
      radiusDp = 12f,
    )
    bar.addView(
      TextView(this).apply {
        text = if (klipySearchDraft.isEmpty()) "|" else "$klipySearchDraft|"
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.START
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER_VERTICAL
        background = boxBg
        setPadding(dp(12), 0, dp(12), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
          setMargins(dp(4), dp(2), dp(4), dp(2))
        }
      }
    )
    bar.addView(
      buildSolidTextChip("Search", palette, accent = true) {
        submitKlipySearchDraft()
      }
    )
  }

  private fun submitKlipySearchDraft() {
    val q = klipySearchDraft.trim()
    isKlipySearchTyping = false
    isStickersPanelOpen = true
    if (q.isEmpty()) {
      activeKlipyQuery = ""
      klipySearchResults = emptyList()
      applyFullUiState()
      refreshKlipyTrendingIfNeeded(activeKlipyKind(), force = false)
    } else {
      runKlipySearch(q)
    }
  }

  private fun populateSaveClipboardImageBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      ImageView(this).apply {
        setImageResource(R.drawable.ic_sticker)
        setColorFilter(palette.accentKeyBg)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(6), dp(8))
        contentDescription = "Copied image"
        layoutParams = LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.MATCH_PARENT)
      }
    )
    bar.addView(
      TextView(this).apply {
        text = "Image copied"
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), 0, dp(6), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    bar.addView(
      buildSolidTextChip("Save Sticker", palette, accent = true) {
        savePendingClipboardImage()
      }
    )
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Dismiss",
        palette = palette,
        fixedWidthDp = 36,
      ) {
        dismissedClipboardImageKey = pendingClipboardImageKey
        clearPendingClipboardImage()
        refreshTopBarIfNeeded(force = true)
      }
    )
  }

  private fun buildStickersPanel(palette: KeyboardPalette): View {
    val wrapper = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(4), dp(2), dp(4), 0)
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    val scrollHeightPx = dp(settings.effectivePanelScrollHeightDp())
    val categoryBarHeightPx = if (activeStickerTab != StickerTab.SAVED) dp(34) else 0
    if (activeStickerTab != StickerTab.SAVED) {
      wrapper.addView(buildKlipyCategoryBar(palette))
    }

    val scroll = ScrollView(this).apply {
      isVerticalScrollBarEnabled = false
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        (scrollHeightPx - categoryBarHeightPx).coerceAtLeast(dp(120)),
      )
    }

    when (activeStickerTab) {
      StickerTab.SAVED -> populateSavedStickersScroll(scroll, palette)
      StickerTab.STICKERS, StickerTab.GIFS, StickerTab.MEMES -> populateKlipyAndPackScroll(scroll, palette)
    }

    wrapper.addView(scroll)

    val bottomRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      ).apply {
        topMargin = dp(6)
      }
    }
    bottomRow.addView(buildSimpleEmojiKey("ABC", 0.72f, palette) {
      isStickersPanelOpen = false
      isKlipySearchTyping = false
      stickersReopenDeadlineMs = 0L
      pendingDeleteStickerId = null
      pendingSaveOnlineSticker = null
      pendingSaveKlipyItem = null
      mode = KeyboardMode.ALPHA
      applyFullUiState()
      scheduleSuggestionRefresh(delayMs = 0L)
    })
    bottomRow.addView(buildStickerTabButton("Saved", active = activeStickerTab == StickerTab.SAVED, weight = 0.86f, palette = palette) {
      hasPickedStickersTab = true
      activeStickerTab = StickerTab.SAVED
      pendingSaveOnlineSticker = null
      pendingSaveKlipyItem = null
      applyFullUiState()
    })
    bottomRow.addView(buildStickerTabButton("Stickers", active = activeStickerTab == StickerTab.STICKERS, weight = 1.0f, palette = palette) {
      hasPickedStickersTab = true
      activeStickerTab = StickerTab.STICKERS
      activeKlipyQuery = ""
      klipySearchResults = emptyList()
      pendingDeleteStickerId = null
      pendingSaveKlipyItem = null
      applyFullUiState()
      refreshOnlineStickersIfNeeded(force = false)
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_STICKER, force = false)
    })
    bottomRow.addView(buildStickerTabButton("GIFs", active = activeStickerTab == StickerTab.GIFS, weight = 0.76f, palette = palette) {
      hasPickedStickersTab = true
      activeStickerTab = StickerTab.GIFS
      activeKlipyQuery = ""
      klipySearchResults = emptyList()
      pendingDeleteStickerId = null
      pendingSaveOnlineSticker = null
      pendingSaveKlipyItem = null
      applyFullUiState()
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_GIF, force = false)
    })
    bottomRow.addView(buildStickerTabButton("Memes", active = activeStickerTab == StickerTab.MEMES, weight = 0.90f, palette = palette) {
      hasPickedStickersTab = true
      activeStickerTab = StickerTab.MEMES
      activeKlipyQuery = ""
      klipySearchResults = emptyList()
      pendingDeleteStickerId = null
      pendingSaveOnlineSticker = null
      pendingSaveKlipyItem = null
      applyFullUiState()
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_MEME, force = false)
    })
    wrapper.addView(bottomRow)

    return wrapper
  }

  private fun buildKlipyCategoryBar(palette: KeyboardPalette): View {
    val chips = listOf(
      "" to "Trending",
      "malayalam" to "Malayalam",
      "funny" to "Funny",
      "love" to "Love",
      "sad" to "Sad",
      "angry" to "Angry",
      "ok" to "OK",
      "hi" to "Hi",
      "cat" to "Cats",
      "meme" to "Meme",
    )
    val hsv = HorizontalScrollView(this).apply {
      isHorizontalScrollBarEnabled = false
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(32),
      ).apply {
        bottomMargin = dp(2)
      }
    }
    val row = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    chips.forEach { (query, label) ->
      val selected = activeKlipyQuery == query
      val bg = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(12f)
        setColor(if (selected) palette.accentKeyBg else palette.specialKeyBg)
      }
      row.addView(
        TextView(this).apply {
          text = label
          setTextColor(if (selected) palette.textOnAccent else palette.textSpecial)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
          typeface = Typeface.DEFAULT_BOLD
          gravity = Gravity.CENTER
          background = bg
          setPadding(dp(10), 0, dp(10), 0)
          layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            dp(26),
          ).apply {
            setMargins(dp(2), 0, dp(2), 0)
          }
          setOnClickListener { v ->
            triggerFeedback(v)
            if (query.isEmpty()) {
              activeKlipyQuery = ""
              klipySearchResults = emptyList()
              applyFullUiState()
              refreshKlipyTrendingIfNeeded(activeKlipyKind(), force = false)
            } else {
              runKlipySearch(query)
            }
          }
        }
      )
    }
    hsv.addView(row)
    return hsv
  }

  private fun activeKlipyKind(): String = when (activeStickerTab) {
    StickerTab.GIFS -> KlipyClient.KIND_GIF
    StickerTab.MEMES -> KlipyClient.KIND_MEME
    else -> KlipyClient.KIND_STICKER
  }

  private fun padGridRowToFourColumns(grid: GridLayout, itemCount: Int, tileH: Int) {
    val rem = itemCount % 4
    if (rem == 0) return
    repeat(4 - rem) {
      grid.addView(
        View(this).apply {
          layoutParams = GridLayout.LayoutParams().apply {
            width = 0
            height = tileH
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            setMargins(dp(3), dp(3), dp(3), dp(3))
          }
        }
      )
    }
  }

  private fun buildStickerTabButton(
    label: String,
    active: Boolean,
    weight: Float,
    palette: KeyboardPalette,
    onTap: () -> Unit,
  ): View = TextView(this).apply {
    text = label
    gravity = Gravity.CENTER
    setTextColor(if (active) palette.textOnAccent else palette.textSpecial)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
    typeface = Typeface.DEFAULT_BOLD
    val normalBg = createKeyDrawable(
      color = if (active) palette.accentKeyBg else palette.specialKeyBg,
      shadowColor = palette.keyShadow,
    )
    val pressedBg = createKeyDrawable(
      color = if (active) palette.accentKeyPressedBg else palette.specialKeyPressedBg,
      shadowColor = palette.keyShadow,
      shadowDepth = dp(1),
    )
    background = normalBg
    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
      setMargins(dp(3), 0, dp(3), 0)
    }
    setOnTouchListener { view, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          view.background = pressedBg
          triggerFeedback(view)
          onTap()
          true
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          view.background = normalBg
          true
        }
        else -> false
      }
    }
  }

  private fun populateSavedStickersScroll(scroll: ScrollView, palette: KeyboardPalette) {
    val stickers = StickerStore.list(filesDir)
    if (stickers.isEmpty()) {
      scroll.addView(
        TextView(this).apply {
          text = "No saved stickers yet.\nTap + Add to pick stickers from your phone, or switch to Online for the QuickKeys pack."
          gravity = Gravity.CENTER
          setTextColor(palette.textSpecial)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
          setPadding(dp(16), dp(56), dp(16), dp(56))
          layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
          )
        }
      )
      return
    }

    val grid = GridLayout(this).apply {
      columnCount = 4
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }
    val tileH = dp(((74f * settings.clampedHeightPercent) / 100f).toInt().coerceIn(58, 108))

    stickers.forEach { entry ->
      val normalBg = createKeyDrawable(palette.keyBg, palette.keyShadow, shadowDepth = dp(2))
      val pressedBg = createKeyDrawable(palette.keyPressedBg, palette.keyShadow, shadowDepth = dp(1))
      val tile = FrameLayout(this).apply {
        background = normalBg
        setPadding(dp(5), dp(5), dp(5), dp(5))
        layoutParams = GridLayout.LayoutParams().apply {
          width = 0
          height = tileH
          columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
          setMargins(dp(3), dp(3), dp(3), dp(3))
        }
      }
      val iv = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Saved sticker"
        layoutParams = FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT,
        )
      }
      val cached = stickerThumbCache.get(entry.id)
      if (cached != null) {
        iv.setImageBitmap(cached)
      } else {
        val file = StickerStore.fileFor(filesDir, entry)
        submitTask(suggestionExecutor) {
          val bmp = decodeStickerThumbnail(file.absolutePath, 192)
          if (bmp != null) {
            stickerThumbCache.put(entry.id, bmp)
            mainHandler.post {
              if (!isServiceDestroyed) iv.setImageBitmap(bmp)
            }
          }
        }
      }
      tile.addView(iv)

      var longPressed = false
      var lpRunnable: Runnable? = null
      tile.setOnTouchListener { view, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            view.background = pressedBg
            triggerFeedback(view)
            longPressed = false
            val r = Runnable {
              longPressed = true
              view.background = normalBg
              view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
              pendingDeleteStickerId = entry.id
              pendingSaveOnlineSticker = null
              refreshTopBarIfNeeded(force = true)
            }
            lpRunnable = r
            mainHandler.postDelayed(r, SUGGESTION_LONG_PRESS_MS)
            true
          }
          MotionEvent.ACTION_UP -> {
            lpRunnable?.let { mainHandler.removeCallbacks(it) }
            lpRunnable = null
            view.background = normalBg
            if (!longPressed) sendSticker(entry)
            true
          }
          MotionEvent.ACTION_CANCEL -> {
            lpRunnable?.let { mainHandler.removeCallbacks(it) }
            lpRunnable = null
            view.background = normalBg
            true
          }
          else -> false
        }
      }
      grid.addView(tile)
    }
    padGridRowToFourColumns(grid, stickers.size, tileH)
    scroll.addView(grid)
  }

  private fun populateKlipyAndPackScroll(scroll: ScrollView, palette: KeyboardPalette) {
    val showPack = activeStickerTab == StickerTab.STICKERS && activeKlipyQuery.isEmpty() && onlineStickers.isNotEmpty()
    val klipyItems = when {
      activeKlipyQuery.isNotEmpty() -> klipySearchResults
      activeStickerTab == StickerTab.GIFS -> klipyGifs
      activeStickerTab == StickerTab.MEMES -> klipyMemes
      else -> klipyStickers
    }

    if (!showPack && klipyItems.isEmpty()) {
      val msg = when {
        isLoadingKlipy -> if (activeKlipyQuery.isNotEmpty()) "Searching KLIPY for \"$activeKlipyQuery\"…" else "Loading trending from KLIPY…"
        klipyError != null -> "$klipyError\nTap ↻ to retry."
        else -> "No results found.\nTry another category or tap ↻."
      }
      scroll.addView(
        TextView(this).apply {
          text = msg
          gravity = Gravity.CENTER
          setTextColor(palette.textSpecial)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
          setPadding(dp(16), dp(48), dp(16), dp(48))
          layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
          )
        }
      )
      return
    }

    val grid = GridLayout(this).apply {
      columnCount = 4
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }
    val tileH = dp(((74f * settings.clampedHeightPercent) / 100f).toInt().coerceIn(58, 108))
    var totalAdded = 0

    // Show user's custom GitHub sticker pack FIRST on the Stickers tab
    if (showPack) {
      onlineStickers.forEach { entry ->
        val cacheKey = "on_${entry.id}"
        val normalBg = createKeyDrawable(palette.keyBg, palette.keyShadow, shadowDepth = dp(2))
        val pressedBg = createKeyDrawable(palette.keyPressedBg, palette.keyShadow, shadowDepth = dp(1))
        val tile = FrameLayout(this).apply {
          background = normalBg
          setPadding(dp(5), dp(5), dp(5), dp(5))
          layoutParams = GridLayout.LayoutParams().apply {
            width = 0
            height = tileH
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            setMargins(dp(3), dp(3), dp(3), dp(3))
          }
        }
        val iv = ImageView(this).apply {
          scaleType = ImageView.ScaleType.FIT_CENTER
          contentDescription = entry.name
          layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val cachedBmp = stickerThumbCache.get(cacheKey)
        if (cachedBmp != null) {
          iv.setImageBitmap(cachedBmp)
        } else {
          submitTask(networkExecutor) {
            val file = OnlineStickerClient.ensureDownloaded(filesDir, entry) ?: return@submitTask
            val bmp = decodeStickerThumbnail(file.absolutePath, 192) ?: return@submitTask
            stickerThumbCache.put(cacheKey, bmp)
            mainHandler.post { if (!isServiceDestroyed) iv.setImageBitmap(bmp) }
          }
        }
        tile.addView(iv)
        var longPressed = false
        var lpRunnable: Runnable? = null
        tile.setOnTouchListener { view, event ->
          when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
              view.background = pressedBg
              triggerFeedback(view)
              longPressed = false
              val r = Runnable {
                longPressed = true
                view.background = normalBg
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                pendingSaveOnlineSticker = entry
                pendingSaveKlipyItem = null
                pendingDeleteStickerId = null
                refreshTopBarIfNeeded(force = true)
              }
              lpRunnable = r
              mainHandler.postDelayed(r, SUGGESTION_LONG_PRESS_MS)
              true
            }
            MotionEvent.ACTION_UP -> {
              lpRunnable?.let { mainHandler.removeCallbacks(it) }
              lpRunnable = null
              view.background = normalBg
              if (!longPressed) sendOnlineSticker(entry)
              true
            }
            MotionEvent.ACTION_CANCEL -> {
              lpRunnable?.let { mainHandler.removeCallbacks(it) }
              lpRunnable = null
              view.background = normalBg
              true
            }
            else -> false
          }
        }
        grid.addView(tile)
        totalAdded++
      }
    }

    // KLIPY live trending / search stickers & GIFs
    klipyItems.forEach { item ->
      val cacheKey = "kl_${item.kind}_${item.id}"
      val normalBg = createKeyDrawable(palette.keyBg, palette.keyShadow, shadowDepth = dp(2))
      val pressedBg = createKeyDrawable(palette.keyPressedBg, palette.keyShadow, shadowDepth = dp(1))
      val tile = FrameLayout(this).apply {
        background = normalBg
        setPadding(dp(4), dp(4), dp(4), dp(4))
        layoutParams = GridLayout.LayoutParams().apply {
          width = 0
          height = tileH
          columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
          setMargins(dp(3), dp(3), dp(3), dp(3))
        }
      }
      val iv = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = item.title.ifEmpty { "KLIPY ${item.kind}" }
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
      }
      val cachedBmp = stickerThumbCache.get(cacheKey)
      if (cachedBmp != null) {
        iv.setImageBitmap(cachedBmp)
      } else {
        submitTask(networkExecutor) {
          val file = KlipyClient.ensureDownloaded(filesDir, item, isThumb = true) ?: return@submitTask
          val bmp = decodeStickerThumbnail(file.absolutePath, 192) ?: return@submitTask
          stickerThumbCache.put(cacheKey, bmp)
          mainHandler.post { if (!isServiceDestroyed) iv.setImageBitmap(bmp) }
        }
      }
      tile.addView(iv)
      var longPressed = false
      var lpRunnable: Runnable? = null
      tile.setOnTouchListener { view, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            view.background = pressedBg
            triggerFeedback(view)
            longPressed = false
            val r = Runnable {
              longPressed = true
              view.background = normalBg
              view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
              pendingSaveKlipyItem = item
              pendingSaveOnlineSticker = null
              pendingDeleteStickerId = null
              refreshTopBarIfNeeded(force = true)
            }
            lpRunnable = r
            mainHandler.postDelayed(r, SUGGESTION_LONG_PRESS_MS)
            true
          }
          MotionEvent.ACTION_UP -> {
            lpRunnable?.let { mainHandler.removeCallbacks(it) }
            lpRunnable = null
            view.background = normalBg
            if (!longPressed) sendKlipyItem(item)
            true
          }
          MotionEvent.ACTION_CANCEL -> {
            lpRunnable?.let { mainHandler.removeCallbacks(it) }
            lpRunnable = null
            view.background = normalBg
            true
          }
          else -> false
        }
      }
      grid.addView(tile)
      totalAdded++
    }

    padGridRowToFourColumns(grid, totalAdded, tileH)
    scroll.addView(grid)
  }

  private fun refreshKlipyTrendingIfNeeded(kind: String, force: Boolean) {
    if (isLoadingKlipy) return
    val current = when (kind) {
      KlipyClient.KIND_GIF -> klipyGifs
      KlipyClient.KIND_MEME -> klipyMemes
      else -> klipyStickers
    }
    if (!force && current.isNotEmpty() && !KlipyClient.isTrendingStale(filesDir, kind)) {
      return
    }
    isLoadingKlipy = true
    klipyError = null
    if (isStickersPanelOpen && activeStickerTab != StickerTab.SAVED) {
      refreshTopBarIfNeeded(force = true)
      if (current.isEmpty()) applyFullUiState()
    }
    submitTask(networkExecutor) {
      val fetched = KlipyClient.fetchTrending(filesDir, kind, limit = 24)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        isLoadingKlipy = false
        if (fetched != null) {
          when (kind) {
            KlipyClient.KIND_GIF -> klipyGifs = fetched
            KlipyClient.KIND_MEME -> klipyMemes = fetched
            else -> klipyStickers = fetched
          }
          klipyError = null
        } else if (current.isEmpty()) {
          klipyError = "Offline — couldn't reach KLIPY."
        }
        if (isStickersPanelOpen && activeStickerTab != StickerTab.SAVED) {
          applyFullUiState()
        }
      }
    }
  }

  private fun runKlipySearch(query: String) {
    val clean = query.trim()
    val kind = activeKlipyKind()
    activeKlipyQuery = clean
    klipySearchResults = emptyList()
    isLoadingKlipy = true
    klipyError = null
    applyFullUiState()
    submitTask(networkExecutor) {
      val fetched = KlipyClient.search(kind, clean, limit = 24)
      mainHandler.post {
        if (isServiceDestroyed || activeKlipyQuery != clean) return@post
        isLoadingKlipy = false
        if (fetched != null) {
          klipySearchResults = fetched
          klipyError = null
        } else {
          klipyError = "Offline — couldn't search KLIPY."
        }
        if (isStickersPanelOpen && activeStickerTab != StickerTab.SAVED) {
          applyFullUiState()
        }
      }
    }
  }

  private fun saveKlipyItemToLocal(item: KlipyItem) {
    showTransientStatus("Saving sticker…")
    submitTask(networkExecutor) {
      val cached = KlipyClient.ensureDownloaded(filesDir, item, isThumb = false)
      val saved = try {
        cached?.inputStream()?.use { stream ->
          StickerStore.addFromStream(filesDir, stream, item.mimeType)
        }
      } catch (_: Exception) {
        null
      }
      mainHandler.post {
        if (isServiceDestroyed) return@post
        if (saved != null) {
          stickerThumbCache.evictAll()
          sharedPrefs.edit()
            .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
            .apply()
          showTransientStatus("Saved to My Stickers!", autoClearMs = 1400L)
        } else {
          showTransientStatus("Could not save sticker", autoClearMs = 2000L)
        }
      }
    }
  }

  private fun sendKlipyItem(item: KlipyItem) {
    val cached = KlipyClient.cachedFileFor(filesDir, item, isThumb = false)
    if (cached.exists() && cached.length() > 0L) {
      commitStickerFile(cached, item.mimeType)
      return
    }
    showTransientStatus("Loading ${item.kind}…")
    submitTask(networkExecutor) {
      val file = KlipyClient.ensureDownloaded(filesDir, item, isThumb = false)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        if (file != null) {
          commitStickerFile(file, item.mimeType)
        } else {
          showTransientStatus("Couldn't download ${item.kind}", autoClearMs = 2200L)
        }
      }
    }
  }

  private fun refreshOnlineStickersIfNeeded(force: Boolean) {
    if (isLoadingOnlineManifest) return
    if (!force && onlineStickers.isNotEmpty() && !OnlineStickerClient.isManifestStale(filesDir)) {
      return
    }
    isLoadingOnlineManifest = true
    onlineStickersError = null
    if (isStickersPanelOpen && activeStickerTab == StickerTab.STICKERS) {
      refreshTopBarIfNeeded(force = true)
      if (onlineStickers.isEmpty()) applyFullUiState()
    }
    submitTask(networkExecutor) {
      val fetched = OnlineStickerClient.fetchManifestRemote(filesDir, forceRefresh = force)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        isLoadingOnlineManifest = false
        if (fetched != null) {
          onlineStickers = fetched
          onlineStickersError = null
        } else if (onlineStickers.isEmpty()) {
          onlineStickersError = "Offline — couldn't load online stickers."
        }
        if (isStickersPanelOpen && activeStickerTab == StickerTab.STICKERS) {
          applyFullUiState()
        }
      }
    }
  }

  private fun saveOnlineStickerToLocal(entry: OnlineStickerEntry) {
    showTransientStatus("Saving sticker…")
    submitTask(networkExecutor) {
      val cached = OnlineStickerClient.ensureDownloaded(filesDir, entry)
      val saved = try {
        cached?.inputStream()?.use { stream ->
          StickerStore.addFromStream(filesDir, stream, entry.mimeType)
        }
      } catch (_: Exception) {
        null
      }
      mainHandler.post {
        if (isServiceDestroyed) return@post
        if (saved != null) {
          stickerThumbCache.evictAll()
          sharedPrefs.edit()
            .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
            .apply()
          showTransientStatus("Saved to My Stickers!", autoClearMs = 1400L)
        } else {
          showTransientStatus("Could not save sticker", autoClearMs = 2000L)
        }
      }
    }
  }

  private fun sendOnlineSticker(entry: OnlineStickerEntry) {
    val cached = OnlineStickerClient.cachedFileFor(filesDir, entry)
    if (cached.exists() && cached.length() > 0L) {
      commitStickerFile(cached, entry.mimeType)
      return
    }
    showTransientStatus("Loading sticker…")
    submitTask(networkExecutor) {
      val file = OnlineStickerClient.ensureDownloaded(filesDir, entry)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        if (file != null) {
          commitStickerFile(file, entry.mimeType)
        } else {
          showTransientStatus("Couldn't download sticker", autoClearMs = 2200L)
        }
      }
    }
  }

  private fun openStickerPickerOverlay() {
    try {
      startActivity(
        Intent(this, StickerPickerActivity::class.java).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      )
    } catch (_: Exception) {
      openSettingsActivity(requestMic = false, addSticker = true)
    }
  }

  private fun decodeStickerThumbnail(path: String, maxSizePx: Int): Bitmap? = try {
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

  private fun sendSticker(entry: StickerEntry) {
    val file = StickerStore.fileFor(filesDir, entry)
    if (!file.exists()) {
      StickerStore.delete(filesDir, entry.id)
      stickerThumbCache.remove(entry.id)
      applyFullUiState()
      return
    }
    commitStickerFile(file, entry.mimeType)
  }

  private fun commitStickerFile(file: File, mimeType: String) {
    val info = currentInputEditorInfo ?: return
    val ic = currentInputConnection ?: return
    val accepted = EditorInfoCompat.getContentMimeTypes(info)
    if (!StickerStore.mimeMatches(accepted, mimeType)) {
      showTransientStatus("This app doesn't support stickers here", autoClearMs = 2400L)
      return
    }
    try {
      val contentUri = FileProvider.getUriForFile(
        this,
        "$packageName${StickerStore.AUTHORITY_SUFFIX}",
        file,
      )
      val inputContent = InputContentInfoCompat(
        contentUri,
        ClipDescription("Sticker", arrayOf(mimeType)),
        null,
      )
      val ok = InputConnectionCompat.commitContent(
        ic,
        info,
        inputContent,
        InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
        null,
      )
      if (ok) {
        showTransientStatus("Sticker sent", autoClearMs = 1100L)
      } else {
        showTransientStatus("Could not send sticker here", autoClearMs = 2200L)
      }
    } catch (_: Exception) {
      showTransientStatus("Could not send sticker", autoClearMs = 2200L)
    }
  }

  private fun populateClipboardBar(bar: LinearLayout, palette: KeyboardPalette) {
    bar.addView(
      buildSolidIconButton(
        iconRes = R.drawable.ic_close,
        contentDesc = "Close clipboard",
        palette = palette,
        fixedWidthDp = 38,
      ) {
        isClipboardPanelOpen = false
        applyFullUiState()
      }
    )
    val pinnedCount = clipboardHistory.pinnedItems().size
    val recentCount = clipboardHistory.recentItems().size
    val title = if (pinnedCount > 0) {
      "Clipboard • $pinnedCount pin • $recentCount/10"
    } else {
      "Clipboard ($recentCount/10)"
    }
    bar.addView(
      TextView(this).apply {
        text = title
        setTextColor(palette.textPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(6), 0)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
      }
    )
    bar.addView(
      buildSolidTextChip(
        label = "Paste",
        palette = palette,
        accent = true,
      ) {
        pasteLatestClip()
      }
    )
  }

  private fun buildClipboardPanel(palette: KeyboardPalette): View {
    val pinned = clipboardHistory.pinnedItems()
    val recent = clipboardHistory.recentItems()
    val latestText = resolveLatestClipText()

    val wrapper = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(4), dp(2), dp(4), 0)
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    val scroll = ScrollView(this).apply {
      isVerticalScrollBarEnabled = false
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(settings.effectivePanelScrollHeightDp()),
      )
    }

    val list = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    fun addSectionHeader(label: String) {
      list.addView(
        TextView(this).apply {
          text = label
          setTextColor(palette.textSpecial)
          alpha = 0.85f
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
          typeface = Typeface.DEFAULT_BOLD
          setPadding(dp(8), dp(6), dp(8), dp(2))
        }
      )
    }

    fun addEntryCard(entry: ClipboardEntry) {
      val isLatest = latestText != null && entry.text == latestText
      val normalBg = createKeyDrawable(
        color = palette.keyBg,
        shadowColor = palette.keyShadow,
        shadowDepth = dp(2),
      )
      val pressedBg = createKeyDrawable(
        color = palette.keyPressedBg,
        shadowColor = palette.keyShadow,
        shadowDepth = dp(1),
      )

      val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = normalBg
        setPadding(dp(10), dp(6), dp(4), dp(6))
        layoutParams = LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
          setMargins(dp(2), dp(3), dp(2), dp(3))
        }
      }

      val textCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(38)
        setPadding(0, dp(2), dp(6), dp(2))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

        addView(
          TextView(this@QuickKeysImeService).apply {
            text = entry.text.replace("\r\n", " ↵ ").replace("\n", " ↵ ")
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
          }
        )
        if (isLatest) {
          addView(
            TextView(this@QuickKeysImeService).apply {
              text = "Latest • used by Paste"
              setTextColor(palette.accentKeyBg)
              setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
              typeface = Typeface.DEFAULT_BOLD
            }
          )
        }

        setOnTouchListener { _, event ->
          when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
              row.background = pressedBg
              triggerFeedback(row)
              true
            }
            MotionEvent.ACTION_UP -> {
              row.background = normalBg
              commitClipText(entry.text)
              true
            }
            MotionEvent.ACTION_CANCEL -> {
              row.background = normalBg
              true
            }
            else -> false
          }
        }
      }
      row.addView(textCol)

      val pinBtn = ImageView(this).apply {
        setImageResource(if (entry.pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin)
        setColorFilter(if (entry.pinned) palette.accentKeyBg else palette.textSpecial)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = if (entry.pinned) "Unpin clip" else "Pin clip"
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        setOnClickListener { view ->
          triggerFeedback(view)
          clipboardHistory.togglePin(entry.text)
          saveClipboardAsync()
          applyFullUiState()
        }
      }
      row.addView(pinBtn)

      val deleteBtn = ImageView(this).apply {
        setImageResource(R.drawable.ic_trash)
        setColorFilter(palette.textSpecial)
        alpha = 0.85f
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = "Delete clip"
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(38))
        setOnClickListener { view ->
          triggerFeedback(view)
          clipboardHistory.remove(entry.text)
          saveClipboardAsync()
          applyFullUiState()
        }
      }
      row.addView(deleteBtn)

      list.addView(row)
    }

    if (pinned.isEmpty() && recent.isEmpty()) {
      list.addView(
        TextView(this).apply {
          text = "Copy or cut text anywhere.\nYour last 10 clips will appear here\nand can be pinned."
          gravity = Gravity.CENTER
          setTextColor(palette.textSpecial)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
          setPadding(dp(16), dp(64), dp(16), dp(64))
          layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
          )
        }
      )
    } else {
      if (pinned.isNotEmpty()) {
        addSectionHeader("PINNED (${pinned.size})")
        pinned.forEach(::addEntryCard)
      }
      if (recent.isNotEmpty()) {
        addSectionHeader("RECENT (${recent.size}/10)")
        recent.forEach(::addEntryCard)
      }
    }

    scroll.addView(list)
    wrapper.addView(scroll)

    val bottomRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      ).apply {
        topMargin = dp(6)
      }
    }
    if (recent.isNotEmpty()) {
      bottomRow.addView(buildSimpleEmojiKey("Clear", 0.9f, palette) {
        clipboardHistory.clearUnpinned()
        saveClipboardAsync()
        applyFullUiState()
      })
    }
    bottomRow.addView(buildSimpleEmojiKey("Paste Latest", 1.35f, palette) {
      pasteLatestClip()
    })
    bottomRow.addView(buildSimpleEmojiKey("Back", 0.95f, palette) {
      isClipboardPanelOpen = false
      applyFullUiState()
    })
    wrapper.addView(bottomRow)

    return wrapper
  }

  private fun saveClipboardAsync() {
    val snap = clipboardHistory.snapshot()
    submitTask(suggestionExecutor) {
      ClipboardHistoryStore.save(clipboardFile, snap)
    }
  }

  private fun clearPendingClipboardImage() {
    pendingClipboardImageUri = null
    pendingClipboardImageMime = null
    pendingClipboardImageKey = null
  }

  private fun extractClipboardImage(clip: ClipData): Triple<Uri, String, String>? {
    if (clip.itemCount <= 0) return null
    val desc = clip.description
    val descHasImage = desc?.hasMimeType("image/*") == true ||
      desc?.let { d -> (0 until d.mimeTypeCount).any { d.getMimeType(it).startsWith("image/", ignoreCase = true) } } == true

    for (i in 0 until clip.itemCount) {
      val uri = clip.getItemAt(i)?.uri ?: continue
      val resolverMime = try {
        contentResolver.getType(uri)
      } catch (_: Exception) {
        null
      }
      val isImage = resolverMime?.startsWith("image/", ignoreCase = true) == true || descHasImage
      if (isImage) {
        val descMime = desc?.let { d ->
          (0 until d.mimeTypeCount)
            .map { d.getMimeType(it) }
            .firstOrNull { it.startsWith("image/", ignoreCase = true) && !it.endsWith("/*") }
        }
        val mime = StickerStore.normalizeMimeType(resolverMime ?: descMime)
        val ts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) desc?.timestamp ?: 0L else 0L
        val key = "${uri}|$ts"
        return Triple(uri, mime, key)
      }
    }
    return null
  }

  private fun savePendingClipboardImage() {
    val uri = pendingClipboardImageUri ?: return
    val mime = pendingClipboardImageMime
    val key = pendingClipboardImageKey
    dismissedClipboardImageKey = key
    clearPendingClipboardImage()
    refreshTopBarIfNeeded(force = true)

    submitTask(suggestionExecutor) {
      val saved = try {
        contentResolver.openInputStream(uri)?.use { stream ->
          StickerStore.addFromStream(filesDir, stream, mime)
        }
      } catch (_: Exception) {
        null
      }
      mainHandler.post {
        if (isServiceDestroyed) return@post
        if (saved != null) {
          stickerThumbCache.evictAll()
          sharedPrefs.edit()
            .putLong(StickerStore.PREF_STICKERS_NONCE, System.currentTimeMillis())
            .apply()
          showTransientStatus("Saved to Stickers!", autoClearMs = 1500L)
          if (isStickersPanelOpen) applyFullUiState()
        } else {
          showTransientStatus("Copy the image again to save", autoClearMs = 2200L)
        }
      }
    }
  }

  private fun captureCurrentClip(refreshUi: Boolean) {
    val clip = try {
      clipboardManager.primaryClip
    } catch (_: Exception) {
      null
    } ?: return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val isSensitive = clip.description?.extras?.getBoolean(
        ClipDescription.EXTRA_IS_SENSITIVE,
        false,
      ) == true
      if (isSensitive) {
        clearPendingClipboardImage()
        return
      }
    }
    if (clip.itemCount <= 0) return

    val img = extractClipboardImage(clip)
    if (img != null) {
      val (uri, mime, key) = img
      if (key != dismissedClipboardImageKey) {
        pendingClipboardImageUri = uri
        pendingClipboardImageMime = mime
        pendingClipboardImageKey = key
      }
      if (refreshUi && !isServiceDestroyed) {
        mainHandler.post {
          if (!isServiceDestroyed) {
            refreshTopBarIfNeeded(force = true)
          }
        }
      }
      // Do not pollute text clipboard history with content:// URI strings
      return
    }

    // Text clip arrived — clear any stale copied-image chip
    if (pendingClipboardImageUri != null) {
      clearPendingClipboardImage()
      if (refreshUi && !isServiceDestroyed) {
        mainHandler.post {
          if (!isServiceDestroyed) refreshTopBarIfNeeded(force = true)
        }
      }
    }

    val text = try {
      clip.getItemAt(0)?.coerceToText(this)?.toString()
    } catch (_: Exception) {
      null
    } ?: return

    if (isAwaitingOtp && refreshUi) {
      val clipOtp = OtpExtractor.extract(text, requireKeyword = false)
      if (clipOtp != null) {
        mainHandler.post {
          if (!isServiceDestroyed && isAwaitingOtp) {
            onOtpDetected(clipOtp)
          }
        }
      }
    }

    if (clipboardHistory.addClip(text)) {
      saveClipboardAsync()
      if (refreshUi && isClipboardPanelOpen && !isServiceDestroyed) {
        mainHandler.post {
          if (!isServiceDestroyed && isClipboardPanelOpen) {
            applyFullUiState()
          }
        }
      }
    }
  }

  private fun resolveLatestClipText(): String? {
    val systemClip = try {
      val clip = clipboardManager.primaryClip ?: return clipboardHistory.latestCopiedText()
      if (extractClipboardImage(clip) != null) return clipboardHistory.latestCopiedText()
      clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
    } catch (_: Exception) {
      null
    }
    if (!systemClip.isNullOrBlank()) return systemClip
    return clipboardHistory.latestCopiedText()
  }

  private fun commitClipText(text: String) {
    val ic = currentInputConnection ?: return
    ic.commitText(text, 1)
    isAtSentenceStart = false
    isClipboardPanelOpen = false
    applyFullUiState()
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun pasteLatestClip() {
    val latest = resolveLatestClipText()
    if (latest.isNullOrEmpty()) {
      showTransientStatus("Clipboard is empty", autoClearMs = 1600L)
      return
    }
    commitClipText(latest)
    showTransientStatus("Pasted latest", autoClearMs = 1200L)
  }

  private fun onStickersButtonClick() {
    isStickersPanelOpen = true
    isClipboardPanelOpen = false
    isOptionsMenuOpen = false
    isFontsPanelOpen = false
    isAiMenuOpen = false
    pendingDeleteStickerId = null
    pendingSaveOnlineSticker = null
    pendingSaveKlipyItem = null
    lastStatusMessage = null
    if (!hasPickedStickersTab) {
      activeStickerTab = StickerTab.STICKERS
    }
    applyFullUiState()
    if (activeStickerTab == StickerTab.STICKERS) {
      refreshOnlineStickersIfNeeded(force = false)
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_STICKER, force = false)
    } else if (activeStickerTab == StickerTab.GIFS) {
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_GIF, force = false)
    } else if (activeStickerTab == StickerTab.MEMES) {
      refreshKlipyTrendingIfNeeded(KlipyClient.KIND_MEME, force = false)
    }
  }

  private fun onClipboardButtonClick() {
    captureCurrentClip(refreshUi = false)
    isClipboardPanelOpen = true
    isOptionsMenuOpen = false
    isFontsPanelOpen = false
    isAiMenuOpen = false
    lastStatusMessage = null
    applyFullUiState()
  }

  private fun onVoiceButtonClick() {
    if (voiceHelper.isListening) {
      voiceHelper.stop()
      return
    }
    val granted = ContextCompat.checkSelfPermission(
      this,
      Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED
    if (!granted) {
      showTransientStatus("Allow microphone in QuickKeys", autoClearMs = 2500L)
      openSettingsActivity(requestMic = true)
      return
    }
    voiceHelper.start()
  }

  private fun onTranslateButtonClick() {
    val target = extractTargetSnippet() ?: run {
      showTransientStatus("Type text first to translate", autoClearMs = 2000L)
      return
    }
    val (original, isSelected) = target
    val targetCode = settings.translateTargetCode
    offlineTranslator.translateFromEnglish(
      text = original,
      targetCode = targetCode,
      onStatus = { status -> showTransientStatus(status) },
      onResult = { translated ->
        replaceTargetSnippet(original, translated, isSelected)
        lastRewriteUndo = original to translated
        showTransientStatus("Translated to ${OfflineTranslator.labelFor(targetCode)}", autoClearMs = 4500L)
      },
      onNeedsAiFallback = { langLabel ->
        translateWithGeminiFallback(original, isSelected, langLabel)
      },
      onError = { err -> showTransientStatus(err, autoClearMs = 3000L) },
    )
  }

  private fun translateWithGeminiFallback(
    original: String,
    isSelected: Boolean,
    langLabel: String,
  ) {
    val apiKey = aiKeyStore.getKey()
    if (apiKey.isNullOrBlank()) {
      showTransientStatus("Connect Gemini AI in QuickKeys for $langLabel", autoClearMs = 3500L)
      openSettingsActivity(requestMic = false)
      return
    }
    showTransientStatus("Translating to $langLabel…")
    submitTask(aiExecutor) {
      val result = GeminiClient.translateText(apiKey, original, langLabel)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        when (result) {
          is AiResult.Success -> {
            replaceTargetSnippet(original, result.text, isSelected)
            lastRewriteUndo = original to result.text
            showTransientStatus("Translated to $langLabel", autoClearMs = 4500L)
          }
          is AiResult.Error -> {
            showTransientStatus(result.message, autoClearMs = 3000L)
          }
        }
      }
    }
  }

  private fun onAiButtonClick() {
    if (!aiKeyStore.hasKey()) {
      showTransientStatus("Connect Gemini AI in QuickKeys", autoClearMs = 2500L)
      openSettingsActivity(requestMic = false)
      return
    }
    lastStatusMessage = null
    isAiMenuOpen = !isAiMenuOpen
    isOptionsMenuOpen = false
    refreshTopBarIfNeeded(force = true)
  }

  private fun runAiRewrite(action: AiRewriteAction) {
    val apiKey = aiKeyStore.getKey() ?: run {
      isAiMenuOpen = false
      openSettingsActivity(requestMic = false)
      return
    }
    val target = extractTargetSnippet() ?: run {
      showTransientStatus("Type text first for AI", autoClearMs = 2000L)
      return
    }
    val (original, isSelected) = target
    isAiMenuOpen = false
    showTransientStatus("Polishing…")
    submitTask(aiExecutor) {
      val result = GeminiClient.rewriteText(apiKey, original, action)
      mainHandler.post {
        if (isServiceDestroyed) return@post
        when (result) {
          is AiResult.Success -> {
            replaceTargetSnippet(original, result.text, isSelected)
            lastRewriteUndo = original to result.text
            showTransientStatus("Updated (${action.label})", autoClearMs = 4500L)
          }
          is AiResult.Error -> {
            showTransientStatus(result.message, autoClearMs = 3000L)
          }
        }
      }
    }
  }

  private fun extractTargetSnippet(): Pair<String, Boolean>? {
    val ic = currentInputConnection ?: return null
    val selected = ic.getSelectedText(0)?.toString().orEmpty()
    if (selected.isNotBlank()) {
      return selected.take(400) to true
    }
    val before = ic.getTextBeforeCursor(400, 0)?.toString().orEmpty()
    if (before.isBlank()) return null
    return before to false
  }

  private fun replaceTargetSnippet(original: String, replacement: String, wasSelected: Boolean) {
    val ic = currentInputConnection ?: return
    if (wasSelected) {
      ic.commitText(replacement, 1)
    } else {
      ic.deleteSurroundingText(original.length, 0)
      ic.commitText(replacement, 1)
    }
    isAtSentenceStart = false
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun undoLastRewrite() {
    val undo = lastRewriteUndo ?: return
    val ic = currentInputConnection ?: return
    val (original, replaced) = undo
    val before = ic.getTextBeforeCursor(replaced.length, 0)?.toString().orEmpty()
    if (before == replaced) {
      ic.deleteSurroundingText(replaced.length, 0)
      ic.commitText(original, 1)
      showTransientStatus("Restored original text", autoClearMs = 1500L)
    }
    lastRewriteUndo = null
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun openSettingsActivity(requestMic: Boolean, addSticker: Boolean = false) {
    val intent = Intent(this, MainActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (requestMic) putExtra(MainActivity.EXTRA_REQUEST_MIC, true)
      if (addSticker) putExtra(MainActivity.EXTRA_ADD_STICKER, true)
    }
    startActivity(intent)
  }

  private fun updateKeyboardKeys(
    palette: KeyboardPalette = currentPalette(),
  ) {
    val rows = KeyboardLayouts.rowsFor(
      mode = mode,
      shiftState = shiftState,
      showNumberRow = settings.showNumberRow,
      enterLabel = enterLabelFor(currentEnterAction),
      isPhoneField = currentIsPhoneField,
    )
    keyboardView?.configure(
      rows = rows,
      palette = palette,
      isAlphaMode = mode == KeyboardMode.ALPHA,
      isDialpadMode = mode == KeyboardMode.DIALPAD,
      hasNumberRow = settings.showNumberRow,
      shiftActive = shiftState != ShiftState.OFF,
      rowHeightDp = settings.effectiveRowHeightDp(),
      commitOnDown = settings.fastTypingMode,
      showKeyPopup = settings.keyPopupEnabled,
    )
  }

  private fun createSuggestionSlot(isCenter: Boolean, palette: KeyboardPalette): TextView {
    val normalBg = if (isCenter) {
      solidSurfaceDrawable(
        fillColor = palette.suggestionCenterBg,
        strokeColor = palette.suggestionDivider,
        radiusDp = 9f,
      )
    } else {
      GradientDrawable().apply { setColor(Color.TRANSPARENT) }
    }
    val pressedBg = solidSurfaceDrawable(
      fillColor = palette.keyPressedBg,
      strokeColor = palette.suggestionDivider,
      radiusDp = 9f,
    )

    return TextView(this).apply {
      gravity = Gravity.CENTER
      maxLines = 1
      ellipsize = TextUtils.TruncateAt.END
      setPadding(dp(5), 0, dp(5), 0)
      setTextColor(if (isCenter) palette.textPrimary else palette.textSpecial)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCenter) 15f else 14f)
      typeface = if (isCenter) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
      background = normalBg
      layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
        if (isCenter) setMargins(dp(3), 0, dp(3), 0)
      }

      var longPressTriggered = false
      var longPressRunnable: Runnable? = null

      setOnTouchListener { view, event ->
        val word = (view as TextView).text?.toString().orEmpty()
        if (word.isEmpty()) return@setOnTouchListener false
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            view.background = pressedBg
            triggerFeedback(view)
            longPressTriggered = false
            val r = Runnable {
              longPressTriggered = true
              view.background = normalBg
              view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
              pendingDeleteSuggestion = word
              refreshTopBarIfNeeded(force = true)
            }
            longPressRunnable = r
            mainHandler.postDelayed(r, SUGGESTION_LONG_PRESS_MS)
            true
          }
          MotionEvent.ACTION_UP -> {
            longPressRunnable?.let { mainHandler.removeCallbacks(it) }
            longPressRunnable = null
            view.background = normalBg
            if (!longPressTriggered) {
              applySuggestion(word)
            }
            true
          }
          MotionEvent.ACTION_CANCEL -> {
            longPressRunnable?.let { mainHandler.removeCallbacks(it) }
            longPressRunnable = null
            view.background = normalBg
            true
          }
          else -> false
        }
      }
    }
  }

  private fun createSuggestionDivider(palette: KeyboardPalette): View = View(this).apply {
    setBackgroundColor(palette.suggestionDivider)
    layoutParams = LinearLayout.LayoutParams(dp(1), dp(20)).apply {
      setMargins(dp(2), 0, dp(2), 0)
    }
  }

  private fun scheduleSuggestionRefresh(delayMs: Long = SUGGESTION_DEBOUNCE_MS) {
    if (isServiceDestroyed || mode == KeyboardMode.EMOJI || mode == KeyboardMode.DIALPAD || isSensitiveField()) return
    mainHandler.removeCallbacks(refreshSuggestionsRunnable)
    if (delayMs <= 0L) {
      runSuggestionLookupAsync()
    } else {
      mainHandler.postDelayed(refreshSuggestionsRunnable, delayMs)
    }
  }

  private fun runSuggestionLookupAsync() {
    if (isServiceDestroyed || mode == KeyboardMode.EMOJI || mode == KeyboardMode.DIALPAD || isSensitiveField()) return
    val engine = suggestionEngine ?: return
    val reqId = suggestionRequestId.incrementAndGet()
    val before = currentInputConnection?.getTextBeforeCursor(120, 0)?.toString().orEmpty()
    val shouldCap = settings.autoCapEnabled && shiftState != ShiftState.OFF

    submitTask(suggestionExecutor) {
      if (isServiceDestroyed || reqId != suggestionRequestId.get()) return@submitTask
      val (prefix, prevWord, _) = SuggestionEngine.parseFullContext(before)
      val atStart = before.isBlank() || (prefix.isEmpty() && prevWord == null)
      val items = if (!atStart && settings.suggestionsEnabled) {
        engine.suggestForContext(before, forceCapitalize = shouldCap)
      } else {
        SuggestionBarItems()
      }
      if (isServiceDestroyed || reqId != suggestionRequestId.get()) return@submitTask
      mainHandler.post {
        if (!isServiceDestroyed && reqId == suggestionRequestId.get()) {
          isAtSentenceStart = atStart
          currentSuggestions = items
          refreshTopBarIfNeeded(force = false)
        }
      }
    }
  }

  private fun applySuggestionsToViews(items: SuggestionBarItems) {
    suggestionLeftView?.apply {
      text = items.left
      contentDescription = items.left.ifEmpty { "No suggestion" }
    }
    suggestionCenterView?.apply {
      text = items.center
      contentDescription = items.center.ifEmpty { "No suggestion" }
    }
    suggestionRightView?.apply {
      text = items.right
      contentDescription = items.right.ifEmpty { "No suggestion" }
    }
  }

  private fun applySuggestion(word: String) {
    val ic = currentInputConnection ?: return
    val before = ic.getTextBeforeCursor(120, 0)?.toString().orEmpty()
    val (prefix, prevWord, prevTwoWord) = SuggestionEngine.parseFullContext(before)

    val isPhraseCompletion = word.contains(' ')
    val wasAutoCorrection =
      !isPhraseCompletion &&
        prefix.isNotEmpty() &&
        !word.equals(prefix, ignoreCase = true) &&
        suggestionEngine?.findAutoCorrection(prefix, prevWord) != null

    if (!isPhraseCompletion && prefix.isNotEmpty() && word.equals(prefix, ignoreCase = true)) {
      if (suggestionEngine?.findAutoCorrection(prefix, prevWord) != null) {
        suppressWordForever(prefix)
      }
      pendingUndo = null
    }

    lastKeyCommitMs = System.currentTimeMillis()
    if (prefix.isNotEmpty()) {
      ic.deleteSurroundingText(prefix.length, 0)
    }
    ic.commitText("${transformWithActiveFont(word)} ", 1)
    isAtSentenceStart = false

    if (wasAutoCorrection) {
      setPendingUndo(AutoCorrectUndo(originalWord = prefix, correctedWord = word, trigger = " "))
      lastCorrectionOriginal = prefix.lowercase()
      wordsSinceLastCorrection = 0
    } else {
      pendingUndo = null
      onNormalWordCommitted()
      if (isPhraseCompletion) {
        val lead = listOfNotNull(prevTwoWord, prevWord).joinToString(" ")
        val fullPhrase = if (lead.isNotEmpty()) "$lead $word" else word
        suggestionEngine?.recordSentence(fullPhrase)
      } else {
        suggestionEngine?.recordWord(word, prevWord = prevWord, prevTwoWord = prevTwoWord)
      }
      scheduleSaveLearning()
    }

    if (mode == KeyboardMode.ALPHA && shiftState != ShiftState.CAPS_LOCK) {
      val previousShift = shiftState
      updateAutoCap(currentInputEditorInfo)
      if (shiftState != previousShift) updateKeyboardKeys()
    }
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun setPendingUndo(undo: AutoCorrectUndo) {
    pendingUndo = undo
    pendingUndoSetAtMs = System.currentTimeMillis()
  }

  private fun onNormalWordCommitted() {
    if (lastCorrectionOriginal != null) {
      wordsSinceLastCorrection++
      if (wordsSinceLastCorrection >= 2) {
        lastCorrectionOriginal = null
        wordsSinceLastCorrection = 0
      }
    }
  }

  private fun suppressWordForever(word: String) {
    val clean = word.trim().lowercase()
    if (clean.isEmpty()) return
    suggestionEngine?.suppressAutoCorrect(clean)
    keyboardPrefs.addSuppressedWord(clean)
    scheduleSaveLearning()
    if (lastCorrectionOriginal == clean) {
      lastCorrectionOriginal = null
      wordsSinceLastCorrection = 0
    }
  }

  private fun maybeAutoCorrectBeforeTrigger(trigger: String): Boolean {
    if (!settings.autoCorrectEnabled || settings.fontStyleId != "normal" || isSensitiveField()) return false
    val ic = currentInputConnection ?: return false
    val engine = suggestionEngine ?: return false

    val before = ic.getTextBeforeCursor(80, 0)?.toString().orEmpty()
    val (typedWord, prevWord) = SuggestionEngine.parseContext(before)
    if (typedWord.length < 2) return false
    // Skip autocorrect on @mentions, #hashtags, URLs/domains (site.com), file paths, and snake_case
    val charBeforeIdx = before.length - typedWord.length - 1
    if (charBeforeIdx >= 0) {
      val ch = before[charBeforeIdx]
      if (ch == '@' || ch == '#' || ch == '/' || ch == '.' || ch == '_') return false
    }

    val cleanTyped = typedWord.lowercase()
    if (cleanTyped == lastCorrectionOriginal) {
      suppressWordForever(typedWord)
      pendingUndo = null
      return false
    }

    val correction = engine.findAutoCorrection(typedWord, prevWord) ?: return false
    if (correction == typedWord) return false

    lastKeyCommitMs = System.currentTimeMillis()
    setPendingUndo(AutoCorrectUndo(originalWord = typedWord, correctedWord = correction, trigger = trigger))
    ic.deleteSurroundingText(typedWord.length, 0)
    ic.commitText(correction + trigger, 1)
    lastCorrectionOriginal = cleanTyped
    wordsSinceLastCorrection = 0
    return true
  }

  private fun tryUndoAutoCorrectOnBackspace(): Boolean {
    val undo = pendingUndo ?: return false
    val ic = currentInputConnection ?: return false
    val expected = undo.correctedWord + undo.trigger
    val before = ic.getTextBeforeCursor(expected.length, 0)?.toString().orEmpty()
    if (before != expected) {
      pendingUndo = null
      return false
    }

    lastKeyCommitMs = System.currentTimeMillis()
    pendingUndo = null
    pendingUndoSetAtMs = System.currentTimeMillis()
    ic.deleteSurroundingText(expected.length, 0)
    ic.commitText(undo.originalWord, 1)
    suppressWordForever(undo.originalWord)

    if (mode == KeyboardMode.ALPHA && shiftState != ShiftState.CAPS_LOCK) {
      val previousShift = shiftState
      updateAutoCap(currentInputEditorInfo)
      if (shiftState != previousShift) updateKeyboardKeys()
    }
    scheduleSuggestionRefresh(delayMs = 0L)
    return true
  }

  private fun isTriggerPunctuation(text: String): Boolean =
    text == "." || text == "," || text == "!" || text == "?" || text == ";" || text == ":"

  private fun recordCurrentWordIfNeeded(isSentenceEnd: Boolean = false) {
    if (isSensitiveField()) return
    val before = currentInputConnection?.getTextBeforeCursor(160, 0)?.toString().orEmpty()
    if (before.isBlank()) return
    if (isSentenceEnd) {
      val sentenceStart = maxOf(
        before.lastIndexOf('.'),
        before.lastIndexOf('!'),
        before.lastIndexOf('?'),
        before.lastIndexOf('\n'),
      )
      val sentence = if (sentenceStart >= 0) before.substring(sentenceStart + 1) else before
      val trimmed = sentence.trim()
      if (trimmed.isNotEmpty()) {
        onNormalWordCommitted()
        suggestionEngine?.recordSentence(trimmed)
        scheduleSaveLearning()
      }
      return
    }
    val (word, prevWord, prevTwoWord) = SuggestionEngine.parseFullContext(before)
    if (word.length >= 2) {
      onNormalWordCommitted()
      suggestionEngine?.recordWord(word, prevWord = prevWord, prevTwoWord = prevTwoWord)
      scheduleSaveLearning()
    }
  }

  private fun isSupportedEmoji(emoji: String): Boolean {
    if (emoji.isBlank()) return false
    // Always keep regional-indicator and subdivision flag emojis
    if (emoji.startsWith("\uD83C\uDFF4")) return true
    if (emoji.length == 4) {
      val cp0 = emoji.codePointAt(0)
      val cp1 = emoji.codePointAt(2)
      if (cp0 in 0x1F1E6..0x1F1FF && cp1 in 0x1F1E6..0x1F1FF) return true
    }
    // Check ZWJ sequences (e.g. 🙂‍↕️, 🙂‍↔️, 🐦‍🔥, 🍋‍🟩, 🍄‍🟫, ⛓️‍💥) that split into
    // two separate or overlapping emojis when the device font lacks the combined glyph.
    if (emoji.contains('\u200d')) {
      return emojiCheckPaint.hasGlyph(emoji)
    }
    // Also filter newer single codepoints (Emoji 15.1 / 16.0) missing from older system fonts.
    val firstCp = emoji.codePointAt(0)
    if (firstCp >= 0x1FAE0 || firstCp == 0x1FADC || firstCp == 0x1FADB || firstCp == 0x1FADA) {
      return emojiCheckPaint.hasGlyph(emoji)
    }
    return true
  }

  private fun supportedEmojisFor(category: EmojiCategory): List<String> {
    if (category.id == EmojiCatalog.RECENT_ID) {
      return category.emojis.filter { isSupportedEmoji(it) }
    }
    return filteredEmojiCache.getOrPut(category.id) {
      category.emojis.filter { isSupportedEmoji(it) }
    }
  }

  private fun buildEmojiPanel(palette: KeyboardPalette): View {
    val recents = keyboardPrefs.loadRecentEmojis().filter { isSupportedEmoji(it) }
    val allTabs = buildList {
      add(EmojiCategory(EmojiCatalog.RECENT_ID, R.drawable.ic_emoji_recent, "Recent emoji", recents))
      addAll(EmojiCatalog.CATEGORIES)
    }

    if (selectedEmojiCategoryId == EmojiCatalog.RECENT_ID && recents.isEmpty()) {
      selectedEmojiCategoryId = "smileys"
    }

    // Build flat continuous list in exact order: (Recent if non-empty) -> Smileys -> ... -> Flags
    val columns = 8
    val flatItems = ArrayList<Pair<String, Any>>() // categoryId to (String header OR List<String> row)
    val sectionStartIndex = HashMap<String, Int>()
    allTabs.forEach { cat ->
      val visible = supportedEmojisFor(cat)
      if (cat.id == EmojiCatalog.RECENT_ID && visible.isEmpty()) return@forEach
      sectionStartIndex[cat.id] = flatItems.size
      flatItems.add(cat.id to cat.label)
      visible.chunked(columns).forEach { row ->
        flatItems.add(cat.id to row)
      }
    }

    var activeTabId = if (sectionStartIndex.containsKey(selectedEmojiCategoryId)) {
      selectedEmojiCategoryId
    } else {
      "smileys"
    }

    val wrapper = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(4), dp(2), dp(4), 0)
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
      )
    }

    // 1. Gboard/Material category icon bar: circular ← back button + monochrome circular category tabs
    val headerRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      ).apply {
        bottomMargin = dp(2)
      }
    }

    val backCircleBg = GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(palette.specialKeyBg)
    }
    headerRow.addView(
      ImageView(this).apply {
        setImageResource(R.drawable.ic_arrow_back)
        setColorFilter(palette.textPrimary)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        contentDescription = "Back to keyboard"
        background = backCircleBg
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
          rightMargin = dp(6)
        }
        setOnClickListener { view ->
          triggerFeedback(view)
          mode = KeyboardMode.ALPHA
          updateAutoCap(currentInputEditorInfo)
          applyFullUiState()
          scheduleSuggestionRefresh(delayMs = 0L)
        }
      }
    )

    val tabScroll = HorizontalScrollView(this).apply {
      isHorizontalScrollBarEnabled = false
      layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
    }

    val tabRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      )
    }

    val tabViews = HashMap<String, ImageView>(allTabs.size)
    val tabBgs = HashMap<String, GradientDrawable>(allTabs.size)

    fun updateActiveTab(newId: String, scrollTabBar: Boolean) {
      if (newId == activeTabId) return
      val oldId = activeTabId
      activeTabId = newId
      selectedEmojiCategoryId = newId
      tabBgs[oldId]?.setColor(Color.TRANSPARENT)
      tabViews[oldId]?.let { v ->
        v.setColorFilter(palette.textSpecial)
        v.alpha = 0.85f
      }
      tabBgs[newId]?.setColor(palette.accentKeyBg)
      tabViews[newId]?.let { v ->
        v.setColorFilter(palette.textOnAccent)
        v.alpha = 1f
        if (scrollTabBar) {
          val targetX = (v.left - (tabScroll.width - v.width) / 2).coerceAtLeast(0)
          tabScroll.smoothScrollTo(targetX, 0)
        }
      }
    }

    lateinit var listView: ListView

    allTabs.forEach { cat ->
      val isSelected = cat.id == activeTabId
      val tabBg = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (isSelected) palette.accentKeyBg else Color.TRANSPARENT)
      }
      val tabView = ImageView(this).apply {
        setImageResource(cat.iconRes)
        setColorFilter(if (isSelected) palette.textOnAccent else palette.textSpecial)
        alpha = if (isSelected) 1f else 0.85f
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        contentDescription = cat.label
        background = tabBg
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
          setMargins(dp(2), 0, dp(2), 0)
        }
        setOnClickListener { view ->
          triggerFeedback(view)
          val targetIdx = sectionStartIndex[cat.id]
          if (targetIdx != null) {
            updateActiveTab(cat.id, scrollTabBar = true)
            listView.setSelectionFromTop(targetIdx, 0)
          } else if (cat.id == EmojiCatalog.RECENT_ID) {
            // Recent is empty — refresh only if user wants to see empty notice or stay at top
            listView.setSelectionFromTop(0, 0)
          }
        }
      }
      tabViews[cat.id] = tabView
      tabBgs[cat.id] = tabBg
      tabRow.addView(tabView)
    }
    tabScroll.addView(tabRow)
    headerRow.addView(tabScroll)
    wrapper.addView(headerRow)

    // 2. Continuous recycled 8-column emoji ListView (Smileys → ... → Flags)
    val cellHeightPx = dp(46)
    val viewTypeHeader = 0
    val viewTypeRow = 1

    listView = ListView(this).apply {
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(settings.effectivePanelScrollHeightDp() + 24),
      )
      divider = null
      dividerHeight = 0
      isVerticalScrollBarEnabled = false
      cacheColorHint = Color.TRANSPARENT
      setSelector(android.R.color.transparent)
      overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
      isMotionEventSplittingEnabled = false
      setPadding(0, 0, 0, dp(4))
      clipToPadding = false
      isScrollingCacheEnabled = false
      adapter = object : BaseAdapter() {
        override fun getCount(): Int = flatItems.size
        override fun getItem(position: Int): Any = flatItems[position].second
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int =
          if (flatItems[position].second is String) viewTypeHeader else viewTypeRow

        override fun areAllItemsEnabled(): Boolean = false
        override fun isEnabled(position: Int): Boolean = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
          val item = flatItems[position].second
          if (item is String) {
            val headerView = (convertView as? TextView) ?: TextView(this@QuickKeysImeService).apply {
              setTextColor(palette.textSpecial)
              alpha = 0.85f
              setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
              typeface = Typeface.DEFAULT
              includeFontPadding = false
              setPadding(dp(6), dp(8), dp(8), dp(4))
              layoutParams = android.widget.AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
              )
            }
            if (headerView.text != item) {
              headerView.text = item
            }
            return headerView
          }

          @Suppress("UNCHECKED_CAST")
          val rowEmojis = item as List<String>
          val rowView = (convertView as? LinearLayout) ?: LinearLayout(this@QuickKeysImeService).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            isMotionEventSplittingEnabled = false
            layoutParams = android.widget.AbsListView.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              cellHeightPx,
            )
            repeat(columns) {
              val cellBg = StateListDrawable().apply {
                addState(
                  intArrayOf(android.R.attr.state_pressed),
                  GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(8f)
                    setColor(palette.keyPressedBg)
                  },
                )
                addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
              }
              addView(
                TextView(this@QuickKeysImeService).apply {
                  gravity = Gravity.CENTER
                  includeFontPadding = false
                  isSingleLine = true
                  isSoundEffectsEnabled = false
                  setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
                  background = cellBg
                  layoutParams = LinearLayout.LayoutParams(0, cellHeightPx, 1f).apply {
                    setMargins(dp(1), 0, dp(1), 0)
                  }
                }
              )
            }
          }

          for (i in 0 until columns) {
            val cell = rowView.getChildAt(i) as TextView
            val emoji = rowEmojis.getOrNull(i)
            if (emoji != null) {
              cell.visibility = View.VISIBLE
              if (cell.text != emoji) {
                cell.text = emoji
              }
              cell.isClickable = true
              cell.setOnClickListener { view ->
                triggerFeedback(view)
                currentInputConnection?.commitText(emoji, 1)
                keyboardPrefs.recordRecentEmoji(emoji)
              }
            } else {
              cell.visibility = View.INVISIBLE
              cell.text = ""
              cell.isClickable = false
              cell.setOnClickListener(null)
            }
          }
          return rowView
        }
      }

      setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
        override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) = Unit
        override fun onScroll(
          view: android.widget.AbsListView?,
          firstVisibleItem: Int,
          visibleItemCount: Int,
          totalItemCount: Int,
        ) {
          if (firstVisibleItem in flatItems.indices) {
            val catId = flatItems[firstVisibleItem].first
            updateActiveTab(catId, scrollTabBar = true)
          }
        }
      })
    }

    // Jump straight to the active section (e.g. Smileys, or whichever tab was last selected)
    sectionStartIndex[activeTabId]?.let { startIdx ->
      if (startIdx > 0) listView.setSelectionFromTop(startIdx, 0)
    }

    wrapper.addView(listView)

    // 4. Bottom return bar
    val bottomBar = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(46),
      ).apply {
        topMargin = dp(6)
      }
    }
    bottomBar.addView(buildSimpleEmojiKey("ABC", 1.3f, palette) {
      mode = KeyboardMode.ALPHA
      updateAutoCap(currentInputEditorInfo)
      applyFullUiState()
      scheduleSuggestionRefresh(delayMs = 0L)
    })
    bottomBar.addView(buildSimpleEmojiKey("Stickers", 1.5f, palette) {
      mode = KeyboardMode.ALPHA
      isStickersPanelOpen = true
      applyFullUiState()
    })
    bottomBar.addView(buildSimpleEmojiKey("Space", 2.7f, palette) {
      currentInputConnection?.commitText(" ", 1)
    })
    bottomBar.addView(buildSimpleEmojiKey("⌫", 1.3f, palette) {
      handleBackspace()
    })
    wrapper.addView(bottomBar)

    return wrapper
  }

  private fun buildSimpleEmojiKey(
    label: String,
    weight: Float,
    palette: KeyboardPalette,
    onTap: () -> Unit,
  ): View = TextView(this).apply {
    text = label
    gravity = Gravity.CENTER
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
    setTextColor(palette.textSpecial)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length > 2) 13.5f else 19f)
    typeface = Typeface.DEFAULT_BOLD
    val normalBg = createKeyDrawable(palette.specialKeyBg, palette.keyShadow)
    val pressedBg = createKeyDrawable(palette.specialKeyPressedBg, palette.keyShadow, shadowDepth = dp(1))
    background = normalBg
    setPadding(dp(4), 0, dp(4), dp(2))
    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
      setMargins(dp(3), 0, dp(3), 0)
    }
    setOnTouchListener { view, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          view.background = pressedBg
          triggerFeedback(view)
          onTap()
          true
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          view.background = normalBg
          true
        }
        else -> false
      }
    }
  }

  private fun handleKeyAction(spec: KeySpec) {
    lastKeyCommitMs = System.currentTimeMillis()
    if (pendingDeleteSuggestion != null) {
      pendingDeleteSuggestion = null
      refreshTopBarIfNeeded(force = true)
    }
    when (spec.action) {
      KeyAction.TEXT -> {
        if (isKlipySearchTyping) {
          if (klipySearchDraft.length < 60) {
            klipySearchDraft += spec.output
            refreshTopBarIfNeeded(force = true)
          }
          if (mode == KeyboardMode.ALPHA && shiftState == ShiftState.SHIFTED) {
            shiftState = ShiftState.OFF
            updateKeyboardKeys()
          }
          return
        }
        if (mode == KeyboardMode.DIALPAD) {
          pendingUndo = null
          currentInputConnection?.commitText(spec.output, 1)
          return
        }
        if (isTriggerPunctuation(spec.output)) {
          val endsSentence = spec.output == "." || spec.output == "!" || spec.output == "?"
          if (!maybeAutoCorrectBeforeTrigger(spec.output)) {
            recordCurrentWordIfNeeded(isSentenceEnd = endsSentence)
            pendingUndo = null
            currentInputConnection?.commitText(spec.output, 1)
          } else if (endsSentence) {
            recordCurrentWordIfNeeded(isSentenceEnd = true)
          }
          if (endsSentence) isAtSentenceStart = true
        } else {
          pendingUndo = null
          isAtSentenceStart = false
          currentInputConnection?.commitText(transformWithActiveFont(spec.output), 1)
        }
        if (mode == KeyboardMode.ALPHA && shiftState == ShiftState.SHIFTED) {
          shiftState = ShiftState.OFF
          updateKeyboardKeys()
        }
        scheduleSuggestionRefresh()
      }
      KeyAction.SHIFT -> handleShiftTap()
      KeyAction.ENTER -> handleEnter()
      KeyAction.MODE_SYMBOLS -> {
        mode = KeyboardMode.SYMBOLS
        applyFullUiState()
      }
      KeyAction.MODE_SYMBOLS_MORE -> {
        mode = KeyboardMode.SYMBOLS_MORE
        applyFullUiState()
      }
      KeyAction.MODE_DIALPAD -> {
        mode = KeyboardMode.DIALPAD
        applyFullUiState()
      }
      KeyAction.MODE_ALPHA -> {
        if (isAwaitingOtp) {
          stopOtpWait(null, refreshUi = false)
        }
        mode = KeyboardMode.ALPHA
        updateAutoCap(currentInputEditorInfo)
        applyFullUiState()
        scheduleSuggestionRefresh(delayMs = 0L)
      }
      KeyAction.MODE_EMOJI -> {
        mode = KeyboardMode.EMOJI
        applyFullUiState()
      }
      KeyAction.BACKSPACE, KeyAction.SPACE -> Unit
    }
  }

  private fun handleShiftTap() {
    val now = System.currentTimeMillis()
    shiftState = when (shiftState) {
      ShiftState.OFF -> ShiftState.SHIFTED
      ShiftState.SHIFTED -> {
        if (now - lastShiftTapTime <= DOUBLE_TAP_MS) {
          ShiftState.CAPS_LOCK
        } else {
          ShiftState.OFF
        }
      }
      ShiftState.CAPS_LOCK -> ShiftState.OFF
    }
    lastShiftTapTime = now
    updateKeyboardKeys()
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun handleSpaceTap() {
    if (isKlipySearchTyping) {
      if (klipySearchDraft.isNotEmpty() && !klipySearchDraft.endsWith(' ') && klipySearchDraft.length < 60) {
        klipySearchDraft += " "
        refreshTopBarIfNeeded(force = true)
      }
      return
    }
    val ic = currentInputConnection ?: return
    val now = System.currentTimeMillis()
    lastKeyCommitMs = now
    if (now - lastSpaceTapTime <= DOUBLE_TAP_MS) {
      val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
      if (before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
        ic.deleteSurroundingText(1, 0)
        ic.commitText(". ", 1)
        lastSpaceTapTime = 0L
        isAtSentenceStart = true
        if (settings.autoCapEnabled && mode == KeyboardMode.ALPHA && shiftState == ShiftState.OFF) {
          shiftState = ShiftState.SHIFTED
          updateKeyboardKeys()
        }
        scheduleSuggestionRefresh(delayMs = 0L)
        return
      }
    }
    if (!maybeAutoCorrectBeforeTrigger(" ")) {
      recordCurrentWordIfNeeded()
      pendingUndo = null
      ic.commitText(" ", 1)
    }
    lastSpaceTapTime = now
    if (mode == KeyboardMode.ALPHA && shiftState != ShiftState.CAPS_LOCK) {
      val previousShift = shiftState
      updateAutoCap(currentInputEditorInfo)
      if (shiftState != previousShift) updateKeyboardKeys()
    }
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun handleBackspace() {
    if (isKlipySearchTyping) {
      if (klipySearchDraft.isNotEmpty()) {
        klipySearchDraft = klipySearchDraft.dropLast(1)
        refreshTopBarIfNeeded(force = true)
      }
      return
    }
    val ic = currentInputConnection ?: return
    lastKeyCommitMs = System.currentTimeMillis()
    pendingUndo = null
    val selected = ic.getSelectedText(0)
    if (!selected.isNullOrEmpty()) {
      ic.commitText("", 1)
    } else {
      val before = ic.getTextBeforeCursor(16, 0)?.toString().orEmpty()
      val deleteCount = when {
        before.isEmpty() -> 0
        before.last().code < 128 -> 1
        else -> {
          val bi = BreakIterator.getCharacterInstance()
          bi.setText(before)
          val end = bi.last()
          val start = bi.previous()
          val count = if (start != BreakIterator.DONE) end - start else 1
          count.coerceAtLeast(1)
        }
      }
      if (deleteCount > 0) {
        ic.deleteSurroundingText(deleteCount, 0)
      } else {
        ic.deleteSurroundingTextInCodePoints(1, 0)
      }
    }
    if (mode == KeyboardMode.ALPHA && shiftState != ShiftState.CAPS_LOCK) {
      val previousShift = shiftState
      updateAutoCap(currentInputEditorInfo)
      if (shiftState != previousShift) updateKeyboardKeys()
    }
    scheduleSuggestionRefresh()
  }

  private fun handleEnter() {
    if (isKlipySearchTyping) {
      submitKlipySearchDraft()
      return
    }
    val ic = currentInputConnection ?: return
    lastKeyCommitMs = System.currentTimeMillis()
    val action = currentEnterAction
    val info = currentInputEditorInfo
    val isMultiLine = info != null &&
      (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

    if (mode == KeyboardMode.DIALPAD) {
      if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && !isMultiLine) {
        ic.performEditorAction(action)
      } else {
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
      }
      return
    }
    if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && !isMultiLine) {
      if (!maybeAutoCorrectBeforeTrigger("")) {
        recordCurrentWordIfNeeded(isSentenceEnd = true)
        pendingUndo = null
      } else {
        recordCurrentWordIfNeeded(isSentenceEnd = true)
      }
      ic.performEditorAction(action)
    } else {
      if (!maybeAutoCorrectBeforeTrigger("\n")) {
        recordCurrentWordIfNeeded(isSentenceEnd = true)
        pendingUndo = null
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
      } else {
        recordCurrentWordIfNeeded(isSentenceEnd = true)
      }
    }
    isAtSentenceStart = true

    if (mode == KeyboardMode.ALPHA && shiftState != ShiftState.CAPS_LOCK) {
      val previousShift = shiftState
      updateAutoCap(info)
      if (shiftState != previousShift) updateKeyboardKeys()
    }
    scheduleSuggestionRefresh(delayMs = 0L)
  }

  private fun moveCursorBy(steps: Int) {
    val ic = currentInputConnection ?: return
    val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
    repeat(abs(steps)) {
      ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
      ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
  }

  private fun updateAutoCap(editorInfo: EditorInfo?) {
    if (!settings.autoCapEnabled || editorInfo == null) {
      if (shiftState == ShiftState.SHIFTED) shiftState = ShiftState.OFF
      return
    }
    if (shiftState == ShiftState.CAPS_LOCK) return

    val inputType = editorInfo.inputType
    val isTextField = (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
    if (!isTextField) {
      shiftState = ShiftState.OFF
      return
    }
    val capsMode = currentInputConnection?.getCursorCapsMode(inputType) ?: 0
    shiftState = if (capsMode != 0) ShiftState.SHIFTED else ShiftState.OFF
  }

  private fun extractImeAction(info: EditorInfo?): Int {
    if (info == null) return EditorInfo.IME_ACTION_NONE
    if ((info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) {
      return EditorInfo.IME_ACTION_NONE
    }
    return info.imeOptions and EditorInfo.IME_MASK_ACTION
  }

  private fun enterLabelFor(action: Int): String = when (action) {
    EditorInfo.IME_ACTION_GO -> "Go"
    EditorInfo.IME_ACTION_SEARCH -> "Search"
    EditorInfo.IME_ACTION_SEND -> "Send"
    EditorInfo.IME_ACTION_NEXT -> "Next"
    EditorInfo.IME_ACTION_DONE -> "Done"
    else -> "↵"
  }

  private fun triggerFeedback(view: View) {
    if (settings.hapticsEnabled) {
      view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    if (settings.soundEnabled) {
      audioManager.playSoundEffect(AudioManager.FX_KEY_CLICK, 0.5f)
    }
  }

  private fun createKeyDrawable(color: Int, shadowColor: Int, shadowDepth: Int = dp(2)): LayerDrawable {
    val radius = dp(8).toFloat()
    val shadow = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = radius
      setColor(shadowColor)
    }
    val face = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = radius
      setColor(color)
    }
    return LayerDrawable(arrayOf(shadow, face)).apply {
      setLayerInset(1, 0, 0, 0, shadowDepth)
    }
  }

  private fun dp(value: Int): Int =
    TypedValue.applyDimension(
      TypedValue.COMPLEX_UNIT_DIP,
      value.toFloat(),
      resources.displayMetrics,
    ).toInt()

  private fun dpF(value: Float): Float =
    TypedValue.applyDimension(
      TypedValue.COMPLEX_UNIT_DIP,
      value,
      resources.displayMetrics,
    )

  companion object {
    private const val DOUBLE_TAP_MS = 350L
    private const val SUGGESTION_DEBOUNCE_MS = 30L
    private const val SUGGESTION_LONG_PRESS_MS = 450L
    private const val SAVE_LEARNING_DEBOUNCE_MS = 2500L
    private const val GOOGLE_SEARCH_PACKAGE = "com.google.android.googlequicksearchbox"
    private const val OTP_WAIT_TIMEOUT_MS = 120_000L
    private val OTP_HINT_REGEX = Regex(
      "\\b(otp|one[-\\s]?time(?:[-\\s]?(?:code|password|passcode|pin))?|verification\\s*code|passcode|pin\\s*code)\\b",
      RegexOption.IGNORE_CASE,
    )
    private val PHONE_HINT_REGEX = Regex(
      "\\b(phone|mobile|tel|telephone|whatsapp\\s*number|contact\\s*number)\\b",
      RegexOption.IGNORE_CASE,
    )
    private val NON_NUMERIC_HINT_REGEX = Regex(
      "\\b(search|ask|message|chat|comment|email|username|user\\s*name|password|address|city|name)\\b",
      RegexOption.IGNORE_CASE,
    )
  }
}
