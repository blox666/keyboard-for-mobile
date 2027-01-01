package com.example.quickkeys.settings

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class KeyboardThemeMode(val storageValue: String, val label: String, val isAnimated: Boolean = false) {
  SYSTEM("system", "System"),
  LIGHT("light", "Light"),
  DARK("dark", "Dark"),
  OCEAN("ocean", "Ocean"),
  AURORA("aurora", "Aurora", isAnimated = true),
  CYBERPUNK("cyberpunk", "Cyber", isAnimated = true),
  LAVA("lava", "Lava", isAnimated = true),
  GALAXY("galaxy", "Galaxy", isAnimated = true),
  RGB_WAVE("rgb_wave", "RGB Wave", isAnimated = true),
  MATRIX("matrix", "Matrix", isAnimated = true),
  FIREFLIES("fireflies", "Fireflies", isAnimated = true),
  CUSTOM("custom", "Custom", isAnimated = true);

  companion object {
    fun fromStorage(value: String?): KeyboardThemeMode =
      entries.firstOrNull { it.storageValue == value } ?: SYSTEM
  }
}

enum class KeyHeightMode(val storageValue: String, val label: String, val rowHeightDp: Int, val scalePercent: Int) {
  COMPACT("compact", "Compact", 44, 88),
  NORMAL("normal", "Normal", 50, 100),
  TALL("tall", "Tall", 58, 116),
  XL("xl", "XL", 68, 136);

  companion object {
    fun fromStorage(value: String?): KeyHeightMode =
      entries.firstOrNull { it.storageValue == value } ?: NORMAL

    fun closestForPercent(percent: Int): KeyHeightMode =
      entries.minByOrNull { kotlin.math.abs(it.scalePercent - percent) } ?: NORMAL
  }
}

data class CustomGradientTheme(
  val id: String,
  val name: String,
  val colorA: Int,
  val colorB: Int,
  val colorC: Int,
  val accentColor: Int,
)

data class KeyboardSettings(
  val showNumberRow: Boolean = true,
  val suggestionsEnabled: Boolean = true,
  val autoCorrectEnabled: Boolean = true,
  val fastTypingMode: Boolean = true,
  val keyPopupEnabled: Boolean = false,
  val keyHeightMode: KeyHeightMode = KeyHeightMode.NORMAL,
  val keyboardHeightPercent: Int = 100,
  val translateTargetCode: String = "hi",
  val fontStyleId: String = "normal",
  val hapticsEnabled: Boolean = true,
  val soundEnabled: Boolean = false,
  val autoCapEnabled: Boolean = true,
  val themeMode: KeyboardThemeMode = KeyboardThemeMode.SYSTEM,
  val activeCustomThemeId: String? = null,
) {
  val clampedHeightPercent: Int
    get() = keyboardHeightPercent.coerceIn(MIN_HEIGHT_PERCENT, MAX_HEIGHT_PERCENT)

  fun effectiveRowHeightDp(): Int =
    ((50f * clampedHeightPercent) / 100f).toInt().coerceIn(35, 80)

  fun effectiveTopBarHeightDp(): Int =
    (44f * (0.85f + 0.15f * (clampedHeightPercent / 100f))).toInt().coerceIn(38, 54)

  fun effectivePanelScrollHeightDp(): Int =
    ((208f * clampedHeightPercent) / 100f).toInt().coerceIn(150, 340)

  fun effectiveOptionTileHeightDp(): Int =
    ((64f * clampedHeightPercent) / 100f).toInt().coerceIn(46, 102)

  fun estimatedTotalHeightDp(bottomInsetDp: Int = 16): Int {
    val rowDp = effectiveRowHeightDp()
    val numRowDp = if (showNumberRow) (rowDp * 0.78f).toInt().coerceAtLeast(32) else 0
    val gapCount = if (showNumberRow) 4 else 3
    val keysDp = numRowDp + (rowDp * 4) + (gapCount * 6)
    val topBarDp = effectiveTopBarHeightDp() + 6
    val paddingDp = 14 + bottomInsetDp
    return keysDp + topBarDp + paddingDp
  }

  companion object {
    const val MIN_HEIGHT_PERCENT = 70
    const val MAX_HEIGHT_PERCENT = 160
  }
}

class KeyboardPreferences(context: Context) {
  private val appContext = context.applicationContext
  private val prefs: SharedPreferences =
    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun load(): KeyboardSettings {
    val legacyHeightMode = KeyHeightMode.fromStorage(prefs.getString(KEY_KEY_HEIGHT, null))
    val heightPercent = if (prefs.contains(KEY_HEIGHT_PERCENT)) {
      prefs.getInt(KEY_HEIGHT_PERCENT, legacyHeightMode.scalePercent)
        .coerceIn(KeyboardSettings.MIN_HEIGHT_PERCENT, KeyboardSettings.MAX_HEIGHT_PERCENT)
    } else {
      legacyHeightMode.scalePercent
    }
    return KeyboardSettings(
      showNumberRow = prefs.getBoolean(KEY_SHOW_NUMBER_ROW, true),
      suggestionsEnabled = prefs.getBoolean(KEY_SUGGESTIONS, true),
      autoCorrectEnabled = prefs.getBoolean(KEY_AUTO_CORRECT, true),
      fastTypingMode = prefs.getBoolean(KEY_FAST_TYPING, true),
      keyPopupEnabled = prefs.getBoolean(KEY_KEY_POPUP, false),
      keyHeightMode = legacyHeightMode,
      keyboardHeightPercent = heightPercent,
      translateTargetCode = prefs.getString(KEY_TRANSLATE_TARGET, "hi") ?: "hi",
      fontStyleId = prefs.getString(KEY_FONT_STYLE, "normal") ?: "normal",
      hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
      soundEnabled = prefs.getBoolean(KEY_SOUND, false),
      autoCapEnabled = prefs.getBoolean(KEY_AUTO_CAP, true),
      themeMode = KeyboardThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null)),
      activeCustomThemeId = prefs.getString(KEY_ACTIVE_CUSTOM_THEME, null),
    )
  }

  fun update(settings: KeyboardSettings) {
    val clampedPercent = settings.clampedHeightPercent
    prefs.edit()
      .putBoolean(KEY_SHOW_NUMBER_ROW, settings.showNumberRow)
      .putBoolean(KEY_SUGGESTIONS, settings.suggestionsEnabled)
      .putBoolean(KEY_AUTO_CORRECT, settings.autoCorrectEnabled)
      .putBoolean(KEY_FAST_TYPING, settings.fastTypingMode)
      .putBoolean(KEY_KEY_POPUP, settings.keyPopupEnabled)
      .putString(KEY_KEY_HEIGHT, KeyHeightMode.closestForPercent(clampedPercent).storageValue)
      .putInt(KEY_HEIGHT_PERCENT, clampedPercent)
      .putString(KEY_TRANSLATE_TARGET, settings.translateTargetCode)
      .putString(KEY_FONT_STYLE, settings.fontStyleId)
      .putBoolean(KEY_HAPTICS, settings.hapticsEnabled)
      .putBoolean(KEY_SOUND, settings.soundEnabled)
      .putBoolean(KEY_AUTO_CAP, settings.autoCapEnabled)
      .putString(KEY_THEME_MODE, settings.themeMode.storageValue)
      .putString(KEY_ACTIVE_CUSTOM_THEME, settings.activeCustomThemeId)
      .apply()
  }

  fun loadSuppressedWords(): Set<String> =
    prefs.getStringSet(KEY_SUPPRESSED_WORDS, emptySet())?.toSet().orEmpty()

  fun addSuppressedWord(word: String) {
    val clean = word.trim().lowercase()
    if (clean.isEmpty()) return
    val updated = HashSet(loadSuppressedWords())
    if (updated.add(clean)) {
      prefs.edit().putStringSet(KEY_SUPPRESSED_WORDS, updated).apply()
    }
  }

  fun loadCustomThemes(): List<CustomGradientTheme> {
    val raw = prefs.getString(KEY_CUSTOM_THEMES, null) ?: return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val id = obj.optString("id").ifBlank { continue }
          val name = obj.optString("name").ifBlank { "Custom" }
          val colorA = obj.optInt("colorA", Color.parseColor("#6A11CB"))
          val colorB = obj.optInt("colorB", Color.parseColor("#2575FC"))
          val colorC = obj.optInt("colorC", Color.parseColor("#00D2FF"))
          val accent = obj.optInt("accent", colorC)
          add(CustomGradientTheme(id, name, colorA, colorB, colorC, accent))
        }
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun addCustomTheme(name: String, colorA: Int, colorB: Int, colorC: Int, accent: Int): CustomGradientTheme {
    val created = CustomGradientTheme(
      id = UUID.randomUUID().toString().take(8),
      name = name.trim().ifBlank { "Custom" },
      colorA = colorA,
      colorB = colorB,
      colorC = colorC,
      accentColor = accent,
    )
    val list = loadCustomThemes() + created
    saveCustomThemes(list)
    return created
  }

  fun deleteCustomTheme(id: String) {
    val list = loadCustomThemes().filterNot { it.id == id }
    saveCustomThemes(list)
    if (prefs.getString(KEY_ACTIVE_CUSTOM_THEME, null) == id) {
      prefs.edit()
        .putString(KEY_THEME_MODE, KeyboardThemeMode.AURORA.storageValue)
        .remove(KEY_ACTIVE_CUSTOM_THEME)
        .apply()
    }
  }

  private fun saveCustomThemes(list: List<CustomGradientTheme>) {
    val arr = JSONArray()
    list.forEach { t ->
      arr.put(
        JSONObject().apply {
          put("id", t.id)
          put("name", t.name)
          put("colorA", t.colorA)
          put("colorB", t.colorB)
          put("colorC", t.colorC)
          put("accent", t.accentColor)
        }
      )
    }
    prefs.edit().putString(KEY_CUSTOM_THEMES, arr.toString()).apply()
  }

  fun customBackgroundFile(): File = File(appContext.filesDir, CUSTOM_BG_FILE)

  fun hasCustomBackgroundMedia(): Boolean = customBackgroundFile().let { it.exists() && it.length() > 0 }

  fun clearCustomBackgroundMedia() {
    customBackgroundFile().takeIf { it.exists() }?.delete()
    if (prefs.getString(KEY_ACTIVE_CUSTOM_THEME, null) == CUSTOM_MEDIA_ID) {
      prefs.edit()
        .putString(KEY_THEME_MODE, KeyboardThemeMode.AURORA.storageValue)
        .remove(KEY_ACTIVE_CUSTOM_THEME)
        .apply()
    }
  }

  fun customVideoBackgroundFile(): File = File(appContext.filesDir, CUSTOM_VIDEO_FILE)

  fun hasCustomVideoBackground(): Boolean = customVideoBackgroundFile().let { it.exists() && it.length() > 0 }

  fun clearCustomVideoBackground() {
    customVideoBackgroundFile().takeIf { it.exists() }?.delete()
    if (prefs.getString(KEY_ACTIVE_CUSTOM_THEME, null) == CUSTOM_VIDEO_ID) {
      prefs.edit()
        .putString(KEY_THEME_MODE, KeyboardThemeMode.AURORA.storageValue)
        .remove(KEY_ACTIVE_CUSTOM_THEME)
        .apply()
    }
  }

  fun bumpThemeNonce() {
    prefs.edit().putLong(KEY_THEME_NONCE, System.currentTimeMillis()).apply()
  }

  fun loadRecentEmojis(): List<String> {
    val raw = prefs.getString(KEY_RECENT_EMOJIS, null) ?: return emptyList()
    return raw.split('\t').filter { it.isNotEmpty() }
  }

  fun recordRecentEmoji(emoji: String) {
    if (emoji.isBlank()) return
    val updated = ArrayList<String>(MAX_RECENT_EMOJIS)
    updated.add(emoji)
    loadRecentEmojis().forEach { existing ->
      if (existing != emoji && updated.size < MAX_RECENT_EMOJIS) {
        updated.add(existing)
      }
    }
    prefs.edit().putString(KEY_RECENT_EMOJIS, updated.joinToString("\t")).apply()
  }

  companion object {
    const val PREFS_NAME = "quickkeys_prefs"
    const val CUSTOM_MEDIA_ID = "__custom_media__"
    const val CUSTOM_VIDEO_ID = "__custom_video__"
    const val CUSTOM_BG_FILE = "quickkeys_custom_bg"
    const val CUSTOM_VIDEO_FILE = "quickkeys_custom_bg.mp4"
    const val KEY_THEME_NONCE = "theme_nonce"
    private const val KEY_SHOW_NUMBER_ROW = "show_number_row"
    private const val KEY_SUGGESTIONS = "suggestions_enabled"
    private const val KEY_AUTO_CORRECT = "auto_correct_enabled"
    private const val KEY_FAST_TYPING = "fast_typing_mode"
    private const val KEY_KEY_POPUP = "key_popup_enabled"
    private const val KEY_KEY_HEIGHT = "key_height_mode"
    private const val KEY_HEIGHT_PERCENT = "keyboard_height_percent"
    private const val KEY_TRANSLATE_TARGET = "translate_target_code"
    private const val KEY_FONT_STYLE = "font_style_id"
    private const val KEY_HAPTICS = "haptics_enabled"
    private const val KEY_SOUND = "sound_enabled"
    private const val KEY_AUTO_CAP = "auto_cap_enabled"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACTIVE_CUSTOM_THEME = "active_custom_theme_id"
    private const val KEY_CUSTOM_THEMES = "custom_gradient_themes_json"
    private const val KEY_SUPPRESSED_WORDS = "suppressed_autocorrect_words"
    const val KEY_RECENT_EMOJIS = "recent_emojis"
    private const val MAX_RECENT_EMOJIS = 32
  }
}
