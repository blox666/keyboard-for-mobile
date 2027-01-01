package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpExtractorTest {

  @Test
  fun extractsStandardSixDigitOtp() {
    assertEquals("482910", OtpExtractor.extract("Your OTP is 482910. Do not share it with anyone."))
  }

  @Test
  fun extractsFourDigitOtp() {
    assertEquals("7314", OtpExtractor.extract("Use verification code: 7314 to log in."))
  }

  @Test
  fun extractsOtpBeforeKeyword() {
    assertEquals("654321", OtpExtractor.extract("654321 is your Google verification code."))
  }

  @Test
  fun extractsSpacedAndHyphenatedOtp() {
    assertEquals("123456", OtpExtractor.extract("Your security code is 123-456"))
    assertEquals("908172", OtpExtractor.extract("OTP: 908 172 for login"))
  }

  @Test
  fun avoidsCurrencyAndAccountNumbers() {
    assertNull(OtpExtractor.extract("Rs. 1500 debited from A/C 4321 on 31 Dec."))
    assertEquals("884422", OtpExtractor.extract("Transaction of ₹2500 on card ending 9812. OTP is 884422."))
  }

  @Test
  fun avoidsNonOtpMessagesWhenKeywordRequired() {
    assertNull(OtpExtractor.extract("Hey call me at 9876543210 later"))
    assertNull(OtpExtractor.extract("Meeting scheduled for 2026"))
    assertFalse(OtpExtractor.isLikelyOtpMessage("See you at 5 pm"))
    assertTrue(OtpExtractor.isLikelyOtpMessage("Your one-time password is 1234"))
  }

  @Test
  fun allowsExactCopiedCodeWhenKeywordNotRequired() {
    assertEquals("593821", OtpExtractor.extract("593821", requireKeyword = false))
    assertNull(OtpExtractor.extract("2026", requireKeyword = false))
    assertNull(OtpExtractor.extract("Order #593821 shipped", requireKeyword = false))
  }
}
