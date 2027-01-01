package com.example.quickkeys.ime

data class KeyboardFontStyle(
  val id: String,
  val name: String,
  val category: String,
  val previewText: String = "Quick",
  val transform: (String) -> String,
) {
  fun preview(): String = transform(previewText)
}

/**
 * Wide collection of standard, calligraphy, gothic, mythology, bubble, square,
 * strikethrough, underline, and fun Unicode font styles that work in every app
 * (WhatsApp, Instagram, Snapchat, Discord, Notes, etc.).
 */
object FontStyles {

  private fun mapLettersAndDigits(
    input: String,
    upperBase: Int? = null,
    lowerBase: Int? = null,
    digitBase: Int? = null,
    exceptions: Map<Char, String> = emptyMap(),
  ): String {
    val sb = StringBuilder(input.length * 2)
    for (ch in input) {
      val exc = exceptions[ch]
      when {
        exc != null -> sb.append(exc)
        upperBase != null && ch in 'A'..'Z' -> sb.appendCodePoint(upperBase + (ch - 'A'))
        lowerBase != null && ch in 'a'..'z' -> sb.appendCodePoint(lowerBase + (ch - 'a'))
        digitBase != null && ch in '0'..'9' -> sb.appendCodePoint(digitBase + (ch - '0'))
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }

  private fun mapByTable(input: String, table: Map<Char, String>): String {
    val sb = StringBuilder(input.length * 2)
    for (ch in input) {
      sb.append(table[ch] ?: ch)
    }
    return sb.toString()
  }

  private fun addCombining(input: String, combiningMark: Char): String {
    val sb = StringBuilder(input.length * 2)
    for (ch in input) {
      sb.append(ch)
      if (!ch.isWhitespace()) {
        sb.append(combiningMark)
      }
    }
    return sb.toString()
  }

  private fun mapWithCaseTable(
    input: String,
    lower: String,
    upper: String = lower,
  ): Map<Char, String> {
    val map = HashMap<Char, String>(52)
    val lChars = lower.split(" ")
    val uChars = upper.split(" ")
    for (i in 0 until 26) {
      if (i < lChars.size) map['a' + i] = lChars[i]
      if (i < uChars.size) map['A' + i] = uChars[i]
    }
    return map
  }

  private val smallCapsMap = mapWithCaseTable(
    input = "",
    lower = "ᴀ ʙ ᴄ ᴅ ᴇ ꜰ ɢ ʜ ɪ ᴊ ᴋ ʟ ᴍ ɴ ᴏ ᴘ ǫ ʀ ꜱ ᴛ ᴜ ᴠ ᴡ x ʏ ᴢ",
    upper = "A B C D E F G H I J K L M N O P Q R S T U V W X Y Z",
  )

  private val superscriptMap = mapWithCaseTable(
    input = "",
    lower = "ᵃ ᵇ ᶜ ᵈ ᵉ ᶠ ᵍ ʰ ⁱ ʲ ᵏ ˡ ᵐ ⁿ ᵒ ᵖ ᵠ ʳ ˢ ᵗ ᵘ ᵛ ʷ ˣ ʸ ᶻ",
    upper = "ᴬ ᴮ ᶜ ᴰ ᴱ ᶠ ᴳ ᴴ ᴵ ᴶ ᴷ ᴸ ᴹ ᴺ ᴼ ᴾ ᵠ ᴿ ˢ ᵀ ᵁ ⱽ ᵂ ˣ ʸ ᶻ",
  )

  private val darkBubbleMap = mapWithCaseTable(
    input = "",
    lower = "🅐 🅑 🅒 🅓 🅔 🅕 🅖 🅗 🅘 🅙 🅚 🅛 🅜 🅝 🅞 🅟 🅠 🅡 🅢 🅣 🅤 🅥 🅦 🅧 🅨 🅩",
  )

  private val squareMap = mapWithCaseTable(
    input = "",
    lower = "🄰 🄱 🄲 🄳 🄴 🄵 🄶 🄷 🄸 🄹 🄺 🄻 🄼 🄽 🄾 🄿 🅀 🅁 🅂 🅃 🅄 🅅 🅆 🅇 🅈 🅉",
  )

  private val darkSquareMap = mapWithCaseTable(
    input = "",
    lower = "🅰 🅱 🅲 🅳 🅴 🅵 🅶 🅷 🅸 🅹 🅺 🅻 🅼 🅽 🅾 🅿 🆀 🆁 🆂 🆃 🆄 🆅 🆆 🆇 🆈 🆉",
  )

  private val mythologyMap = mapWithCaseTable(
    input = "",
    lower = "α в ¢ ∂ є ƒ g н ι נ к ℓ м η σ ρ q я ѕ т υ ν ω χ у z",
    upper = "Λ B C D E F G H I J K L M N O P Q R S T U V W X Y Z",
  )

  private val greekMythMap = mapWithCaseTable(
    input = "",
    lower = "α β ¢ δ ε ϝ γ η ι ϳ κ λ μ η θ π φ ρ σ τ υ ѵ ω χ ψ ζ",
    upper = "Α Β Γ Δ Ε Ϝ Ǥ Η Ι Ј Κ Λ Μ Ν Θ Π Ω Ρ Σ Τ Υ Ѵ Ψ Χ Ψ Ζ",
  )

  private val runicMap = mapWithCaseTable(
    input = "",
    lower = "ᚨ ᛒ ᚲ ᛞ ᛖ ᚠ ᚷ ᚺ ᛁ ᛃ ᚳ ᛚ ᛗ ᚾ ᛟ ᛈ ᛩ ᚱ ᛊ ᛏ ᚢ ᚡ ᚹ ᛪ ᛦ ᛉ",
  )

  private val serifCharityMap = mapWithCaseTable(
    input = "",
    lower = "α ɓ ƈ ɗ є ƒ ɠ ɦ ı ʝ ƙ ℓ ɱ η σ ρ ʠ ɾ ʂ ƭ υ ʋ ɯ x ƴ ʐ",
    upper = "Ⱥ Ƀ Ƈ Ɗ Є Ƒ Ɠ Ӈ Ɩ ʆ Ƙ Ƚ Ɱ Ɲ Ơ Ƥ Ƣ Ʀ Ƨ Ƭ Ʋ Ѵ Ɯ Ҳ Ƴ Ȥ",
  )

  private val upsideDownMap: Map<Char, String> = mapOf(
    'a' to "ɐ", 'b' to "q", 'c' to "ɔ", 'd' to "p", 'e' to "ǝ", 'f' to "ɟ",
    'g' to "ƃ", 'h' to "ɥ", 'i' to "ı", 'j' to "ɾ", 'k' to "ʞ", 'l' to "l",
    'm' to "ɯ", 'n' to "u", 'o' to "o", 'p' to "d", 'q' to "b", 'r' to "ɹ",
    's' to "s", 't' to "ʇ", 'u' to "n", 'v' to "ʌ", 'w' to "ʍ", 'x' to "x",
    'y' to "ʎ", 'z' to "z",
    'A' to "∀", 'B' to "𐐒", 'C' to "Ɔ", 'D' to "p", 'E' to "Ǝ", 'F' to "Ⅎ",
    'G' to "⅁", 'H' to "H", 'I' to "I", 'J' to "ſ", 'K' to "ʞ", 'L' to "˥",
    'M' to "W", 'N' to "N", 'O' to "O", 'P' to "Ԁ", 'Q' to "Ό", 'R' to "ɹ",
    'S' to "S", 'T' to "⊥", 'U' to "∩", 'V' to "Λ", 'W' to "M", 'X' to "X",
    'Y' to "⅄", 'Z' to "Z",
    '?' to "¿", '!' to "¡", '.' to "˙", ',' to "'",
  )

  private val mirrorMap: Map<Char, String> = mapOf(
    'a' to "ɒ", 'b' to "d", 'c' to "ɔ", 'd' to "b", 'e' to "ɘ", 'f' to "Ꮈ",
    'g' to "ǫ", 'h' to "ʜ", 'i' to "i", 'j' to "ꞁ", 'k' to "ʞ", 'l' to "l",
    'm' to "m", 'n' to "n", 'o' to "o", 'p' to "q", 'q' to "p", 'r' to "ɿ",
    's' to "ƨ", 't' to "ƚ", 'u' to "u", 'v' to "v", 'w' to "w", 'x' to "x",
    'y' to "γ", 'z' to "z",
    'A' to "A", 'B' to "ᙠ", 'C' to "Ɔ", 'D' to "ᗡ", 'E' to "Ǝ", 'F' to "ꟻ",
    'G' to "Ꭾ", 'H' to "H", 'I' to "I", 'J' to "Ⴑ", 'K' to "⋊", 'L' to "⅃",
    'M' to "M", 'N' to "И", 'O' to "O", 'P' to "ꟼ", 'Q' to "Ọ", 'R' to "Я",
    'S' to "Ƨ", 'T' to "T", 'U' to "U", 'V' to "V", 'W' to "W", 'X' to "X",
    'Y' to "Y", 'Z' to "Z",
  )

  private val scriptExceptions = mapOf(
    'B' to "ℬ", 'E' to "ℰ", 'F' to "ℱ", 'H' to "ℋ", 'I' to "ℐ",
    'L' to "ℒ", 'M' to "ℳ", 'R' to "ℛ",
    'e' to "ℯ", 'g' to "ℊ", 'o' to "ℴ",
  )

  private val frakturExceptions = mapOf(
    'C' to "ℭ", 'H' to "ℌ", 'I' to "ℑ", 'R' to "ℜ", 'Z' to "ℨ",
  )

  private val doubleStruckExceptions = mapOf(
    'C' to "ℂ", 'H' to "ℍ", 'N' to "ℕ", 'P' to "ℙ", 'Q' to "ℚ",
    'R' to "ℝ", 'Z' to "ℤ",
  )

  val ALL: List<KeyboardFontStyle> = listOf(
    // Standard / Clean
    KeyboardFontStyle("normal", "Normal", "Standard") { it },
    KeyboardFontStyle("bold", "Bold", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D400, lowerBase = 0x1D41A, digitBase = 0x1D7CE)
    },
    KeyboardFontStyle("italic", "Italic", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D434, lowerBase = 0x1D44E, exceptions = mapOf('h' to "ℎ"))
    },
    KeyboardFontStyle("bold_italic", "Bold Italic", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D468, lowerBase = 0x1D482)
    },
    KeyboardFontStyle("sans", "Sans", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D5A0, lowerBase = 0x1D5BA, digitBase = 0x1D7E2)
    },
    KeyboardFontStyle("sans_bold", "Sans Bold", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D5D4, lowerBase = 0x1D5EE, digitBase = 0x1D7EC)
    },
    KeyboardFontStyle("sans_italic", "Sans Italic", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D608, lowerBase = 0x1D622)
    },
    KeyboardFontStyle("sans_bold_italic", "Sans B-Italic", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D63C, lowerBase = 0x1D656)
    },
    KeyboardFontStyle("mono", "Typewriter", "Standard") {
      mapLettersAndDigits(it, upperBase = 0x1D670, lowerBase = 0x1D68A, digitBase = 0x1D7F6)
    },
    KeyboardFontStyle("small_caps", "Small Caps", "Standard") {
      mapByTable(it, smallCapsMap)
    },

    // Calligraphy, Charity, Gothic & Mythology
    KeyboardFontStyle("charity", "Charity", "Fancy") {
      mapByTable(it, serifCharityMap)
    },
    KeyboardFontStyle("script", "Script", "Fancy") {
      mapLettersAndDigits(it, upperBase = 0x1D49C, lowerBase = 0x1D4B6, exceptions = scriptExceptions)
    },
    KeyboardFontStyle("bold_script", "Bold Script", "Fancy") {
      mapLettersAndDigits(it, upperBase = 0x1D4D0, lowerBase = 0x1D4EA)
    },
    KeyboardFontStyle("gothic", "Gothic", "Mythology") {
      mapLettersAndDigits(it, upperBase = 0x1D504, lowerBase = 0x1D51E, exceptions = frakturExceptions)
    },
    KeyboardFontStyle("bold_gothic", "Bold Gothic", "Mythology") {
      mapLettersAndDigits(it, upperBase = 0x1D56C, lowerBase = 0x1D586)
    },
    KeyboardFontStyle("double_struck", "Double Struck", "Fancy") {
      mapLettersAndDigits(
        it,
        upperBase = 0x1D538,
        lowerBase = 0x1D552,
        digitBase = 0x1D7D8,
        exceptions = doubleStruckExceptions,
      )
    },
    KeyboardFontStyle("mythology", "Mythology", "Mythology") {
      mapByTable(it, mythologyMap)
    },
    KeyboardFontStyle("olympus", "Olympus", "Mythology") {
      mapByTable(it, greekMythMap)
    },
    KeyboardFontStyle("runic", "Ancient Rune", "Mythology") {
      mapByTable(it, runicMap)
    },

    // Bubbles, Squares & Aesthetic
    KeyboardFontStyle("bubble", "Bubble", "Fun") {
      mapLettersAndDigits(
        it,
        upperBase = 0x24B6,
        lowerBase = 0x24D0,
        digitBase = 0x2460 - 1,
        exceptions = mapOf('0' to "⓪"),
      )
    },
    KeyboardFontStyle("dark_bubble", "Dark Bubble", "Fun") {
      mapByTable(it, darkBubbleMap)
    },
    KeyboardFontStyle("square", "Square", "Fun") {
      mapByTable(it, squareMap)
    },
    KeyboardFontStyle("dark_square", "Dark Square", "Fun") {
      mapByTable(it, darkSquareMap)
    },
    KeyboardFontStyle("wide", "Vaporwave", "Aesthetic") {
      val sb = StringBuilder(it.length)
      for (ch in it) {
        when {
          ch in '!'..'~' -> sb.appendCodePoint(ch.code + 0xFEE0)
          ch == ' ' -> sb.append('\u3000')
          else -> sb.append(ch)
        }
      }
      sb.toString()
    },
    KeyboardFontStyle("tiny", "Tiny Text", "Aesthetic") {
      mapByTable(it, superscriptMap)
    },

    // Strikethrough, Underline & Flipped
    KeyboardFontStyle("strike", "Strikethrough", "Lines") {
      addCombining(it, '\u0336')
    },
    KeyboardFontStyle("slash_strike", "Slash Strike", "Lines") {
      addCombining(it, '\u0338')
    },
    KeyboardFontStyle("underline", "Underline", "Lines") {
      addCombining(it, '\u0332')
    },
    KeyboardFontStyle("double_underline", "Dbl Underline", "Lines") {
      addCombining(it, '\u0333')
    },
    KeyboardFontStyle("tilde_wave", "Wavy", "Lines") {
      addCombining(it, '\u0303')
    },
    KeyboardFontStyle("upside_down", "Upside Down", "Fun") {
      mapByTable(it, upsideDownMap)
    },
    KeyboardFontStyle("mirror", "Mirror", "Fun") {
      mapByTable(it, mirrorMap)
    },
  )

  fun byId(id: String?): KeyboardFontStyle =
    ALL.firstOrNull { it.id == id } ?: ALL.first()
}
