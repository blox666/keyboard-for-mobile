package com.example.quickkeys.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class FastKeyboardView(context: Context) : View(context) {

  interface Listener {
    fun onTouchDownFeedback(anchorView: View)
    fun onKeyPress(spec: KeySpec, anchorView: View)
    fun onBackspaceDown(anchorView: View)
    fun onBackspaceRepeat()
    fun onSpaceTap()
    fun onCursorMove(steps: Int)
  }

  private class KeyBox(
    var spec: KeySpec,
    val bounds: RectF = RectF(),
    val drawRect: RectF = RectF(),
    val shadowRect: RectF = RectF(),
  )

  private class ActivePointer(
    var keyBox: KeyBox,
    var committed: Boolean,
    var startX: Float,
    var lastSwipeX: Float,
    var didSwipeCursor: Boolean,
  )

  var listener: Listener? = null

  private var rows: List<List<KeySpec>> = emptyList()
  private var keyRows: Array<Array<KeyBox>> = emptyArray()
  private var palette: KeyboardPalette = KeyboardThemePalette.resolve(
    com.example.quickkeys.settings.KeyboardThemeMode.LIGHT,
    context.resources.configuration,
  )
  private var isAlphaMode = true
  private var isDialpadMode = false
  private var hasNumberRow = true
  private var shiftActive = false
  private var rowHeightPx = dp(50)
  private var numberRowHeightPx = dp(38)
  private var commitOnDown = true
  private var showKeyPopup = false

  private val activePointers = SparseArray<ActivePointer>()
  private val pressedBoxes = HashSet<KeyBox>()
  private var previewBox: KeyBox? = null

  private val mainHandler = Handler(Looper.getMainLooper())
  private var backspacePointerId: Int = MotionEvent.INVALID_POINTER_ID
  private val backspaceRepeatRunnable = object : Runnable {
    override fun run() {
      if (backspacePointerId == MotionEvent.INVALID_POINTER_ID) return
      listener?.onBackspaceRepeat()
      mainHandler.postDelayed(this, BACKSPACE_REPEAT_MS)
    }
  }

  private val keyPadH = dpF(2.5f)
  private val rowGap = dpF(6f)
  private val sidePad = dpF(4f)
  private val middleRowInset = dpF(16f)
  private val cornerRadius = dpF(8f)
  private val shadowDepth = dpF(2f)
  private val spaceSwipeStartPx = dpF(24f)
  private val spaceSwipeStepPx = dpF(18f)

  private val bgPaint = Paint()
  private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = dpF(1f)
  }
  private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
  }
  private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val previewTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    typeface = Typeface.DEFAULT_BOLD
  }
  private val normalTypeface = Typeface.DEFAULT
  private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  private val previewRect = RectF()
  private val fontMetrics = Paint.FontMetrics()

  private var lastLayoutWidth = 0
  private var lastLayoutHeight = 0

  fun configure(
    rows: List<List<KeySpec>>,
    palette: KeyboardPalette,
    isAlphaMode: Boolean,
    isDialpadMode: Boolean = false,
    hasNumberRow: Boolean,
    shiftActive: Boolean,
    rowHeightDp: Int,
    commitOnDown: Boolean,
    showKeyPopup: Boolean,
  ) {
    val structureChanged =
      rows.size != this.rows.size ||
        rows.indices.any { rows[it].size != this.rows[it].size } ||
        hasNumberRow != this.hasNumberRow ||
        isAlphaMode != this.isAlphaMode ||
        isDialpadMode != this.isDialpadMode ||
        rowHeightDp != this.rowHeightDpCached

    this.rows = rows
    this.palette = palette
    this.isAlphaMode = isAlphaMode
    this.isDialpadMode = isDialpadMode
    this.hasNumberRow = hasNumberRow
    this.shiftActive = shiftActive
    this.rowHeightDpCached = rowHeightDp
    val effectiveRowDp = if (isDialpadMode) (rowHeightDp * 1.16f).toInt().coerceIn(48, 86) else rowHeightDp
    this.rowHeightPx = dp(effectiveRowDp)
    this.numberRowHeightPx = dp((rowHeightDp * 0.78f).toInt().coerceAtLeast(32))
    this.commitOnDown = commitOnDown
    this.showKeyPopup = showKeyPopup

    bgPaint.color = if (palette.isTranslucent) android.graphics.Color.TRANSPARENT else palette.background
    shadowPaint.color = palette.keyShadow
    borderPaint.color = palette.keyBorder
    previewPaint.color = palette.previewBg
    previewTextPaint.color = palette.previewText
    previewTextPaint.textSize = spF(24f)

    // In-place swap on Shift/Auto-cap/theme updates (zero View allocation, zero layout pass!)
    if (structureChanged) {
      cancelAllPointers()
      keyRows = Array(rows.size) { r ->
        Array(rows[r].size) { c -> KeyBox(rows[r][c]) }
      }
      if (width > 0) {
        computeGeometry(width)
      }
      requestLayout()
    } else {
      for (r in rows.indices) {
        val row = rows[r]
        val boxes = keyRows[r]
        for (c in row.indices) {
          boxes[c].spec = row[c]
        }
      }
    }
    invalidate()
  }

  private var rowHeightDpCached: Int = 50

  fun cancelAllPointers() {
    stopBackspaceRepeat()
    activePointers.clear()
    pressedBoxes.clear()
    previewBox = null
    invalidate()
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val width = MeasureSpec.getSize(widthMeasureSpec)
    val totalHeight = computeTotalHeight()
    setMeasuredDimension(width, resolveSize(totalHeight, heightMeasureSpec))
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w != lastLayoutWidth || h != lastLayoutHeight) {
      lastLayoutWidth = w
      lastLayoutHeight = h
      computeGeometry(w)
    }
  }

  private fun computeTotalHeight(): Int {
    if (rows.isEmpty()) return 0
    var sum = 0f
    for (r in rows.indices) {
      val isCompactNum = isAlphaMode && hasNumberRow && r == 0
      sum += if (isCompactNum) numberRowHeightPx else rowHeightPx
      if (r < rows.lastIndex) sum += rowGap
    }
    return sum.toInt().coerceAtLeast(1)
  }

  private fun computeGeometry(totalWidth: Int) {
    if (totalWidth <= 0 || keyRows.isEmpty()) return
    var y = 0f
    for (r in keyRows.indices) {
      val boxes = keyRows[r]
      val isCompactNum = isAlphaMode && hasNumberRow && r == 0
      val rh = (if (isCompactNum) numberRowHeightPx else rowHeightPx).toFloat()
      val isMiddleAlphaRow = isAlphaMode &&
        ((hasNumberRow && r == 2) || (!hasNumberRow && r == 1))
      val inset = sidePad + if (isMiddleAlphaRow) middleRowInset else 0f
      val usableWidth = (totalWidth - inset * 2f).coerceAtLeast(1f)

      var weightSum = 0f
      for (box in boxes) weightSum += box.spec.weight

      var x = inset
      for (c in boxes.indices) {
        val box = boxes[c]
        val kw = usableWidth * (box.spec.weight / weightSum)
        // Continuous hit bounds: extend outermost keys to screen edges so zero dead zones
        val hitLeft = if (c == 0) 0f else x
        val hitRight = if (c == boxes.lastIndex) totalWidth.toFloat() else x + kw
        box.bounds.set(hitLeft, y, hitRight, y + rh + if (r < keyRows.lastIndex) rowGap else 0f)

        val dLeft = x + keyPadH
        val dRight = x + kw - keyPadH
        box.shadowRect.set(dLeft, y, dRight, y + rh)
        box.drawRect.set(dLeft, y, dRight, y + rh - shadowDepth)
        x += kw
      }
      y += rh + if (r < keyRows.lastIndex) rowGap else 0f
    }
  }

  override fun onDraw(canvas: Canvas) {
    if (!palette.isTranslucent) {
      canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
    }

    for (r in keyRows.indices) {
      val boxes = keyRows[r]
      for (c in boxes.indices) {
        drawKey(canvas, boxes[c])
      }
    }

    if (showKeyPopup) {
      previewBox?.let { drawPreview(canvas, it) }
    }
  }

  private fun drawKey(canvas: Canvas, box: KeyBox) {
    val spec = box.spec
    val isPressed = box in pressedBoxes
    val isAccent = spec.action == KeyAction.ENTER
    val isDialpadDigit = isDialpadMode && spec.label.length == 1 && spec.label[0].isDigit()
    val isSpecial = (isDialpadMode && !isDialpadDigit && !isAccent) ||
      (spec.action != KeyAction.TEXT && spec.action != KeyAction.SPACE && !isAccent)
    val isActiveShift = spec.action == KeyAction.SHIFT && shiftActive

    val keyColor = when {
      isPressed && (isAccent || isActiveShift) -> palette.accentKeyPressedBg
      isPressed && isSpecial -> palette.specialKeyPressedBg
      isPressed -> palette.keyPressedBg
      isAccent || isActiveShift -> palette.accentKeyBg
      isSpecial -> palette.specialKeyBg
      else -> palette.keyBg
    }
    val textColor = when {
      isAccent || isActiveShift -> palette.textOnAccent
      isSpecial -> palette.textSpecial
      else -> palette.textPrimary
    }

    canvas.drawRoundRect(box.shadowRect, cornerRadius, cornerRadius, shadowPaint)
    keyPaint.color = keyColor
    if (isPressed) {
      val top = box.drawRect.top + shadowDepth * 0.5f
      val bottom = box.shadowRect.bottom - shadowDepth * 0.35f
      previewRect.set(box.drawRect.left, top, box.drawRect.right, bottom)
      canvas.drawRoundRect(previewRect, cornerRadius, cornerRadius, keyPaint)
      if (palette.isTranslucent && palette.keyBorder != android.graphics.Color.TRANSPARENT) {
        canvas.drawRoundRect(previewRect, cornerRadius, cornerRadius, borderPaint)
      }
    } else {
      canvas.drawRoundRect(box.drawRect, cornerRadius, cornerRadius, keyPaint)
      if (palette.isTranslucent && palette.keyBorder != android.graphics.Color.TRANSPARENT) {
        canvas.drawRoundRect(box.drawRect, cornerRadius, cornerRadius, borderPaint)
      }
    }

    textPaint.color = textColor
    textPaint.alpha = if (spec.action == KeyAction.SPACE && !isPressed) 195 else 255
    textPaint.typeface = if (isSpecial || isAccent || isDialpadDigit || spec.action == KeyAction.SPACE) boldTypeface else normalTypeface
    val compactTextScale = if (rowHeightDpCached < 42) 0.90f else 1f
    textPaint.textSize = spF(
      when {
        isDialpadDigit -> 26f
        isDialpadMode && spec.label.length == 1 -> 22f
        spec.action == KeyAction.SPACE -> 12.5f
        spec.action == KeyAction.ENTER && spec.label.length > 2 -> 13.5f
        spec.label.length > 2 -> 13.5f
        spec.action == KeyAction.SHIFT || spec.action == KeyAction.BACKSPACE -> 19f
        spec.action == KeyAction.MODE_EMOJI -> 18f
        else -> 21f
      } * compactTextScale
    )

    textPaint.getFontMetrics(fontMetrics)
    val centerX = box.drawRect.centerX()
    val centerY = (if (isPressed) previewRect.centerY() else box.drawRect.centerY()) -
      (fontMetrics.ascent + fontMetrics.descent) * 0.5f
    canvas.drawText(spec.label, centerX, centerY, textPaint)
  }

  private fun drawPreview(canvas: Canvas, box: KeyBox) {
    if (!box.spec.showPreview) return
    val pw = dpF(46f)
    val ph = dpF(50f)
    val cx = box.drawRect.centerX().coerceIn(pw * 0.5f + dpF(4f), width - pw * 0.5f - dpF(4f))
    val bottom = box.drawRect.top - dpF(6f)
    previewRect.set(cx - pw * 0.5f, bottom - ph, cx + pw * 0.5f, bottom)
    canvas.drawRoundRect(previewRect, dpF(10f), dpF(10f), previewPaint)

    previewTextPaint.getFontMetrics(fontMetrics)
    val ty = previewRect.centerY() - (fontMetrics.ascent + fontMetrics.descent) * 0.5f
    canvas.drawText(box.spec.label, previewRect.centerX(), ty, previewTextPaint)
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
        val index = event.actionIndex
        val pointerId = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        val box = hitTest(x, y) ?: return true

        // In Standard (lift-to-commit) mode, rollover-commit any older uncommitted letter pointer
        // immediately so rapid two-thumb overlaps NEVER drop or swap characters.
        if (!commitOnDown && box.spec.action != KeyAction.BACKSPACE) {
          flushUncommittedPointers(excludingPointerId = pointerId)
        }

        val pointer = ActivePointer(
          keyBox = box,
          committed = false,
          startX = x,
          lastSwipeX = x,
          didSwipeCursor = false,
        )
        activePointers.put(pointerId, pointer)
        pressedBoxes.add(box)
        if (showKeyPopup && box.spec.showPreview) {
          previewBox = box
        }

        listener?.onTouchDownFeedback(this)

        when (box.spec.action) {
          KeyAction.BACKSPACE -> {
            pointer.committed = true
            backspacePointerId = pointerId
            listener?.onBackspaceDown(this)
            mainHandler.removeCallbacks(backspaceRepeatRunnable)
            mainHandler.postDelayed(backspaceRepeatRunnable, BACKSPACE_INITIAL_DELAY_MS)
          }
          KeyAction.SPACE -> {
            // Defer Space commit until UP so horizontal swipe moves the cursor
            pointer.committed = false
          }
          else -> {
            if (commitOnDown) {
              pointer.committed = true
              listener?.onKeyPress(box.spec, this)
            }
          }
        }
        invalidate()
        return true
      }

      MotionEvent.ACTION_MOVE -> {
        var needsRedraw = false
        for (i in 0 until event.pointerCount) {
          val pointerId = event.getPointerId(i)
          val pointer = activePointers.get(pointerId) ?: continue
          val x = event.getX(i)
          val y = event.getY(i)

          if (pointer.keyBox.spec.action == KeyAction.SPACE) {
            val totalDelta = x - pointer.startX
            if (!pointer.didSwipeCursor && abs(totalDelta) > spaceSwipeStartPx) {
              pointer.didSwipeCursor = true
            }
            if (pointer.didSwipeCursor) {
              val stepDelta = x - pointer.lastSwipeX
              if (abs(stepDelta) >= spaceSwipeStepPx) {
                val steps = (stepDelta / spaceSwipeStepPx).toInt()
                listener?.onCursorMove(steps)
                pointer.lastSwipeX += steps * spaceSwipeStepPx
              }
            }
            continue
          }

          // In Standard mode (uncommitted), allow sliding finger onto a neighboring key before release
          if (!pointer.committed && pointer.keyBox.spec.action != KeyAction.BACKSPACE) {
            val newBox = hitTest(x, y)
            if (newBox != null && newBox !== pointer.keyBox && newBox.spec.action != KeyAction.SPACE && newBox.spec.action != KeyAction.BACKSPACE) {
              pressedBoxes.remove(pointer.keyBox)
              pointer.keyBox = newBox
              pressedBoxes.add(newBox)
              if (showKeyPopup && newBox.spec.showPreview) {
                previewBox = newBox
              }
              needsRedraw = true
            }
          }
        }
        if (needsRedraw) invalidate()
        return true
      }

      MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
        val index = event.actionIndex
        val pointerId = event.getPointerId(index)
        val pointer = activePointers.get(pointerId)
        activePointers.remove(pointerId)

        if (pointer != null) {
          val box = pointer.keyBox
          if (backspacePointerId == pointerId) {
            stopBackspaceRepeat()
          }
          if (!isBoxStillPressed(box)) {
            pressedBoxes.remove(box)
          }
          if (previewBox === box) {
            previewBox = null
          }

          when (box.spec.action) {
            KeyAction.SPACE -> {
              if (!pointer.didSwipeCursor) {
                listener?.onSpaceTap()
              }
            }
            KeyAction.BACKSPACE -> Unit
            else -> {
              if (!pointer.committed) {
                pointer.committed = true
                listener?.onKeyPress(box.spec, this)
              }
            }
          }
          invalidate()
        }
        return true
      }

      MotionEvent.ACTION_CANCEL -> {
        cancelAllPointers()
        return true
      }
    }
    return super.onTouchEvent(event)
  }

  private fun flushUncommittedPointers(excludingPointerId: Int) {
    for (i in 0 until activePointers.size()) {
      val pid = activePointers.keyAt(i)
      if (pid == excludingPointerId) continue
      val p = activePointers.valueAt(i)
      if (!p.committed && p.keyBox.spec.action != KeyAction.SPACE && p.keyBox.spec.action != KeyAction.BACKSPACE) {
        p.committed = true
        listener?.onKeyPress(p.keyBox.spec, this)
      }
    }
  }

  private fun isBoxStillPressed(box: KeyBox): Boolean {
    for (i in 0 until activePointers.size()) {
      if (activePointers.valueAt(i).keyBox === box) return true
    }
    return false
  }

  private fun hitTest(x: Float, y: Float): KeyBox? {
    if (keyRows.isEmpty()) return null
    val clampedY = y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
    var chosenRow = keyRows[keyRows.lastIndex]
    for (r in keyRows.indices) {
      val boxes = keyRows[r]
      if (boxes.isEmpty()) continue
      if (clampedY <= boxes[0].bounds.bottom) {
        chosenRow = boxes
        break
      }
    }
    val clampedX = x.coerceIn(0f, width.toFloat())
    for (box in chosenRow) {
      if (clampedX >= box.bounds.left && clampedX <= box.bounds.right) {
        return box
      }
    }
    return chosenRow.lastOrNull()
  }

  private fun stopBackspaceRepeat() {
    backspacePointerId = MotionEvent.INVALID_POINTER_ID
    mainHandler.removeCallbacks(backspaceRepeatRunnable)
  }

  private fun dp(value: Int): Int =
    TypedValue.applyDimension(
      TypedValue.COMPLEX_UNIT_DIP,
      value.toFloat(),
      resources.displayMetrics,
    ).toInt()

  private fun dpF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

  private fun spF(value: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

  companion object {
    private const val BACKSPACE_INITIAL_DELAY_MS = 380L
    private const val BACKSPACE_REPEAT_MS = 48L
  }
}
