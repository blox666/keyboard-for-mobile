package com.example.quickkeys.ime

/**
 * Pure Kotlin OTP extractor for SMS, WhatsApp, and email notifications.
 * Designed to extract 4–8 digit verification codes while avoiding false positives
 * such as phone numbers, currency amounts, dates, or long transaction IDs.
 */
object OtpExtractor {

  private val OTP_KEYWORD_REGEX = Regex(
    pattern = "\\b(otp|one[-\\s]?time(?:\\s+(?:password|passcode|pin|code))?|verification\\s+code|verify(?:\\s+code)?|security\\s+code|passcode|auth(?:entication)?\\s+code|login\\s+code|confirmation\\s+code|secret\\s+code|pin|code)\\b",
    option = RegexOption.IGNORE_CASE,
  )

  private val STRONG_CODE_NEAR_KEYWORD = Regex(
    pattern = "(?:otp|one[-\\s]?time(?:\\s+(?:password|passcode|pin|code))?|verification\\s+code|security\\s+code|passcode|auth(?:entication)?\\s+code|login\\s+code|confirmation\\s+code|secret\\s+code|code|pin)\\s*(?:is|:|-|=|\\s)\\s*(?:<#>\\s*)?(\\d{4,8}|\\d{3}[\\s-]\\d{3}|\\d{2}[\\s-]\\d{2}[\\s-]\\d{2})\\b",
    option = RegexOption.IGNORE_CASE,
  )

  private val CODE_BEFORE_KEYWORD = Regex(
    pattern = "\\b(\\d{4,8}|\\d{3}[\\s-]\\d{3})\\b\\s+(?:is\\s+(?:your|the)\\s+)?(?:otp|one[-\\s]?time|verification|security|login|auth|confirmation|secret)?\\s*(?:code|otp|passcode|pin)\\b",
    option = RegexOption.IGNORE_CASE,
  )

  private val CANDIDATE_DIGITS = Regex(
    pattern = "(?<![+\\d₹$€£])\\b(\\d{4,8}|\\d{3}[\\s-]\\d{3})\\b(?!\\d)",
  )

  private val CURRENCY_BEFORE_REGEX = Regex(
    pattern = "(?:rs\\.?|inr|usd|eur|gbp|₹|\\$|€|£|amt|amount|balance|bal)\\s*$",
    option = RegexOption.IGNORE_CASE,
  )

  private val ACCOUNT_BEFORE_REGEX = Regex(
    pattern = "(?:a/c|acct|account|card|ending|ref|txn|order|id|no\\.?|number|call|dial|tel|mob|mobile|ph)\\s*[:\\-#x*]*\\s*$",
    option = RegexOption.IGNORE_CASE,
  )

  private val YEAR_RANGE = 1900..2100

  /**
   * Returns true if the message strongly reads like an OTP / verification message.
   */
  fun isLikelyOtpMessage(text: String): Boolean {
    if (text.isBlank()) return false
    return OTP_KEYWORD_REGEX.containsMatchIn(text)
  }

  /**
   * Extracts a normalized numeric OTP (4–8 digits) from [text], or null if none matches.
   * When [requireKeyword] is true, ignores plain numbers with no OTP context.
   */
  fun extract(text: String, requireKeyword: Boolean = true): String? {
    val clean = text.trim()
    if (clean.isEmpty()) return null

    // 1. Highest confidence: "Your OTP is 482910" / "code: 123-456" / "PIN: 4321"
    STRONG_CODE_NEAR_KEYWORD.find(clean)?.let { match ->
      val normalized = normalizeDigits(match.groupValues[1])
      if (normalized.length in 4..8) return normalized
    }

    // 2. High confidence: "482910 is your verification code" / "123 456 is your OTP"
    CODE_BEFORE_KEYWORD.find(clean)?.let { match ->
      val normalized = normalizeDigits(match.groupValues[1])
      if (normalized.length in 4..8) return normalized
    }

    val hasKeyword = OTP_KEYWORD_REGEX.containsMatchIn(clean)
    if (requireKeyword && !hasKeyword) return null

    // 3. Fallback when an OTP keyword exists anywhere in the text (e.g., "Use 482910 to verify your login")
    //    or when caller explicitly allows keyword-less numeric extraction (e.g., user copied just "482910").
    val keywordIdx = OTP_KEYWORD_REGEX.find(clean)?.range?.first ?: 0
    val candidates = CANDIDATE_DIGITS.findAll(clean).mapNotNull { match ->
      val start = match.range.first
      val raw = match.groupValues[1]
      val digits = normalizeDigits(raw)
      if (digits.length !in 4..8) return@mapNotNull null

      val prefixWindow = clean.substring((start - 20).coerceAtLeast(0), start)
      if (CURRENCY_BEFORE_REGEX.containsMatchIn(prefixWindow)) return@mapNotNull null
      if (ACCOUNT_BEFORE_REGEX.containsMatchIn(prefixWindow)) return@mapNotNull null

      // Avoid matching a plain 4-digit year unless it's strictly required with no other choice
      val asInt = digits.toIntOrNull()
      val isLikelyYear = digits.length == 4 && asInt != null && asInt in YEAR_RANGE && !hasKeyword
      if (isLikelyYear) return@mapNotNull null

      // If no keyword, only accept pure exact 4–8 digit string (e.g., user copied just the OTP)
      if (!hasKeyword && clean != raw && clean != digits) return@mapNotNull null

      val distance = kotlin.math.abs(start - keywordIdx)
      val lengthScore = when (digits.length) {
        6 -> 0
        4 -> 1
        5, 7, 8 -> 2
        else -> 3
      }
      Triple(digits, lengthScore, distance)
    }.toList()

    return candidates.minWithOrNull(compareBy({ it.second }, { it.third }))?.first
  }

  private fun normalizeDigits(raw: String): String =
    buildString(raw.length) {
      for (ch in raw) {
        if (ch in '0'..'9') append(ch)
      }
    }
}
