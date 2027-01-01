package com.example.quickkeys.ime

import android.content.res.Configuration
import android.graphics.Color
import com.example.quickkeys.settings.CustomGradientTheme
import com.example.quickkeys.settings.KeyboardThemeMode

data class KeyboardPalette(
  val background: Int,
  val keyBg: Int,
  val keyPressedBg: Int,
  val specialKeyBg: Int,
  val specialKeyPressedBg: Int,
  val accentKeyBg: Int,
  val accentKeyPressedBg: Int,
  val textPrimary: Int,
  val textSpecial: Int,
  val textOnAccent: Int,
  val previewBg: Int,
  val previewText: Int,
  val keyShadow: Int,
  val suggestionBarBg: Int,
  val suggestionCenterBg: Int,
  val suggestionDivider: Int,
  val isTranslucent: Boolean = false,
  val keyBorder: Int = Color.TRANSPARENT,
)

object KeyboardThemePalette {
  private val Light = KeyboardPalette(
    background = Color.parseColor("#E6EAF0"),
    keyBg = Color.parseColor("#FFFFFF"),
    keyPressedBg = Color.parseColor("#D5DBE4"),
    specialKeyBg = Color.parseColor("#CBD3DF"),
    specialKeyPressedBg = Color.parseColor("#B4BFCE"),
    accentKeyBg = Color.parseColor("#1D6FE2"),
    accentKeyPressedBg = Color.parseColor("#1559B8"),
    textPrimary = Color.parseColor("#1A1D23"),
    textSpecial = Color.parseColor("#2A313D"),
    textOnAccent = Color.parseColor("#FFFFFF"),
    previewBg = Color.parseColor("#1A1D23"),
    previewText = Color.parseColor("#FFFFFF"),
    keyShadow = Color.parseColor("#1F000000"),
    suggestionBarBg = Color.parseColor("#DCE2EA"),
    suggestionCenterBg = Color.parseColor("#FFFFFF"),
    suggestionDivider = Color.parseColor("#C0C8D4"),
  )

  private val Dark = KeyboardPalette(
    background = Color.parseColor("#14171D"),
    keyBg = Color.parseColor("#2B303A"),
    keyPressedBg = Color.parseColor("#3D4452"),
    specialKeyBg = Color.parseColor("#20242C"),
    specialKeyPressedBg = Color.parseColor("#323845"),
    accentKeyBg = Color.parseColor("#4C9AFF"),
    accentKeyPressedBg = Color.parseColor("#3178D6"),
    textPrimary = Color.parseColor("#F1F4F8"),
    textSpecial = Color.parseColor("#CBD5E1"),
    textOnAccent = Color.parseColor("#0B1220"),
    previewBg = Color.parseColor("#3D4452"),
    previewText = Color.parseColor("#FFFFFF"),
    keyShadow = Color.parseColor("#40000000"),
    suggestionBarBg = Color.parseColor("#1B1F27"),
    suggestionCenterBg = Color.parseColor("#2B313D"),
    suggestionDivider = Color.parseColor("#2D3440"),
  )

  private val Ocean = KeyboardPalette(
    background = Color.parseColor("#0C1B2A"),
    keyBg = Color.parseColor("#16314A"),
    keyPressedBg = Color.parseColor("#234B6F"),
    specialKeyBg = Color.parseColor("#10253A"),
    specialKeyPressedBg = Color.parseColor("#1D3E5E"),
    accentKeyBg = Color.parseColor("#00B4D8"),
    accentKeyPressedBg = Color.parseColor("#0090AD"),
    textPrimary = Color.parseColor("#E6F4FA"),
    textSpecial = Color.parseColor("#9CC8E0"),
    textOnAccent = Color.parseColor("#041621"),
    previewBg = Color.parseColor("#234B6F"),
    previewText = Color.parseColor("#FFFFFF"),
    keyShadow = Color.parseColor("#4D000000"),
    suggestionBarBg = Color.parseColor("#0F2336"),
    suggestionCenterBg = Color.parseColor("#1B3B58"),
    suggestionDivider = Color.parseColor("#1D3E5E"),
  )

  private fun frostedDark(accentHex: String, borderHex: String = "#40FFFFFF", baseBgHex: String = "#0B0E17"): KeyboardPalette {
    val accent = Color.parseColor(accentHex)
    return KeyboardPalette(
      background = Color.parseColor(baseBgHex),
      keyBg = Color.parseColor("#9E151B2B"),
      keyPressedBg = Color.parseColor("#CC2D3B5E"),
      specialKeyBg = Color.parseColor("#B50E1320"),
      specialKeyPressedBg = Color.parseColor("#D823304D"),
      accentKeyBg = accent,
      accentKeyPressedBg = darken(accent, 0.8f),
      textPrimary = Color.parseColor("#FFFFFF"),
      textSpecial = Color.parseColor("#DCE6F5"),
      textOnAccent = if (isBright(accent)) Color.parseColor("#0B1018") else Color.WHITE,
      previewBg = Color.parseColor("#E6161C2E"),
      previewText = Color.WHITE,
      keyShadow = Color.parseColor("#66000000"),
      suggestionBarBg = Color.parseColor("#7A0D1220"),
      suggestionCenterBg = Color.parseColor("#B3222E49"),
      suggestionDivider = Color.parseColor(borderHex),
      isTranslucent = true,
      keyBorder = Color.parseColor(borderHex),
    )
  }

  private val Aurora = frostedDark("#00F5D4", borderHex = "#4D00F5D4", baseBgHex = "#06131D")
  private val Cyberpunk = frostedDark("#FF2E93", borderHex = "#5500F0FF", baseBgHex = "#0C061F")
  private val Lava = frostedDark("#FF6B2B", borderHex = "#55FF9F1C", baseBgHex = "#1A0505")
  private val Galaxy = frostedDark("#B388FF", borderHex = "#4DB388FF", baseBgHex = "#060516")
  private val RgbWave = frostedDark("#00E5FF", borderHex = "#4DFFFFFF", baseBgHex = "#0D0B1F")
  private val Matrix = frostedDark("#00E676", borderHex = "#5500E676", baseBgHex = "#020A05")
  private val Fireflies = frostedDark("#FFD54F", borderHex = "#4DFFD54F", baseBgHex = "#071614")

  fun forCustomGradient(theme: CustomGradientTheme): KeyboardPalette {
    val accent = theme.accentColor
    return KeyboardPalette(
      background = theme.colorA,
      keyBg = Color.parseColor("#9E101420"),
      keyPressedBg = Color.parseColor("#CC262F48"),
      specialKeyBg = Color.parseColor("#B50A0D18"),
      specialKeyPressedBg = Color.parseColor("#D81F2740"),
      accentKeyBg = accent,
      accentKeyPressedBg = darken(accent, 0.8f),
      textPrimary = Color.WHITE,
      textSpecial = Color.parseColor("#E8EEF7"),
      textOnAccent = if (isBright(accent)) Color.parseColor("#0B1018") else Color.WHITE,
      previewBg = Color.parseColor("#E6161C2E"),
      previewText = Color.WHITE,
      keyShadow = Color.parseColor("#66000000"),
      suggestionBarBg = Color.parseColor("#7A0B0F1A"),
      suggestionCenterBg = Color.parseColor("#B3222A40"),
      suggestionDivider = Color.parseColor("#4DFFFFFF"),
      isTranslucent = true,
      keyBorder = Color.parseColor("#45FFFFFF"),
    )
  }

  private val CustomMedia = frostedDark("#64B5F6", borderHex = "#4DFFFFFF", baseBgHex = "#0B0E17")

  fun resolve(
    mode: KeyboardThemeMode,
    configuration: Configuration,
    customGradient: CustomGradientTheme? = null,
  ): KeyboardPalette {
    val isSystemDark =
      (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    return when (mode) {
      KeyboardThemeMode.LIGHT -> Light
      KeyboardThemeMode.DARK -> Dark
      KeyboardThemeMode.OCEAN -> Ocean
      KeyboardThemeMode.AURORA -> Aurora
      KeyboardThemeMode.CYBERPUNK -> Cyberpunk
      KeyboardThemeMode.LAVA -> Lava
      KeyboardThemeMode.GALAXY -> Galaxy
      KeyboardThemeMode.RGB_WAVE -> RgbWave
      KeyboardThemeMode.MATRIX -> Matrix
      KeyboardThemeMode.FIREFLIES -> Fireflies
      KeyboardThemeMode.CUSTOM -> customGradient?.let(::forCustomGradient) ?: CustomMedia
      KeyboardThemeMode.SYSTEM -> if (isSystemDark) Dark else Light
    }
  }

  private fun isBright(color: Int): Boolean {
    val lum = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
    return lum > 155f
  }

  private fun darken(color: Int, factor: Float): Int = Color.rgb(
    (Color.red(color) * factor).toInt().coerceIn(0, 255),
    (Color.green(color) * factor).toInt().coerceIn(0, 255),
    (Color.blue(color) * factor).toInt().coerceIn(0, 255),
  )
}
