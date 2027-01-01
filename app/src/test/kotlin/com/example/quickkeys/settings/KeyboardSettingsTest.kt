package com.example.quickkeys.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardSettingsTest {

  @Test
  fun heightPresetsMatchExpectedRowHeights() {
    assertEquals(44, KeyboardSettings(keyboardHeightPercent = KeyHeightMode.COMPACT.scalePercent).effectiveRowHeightDp())
    assertEquals(50, KeyboardSettings(keyboardHeightPercent = KeyHeightMode.NORMAL.scalePercent).effectiveRowHeightDp())
    assertEquals(58, KeyboardSettings(keyboardHeightPercent = KeyHeightMode.TALL.scalePercent).effectiveRowHeightDp())
    assertEquals(68, KeyboardSettings(keyboardHeightPercent = KeyHeightMode.XL.scalePercent).effectiveRowHeightDp())
  }

  @Test
  fun heightClampsAndTotalHeightGrowsMonotonically() {
    val min = KeyboardSettings(keyboardHeightPercent = 20)
    val mid = KeyboardSettings(keyboardHeightPercent = 100)
    val max = KeyboardSettings(keyboardHeightPercent = 250)

    assertEquals(KeyboardSettings.MIN_HEIGHT_PERCENT, min.clampedHeightPercent)
    assertEquals(KeyboardSettings.MAX_HEIGHT_PERCENT, max.clampedHeightPercent)
    assertEquals(35, min.effectiveRowHeightDp())
    assertEquals(80, max.effectiveRowHeightDp())
    assertTrue(min.estimatedTotalHeightDp() < mid.estimatedTotalHeightDp())
    assertTrue(mid.estimatedTotalHeightDp() < max.estimatedTotalHeightDp())
  }

  @Test
  fun closestPresetMatchesSliderPosition() {
    assertEquals(KeyHeightMode.COMPACT, KeyHeightMode.closestForPercent(85))
    assertEquals(KeyHeightMode.NORMAL, KeyHeightMode.closestForPercent(102))
    assertEquals(KeyHeightMode.TALL, KeyHeightMode.closestForPercent(118))
    assertEquals(KeyHeightMode.XL, KeyHeightMode.closestForPercent(145))
  }
}
