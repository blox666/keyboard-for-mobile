package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FontStylesTest {

  @Test
  fun includesWideVarietyOfFonts() {
    assertTrue("Expected at least 28 font styles, got ${FontStyles.ALL.size}", FontStyles.ALL.size >= 28)
    val ids = FontStyles.ALL.map { it.id }.toSet()
    assertTrue("normal" in ids)
    assertTrue("bold" in ids)
    assertTrue("strike" in ids)
    assertTrue("mythology" in ids)
    assertTrue("charity" in ids)
    assertTrue("gothic" in ids)
    assertTrue("bubble" in ids)
  }

  @Test
  fun normalLeavesTextUnchanged() {
    assertEquals("Hello World 123", FontStyles.byId("normal").transform("Hello World 123"))
  }

  @Test
  fun stylizedFontsTransformCharacters() {
    val sample = "QuickKeys"
    assertNotEquals(sample, FontStyles.byId("bold").transform(sample))
    assertNotEquals(sample, FontStyles.byId("strike").transform(sample))
    assertNotEquals(sample, FontStyles.byId("mythology").transform(sample))
    assertNotEquals(sample, FontStyles.byId("charity").transform(sample))
    assertNotEquals(sample, FontStyles.byId("bubble").transform(sample))
    assertNotEquals(sample, FontStyles.byId("gothic").transform(sample))
    assertNotEquals(sample, FontStyles.byId("underline").transform(sample))
  }

  @Test
  fun bubbleDigitsMapCorrectly() {
    val bubble = FontStyles.byId("bubble")
    assertEquals("①②③⓪", bubble.transform("1230"))
  }
}
