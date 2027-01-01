package com.example.quickkeys.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutsTest {

  @Test
  fun phoneDialpadContainsDigitsZeroThroughNineAndPhoneSymbols() {
    val rows = KeyboardLayouts.rowsFor(
      mode = KeyboardMode.DIALPAD,
      shiftState = ShiftState.OFF,
      showNumberRow = true,
      enterLabel = "Call",
      isPhoneField = true,
    )
    assertEquals(4, rows.size)
    val labels = rows.flatten().map { it.label }
    for (d in '0'..'9') {
      assertTrue("Missing digit $d", d.toString() in labels)
    }
    assertTrue("+" in labels)
    assertTrue("*" in labels)
    assertTrue("#" in labels)
    assertTrue("ABC" in labels)
    assertTrue("⌫" in labels)
    assertTrue("Call" in labels)
  }

  @Test
  fun numberDialpadContainsDigitsAndDecimalOperators() {
    val rows = KeyboardLayouts.rowsFor(
      mode = KeyboardMode.DIALPAD,
      shiftState = ShiftState.OFF,
      showNumberRow = false,
      enterLabel = "Done",
      isPhoneField = false,
    )
    assertEquals(4, rows.size)
    val labels = rows.flatten().map { it.label }
    for (d in '0'..'9') {
      assertTrue("Missing digit $d", d.toString() in labels)
    }
    assertTrue("-" in labels)
    assertTrue("+" in labels)
    assertTrue("." in labels)
    assertTrue("ABC" in labels)
    assertTrue("Done" in labels)
  }
}
