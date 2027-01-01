package com.example.quickkeys.ime

enum class KeyboardMode {
  ALPHA,
  SYMBOLS,
  SYMBOLS_MORE,
  DIALPAD,
  EMOJI,
}

enum class ShiftState {
  OFF,
  SHIFTED,
  CAPS_LOCK,
}

enum class KeyAction {
  TEXT,
  SHIFT,
  BACKSPACE,
  SPACE,
  ENTER,
  MODE_SYMBOLS,
  MODE_SYMBOLS_MORE,
  MODE_DIALPAD,
  MODE_ALPHA,
  MODE_EMOJI,
}

data class KeySpec(
  val label: String,
  val output: String = label,
  val action: KeyAction = KeyAction.TEXT,
  val weight: Float = 1f,
  val showPreview: Boolean = action == KeyAction.TEXT,
)

object KeyboardLayouts {
  val numberRow: List<KeySpec> = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    .map { KeySpec(label = it) }

  private val alphaRow1 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
  private val alphaRow2 = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
  private val alphaRow3 = listOf("z", "x", "c", "v", "b", "n", "m")

  private val symbolsRow1 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
  private val symbolsRow2 = listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
  private val symbolsRow3 = listOf("*", "\"", "'", ":", ";", "!", "?")

  private val symbolsMoreRow1 = listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "△")
  private val symbolsMoreRow2 = listOf("£", "¢", "€", "¥", "^", "°", "=", "{", "}", "\\")
  private val symbolsMoreRow3 = listOf("%", "©", "®", "™", "✓", "[", "]")

  val emojis: List<String> = listOf(
    "😀", "😂", "🤣", "😊", "😍", "🥰", "😎", "🤩",
    "😭", "😤", "🤔", "🤗", "😴", "🥳", "🤯", "😇",
    "👍", "👎", "👏", "🙌", "🙏", "🤝", "✌️", "🤞",
    "❤️", "🧡", "💛", "💚", "💙", "💜", "🔥", "✨",
    "⭐", "🎉", "💯", "🚀", "💡", "⚡", "🎵", "📸",
  )

  fun rowsFor(
    mode: KeyboardMode,
    shiftState: ShiftState,
    showNumberRow: Boolean,
    enterLabel: String,
    isPhoneField: Boolean = false,
  ): List<List<KeySpec>> = when (mode) {
    KeyboardMode.ALPHA -> {
      val uppercase = shiftState != ShiftState.OFF
      val shiftLabel = when (shiftState) {
        ShiftState.OFF -> "⇧"
        ShiftState.SHIFTED -> "⬆"
        ShiftState.CAPS_LOCK -> "⇪"
      }
      buildList {
        if (showNumberRow) add(numberRow)
        add(alphaRow1.map { ch ->
          val out = if (uppercase) ch.uppercase() else ch
          KeySpec(label = out, output = out)
        })
        add(alphaRow2.map { ch ->
          val out = if (uppercase) ch.uppercase() else ch
          KeySpec(label = out, output = out)
        })
        add(
          buildList {
            add(KeySpec(label = shiftLabel, action = KeyAction.SHIFT, weight = 1.45f, showPreview = false))
            alphaRow3.forEach { ch ->
              val out = if (uppercase) ch.uppercase() else ch
              add(KeySpec(label = out, output = out))
            }
            add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.45f, showPreview = false))
          }
        )
        add(bottomRow(mode = mode, enterLabel = enterLabel))
      }
    }

    KeyboardMode.SYMBOLS -> listOf(
      symbolsRow1.map { KeySpec(label = it) },
      symbolsRow2.map { KeySpec(label = it) },
      buildList {
        add(KeySpec(label = "=\\<", action = KeyAction.MODE_SYMBOLS_MORE, weight = 1.45f, showPreview = false))
        symbolsRow3.forEach { add(KeySpec(label = it)) }
        add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.45f, showPreview = false))
      },
      bottomRow(mode = mode, enterLabel = enterLabel),
    )

    KeyboardMode.SYMBOLS_MORE -> listOf(
      symbolsMoreRow1.map { KeySpec(label = it) },
      symbolsMoreRow2.map { KeySpec(label = it) },
      buildList {
        add(KeySpec(label = "?123", action = KeyAction.MODE_SYMBOLS, weight = 1.45f, showPreview = false))
        symbolsMoreRow3.forEach { add(KeySpec(label = it)) }
        add(KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 1.45f, showPreview = false))
      },
      bottomRow(mode = mode, enterLabel = enterLabel),
    )

    KeyboardMode.DIALPAD -> dialpadRows(enterLabel = enterLabel, isPhoneField = isPhoneField)

    KeyboardMode.EMOJI -> emptyList()
  }

  private fun dialpadRows(enterLabel: String, isPhoneField: Boolean): List<List<KeySpec>> {
    val op1 = if (isPhoneField) "+" else "-"
    val op2 = if (isPhoneField) "*" else "+"
    val bottomRight = if (isPhoneField) "#" else "."
    return listOf(
      listOf(
        KeySpec(label = "1", output = "1", weight = 1.15f),
        KeySpec(label = "2", output = "2", weight = 1.15f),
        KeySpec(label = "3", output = "3", weight = 1.15f),
        KeySpec(label = "⌫", action = KeyAction.BACKSPACE, weight = 0.9f, showPreview = false),
      ),
      listOf(
        KeySpec(label = "4", output = "4", weight = 1.15f),
        KeySpec(label = "5", output = "5", weight = 1.15f),
        KeySpec(label = "6", output = "6", weight = 1.15f),
        KeySpec(label = op1, output = op1, weight = 0.9f, showPreview = false),
      ),
      listOf(
        KeySpec(label = "7", output = "7", weight = 1.15f),
        KeySpec(label = "8", output = "8", weight = 1.15f),
        KeySpec(label = "9", output = "9", weight = 1.15f),
        KeySpec(label = op2, output = op2, weight = 0.9f, showPreview = false),
      ),
      listOf(
        KeySpec(label = "ABC", action = KeyAction.MODE_ALPHA, weight = 1.15f, showPreview = false),
        KeySpec(label = "0", output = "0", weight = 1.15f),
        KeySpec(label = bottomRight, output = bottomRight, weight = 1.15f, showPreview = false),
        KeySpec(label = enterLabel, action = KeyAction.ENTER, weight = 0.9f, showPreview = false),
      ),
    )
  }

  private fun bottomRow(mode: KeyboardMode, enterLabel: String): List<KeySpec> {
    val switchKey = if (mode == KeyboardMode.ALPHA) {
      KeySpec(label = "?123", action = KeyAction.MODE_SYMBOLS, weight = 1.5f, showPreview = false)
    } else {
      KeySpec(label = "ABC", action = KeyAction.MODE_ALPHA, weight = 1.5f, showPreview = false)
    }
    return listOf(
      switchKey,
      KeySpec(label = "😊", action = KeyAction.MODE_EMOJI, weight = 1.0f, showPreview = false),
      KeySpec(label = ",", output = ",", weight = 0.85f),
      KeySpec(label = "QuickKeys", output = " ", action = KeyAction.SPACE, weight = 3.8f, showPreview = false),
      KeySpec(label = ".", output = ".", weight = 0.85f),
      KeySpec(label = enterLabel, action = KeyAction.ENTER, weight = 1.6f, showPreview = false),
    )
  }
}
