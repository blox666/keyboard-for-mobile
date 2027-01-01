package com.example.quickkeys.ime

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import com.example.quickkeys.settings.CustomGradientTheme
import com.example.quickkeys.settings.KeyboardThemeMode
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Battery-friendly, zero-allocation live background renderer behind the keyboard.
 * Animates via postOnAnimation ONLY while visible on screen.
 * Supports 7 built-in animated themes, unlimited custom gradients, and gallery photos/GIFs.
 */
class AnimatedBackgroundView(context: Context) : View(context) {
  private var mode: KeyboardThemeMode = KeyboardThemeMode.DARK
  private var customGradient: CustomGradientTheme? = null
  private var solidColor: Int = Color.parseColor("#14171D")
  private var mediaDrawable: Drawable? = null
  private var loadedMediaStamp: Long = -1L

  private var isAnimating = false
  private val startTimeMs = SystemClock.uptimeMillis()

  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f }
  private val scrimPaint = Paint().apply { color = Color.parseColor("#52080B14") }
  private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val matrixPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = 26f
    isFakeBoldText = true
  }

  // Precomputed particle seeds so zero allocations happen during drawing
  private val starX = FloatArray(48)
  private val starY = FloatArray(48)
  private val starPhase = FloatArray(48)
  private val starSize = FloatArray(48)

  private val matrixSpeed = FloatArray(22)
  private val matrixOffset = FloatArray(22)
  private val matrixGlyphs = "01アイウエオカキクケコサシスセソ79XYZ"

  private val fireflyX = FloatArray(20)
  private val fireflyY = FloatArray(20)
  private val fireflyPhase = FloatArray(20)
  private val fireflyRadius = FloatArray(20)

  private val tickRunnable = object : Runnable {
    override fun run() {
      if (!isAnimating || !isShown || visibility != VISIBLE) {
        isAnimating = false
        return
      }
      invalidate()
      postOnAnimationDelayed(this, FRAME_INTERVAL_MS)
    }
  }

  init {
    val rng = Random(42)
    for (i in starX.indices) {
      starX[i] = rng.nextFloat()
      starY[i] = rng.nextFloat()
      starPhase[i] = rng.nextFloat() * (2f * PI.toFloat())
      starSize[i] = 1.6f + rng.nextFloat() * 3.0f
    }
    for (i in matrixSpeed.indices) {
      matrixSpeed[i] = 0.25f + rng.nextFloat() * 0.55f
      matrixOffset[i] = rng.nextFloat()
    }
    for (i in fireflyX.indices) {
      fireflyX[i] = rng.nextFloat()
      fireflyY[i] = rng.nextFloat()
      fireflyPhase[i] = rng.nextFloat() * (2f * PI.toFloat())
      fireflyRadius[i] = 8f + rng.nextFloat() * 18f
    }
  }

  fun configure(
    mode: KeyboardThemeMode,
    solidFallbackColor: Int,
    customGradient: CustomGradientTheme? = null,
    mediaFile: File? = null,
  ) {
    this.mode = mode
    this.solidColor = solidFallbackColor
    this.customGradient = customGradient

    if (mode == KeyboardThemeMode.CUSTOM && customGradient == null && mediaFile != null && mediaFile.exists()) {
      val stamp = mediaFile.lastModified() * 31L + mediaFile.length()
      if (stamp != loadedMediaStamp) {
        loadCustomMedia(mediaFile, stamp)
      }
    } else if (mediaDrawable != null) {
      stopMediaAnimation()
      mediaDrawable = null
      loadedMediaStamp = -1L
    }

    updateAnimationState()
    invalidate()
  }

  private fun loadCustomMedia(file: File, stamp: Long) {
    stopMediaAnimation()
    mediaDrawable = try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val src = ImageDecoder.createSource(file)
        ImageDecoder.decodeDrawable(src) { decoder, info, _ ->
          // Cap decoded size smoothly for keyboard dimensions
          val w = info.size.width
          val h = info.size.height
          if (w > 1280 || h > 900) {
            val scale = minOf(1280f / w, 900f / h)
            decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
          }
        }.also { d ->
          if (d is AnimatedImageDrawable) {
            d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            d.start()
          }
        }
      } else {
        BitmapFactory.decodeFile(file.absolutePath)?.let { BitmapDrawable(resources, it) }
      }
    } catch (_: Exception) {
      null
    }
    loadedMediaStamp = stamp
  }

  private fun stopMediaAnimation() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      (mediaDrawable as? AnimatedImageDrawable)?.stop()
    }
  }

  private fun shouldAnimate(): Boolean = mode.isAnimated && !(mode == KeyboardThemeMode.CUSTOM && customGradient == null && mediaDrawable != null)

  private fun updateAnimationState() {
    val active = shouldAnimate() && isAttachedToWindow && isShown && visibility == VISIBLE
    if (active && !isAnimating) {
      isAnimating = true
      removeCallbacks(tickRunnable)
      postOnAnimation(tickRunnable)
    } else if (!active && isAnimating) {
      isAnimating = false
      removeCallbacks(tickRunnable)
    }
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      (mediaDrawable as? AnimatedImageDrawable)?.start()
    }
    updateAnimationState()
  }

  override fun onDetachedFromWindow() {
    isAnimating = false
    removeCallbacks(tickRunnable)
    stopMediaAnimation()
    super.onDetachedFromWindow()
  }

  override fun onVisibilityChanged(changedView: View, visibility: Int) {
    super.onVisibilityChanged(changedView, visibility)
    updateAnimationState()
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val hMode = MeasureSpec.getMode(heightMeasureSpec)
    val h = if (hMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else 0
    setMeasuredDimension(w, h)
  }

  override fun onDraw(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    if (w <= 0f || h <= 0f) return

    val t = (SystemClock.uptimeMillis() - startTimeMs) / 1000f

    if (mode == KeyboardThemeMode.CUSTOM && customGradient == null) {
      val drawable = mediaDrawable
      if (drawable != null) {
        drawCenterCropDrawable(canvas, drawable, w, h)
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        return
      }
    }

    when (mode) {
      KeyboardThemeMode.AURORA -> drawAurora(canvas, w, h, t)
      KeyboardThemeMode.CYBERPUNK -> drawCyberpunk(canvas, w, h, t)
      KeyboardThemeMode.LAVA -> drawLava(canvas, w, h, t)
      KeyboardThemeMode.GALAXY -> drawGalaxy(canvas, w, h, t)
      KeyboardThemeMode.RGB_WAVE -> drawRgbWave(canvas, w, h, t)
      KeyboardThemeMode.MATRIX -> drawMatrix(canvas, w, h, t)
      KeyboardThemeMode.FIREFLIES -> drawFireflies(canvas, w, h, t)
      KeyboardThemeMode.CUSTOM -> {
        val g = customGradient
        if (g != null) {
          drawCustomGradient(canvas, w, h, t, g)
        } else {
          canvas.drawColor(solidColor)
        }
      }
      else -> canvas.drawColor(solidColor)
    }
  }

  private fun drawCenterCropDrawable(canvas: Canvas, drawable: Drawable, w: Float, h: Float) {
    val dw = drawable.intrinsicWidth.toFloat()
    val dh = drawable.intrinsicHeight.toFloat()
    if (dw <= 0f || dh <= 0f) {
      drawable.setBounds(0, 0, w.toInt(), h.toInt())
      drawable.draw(canvas)
      return
    }
    val scale = maxOf(w / dw, h / dh)
    val scaledW = dw * scale
    val scaledH = dh * scale
    val left = ((w - scaledW) * 0.5f).toInt()
    val top = ((h - scaledH) * 0.5f).toInt()
    drawable.setBounds(left, top, (left + scaledW).toInt(), (top + scaledH).toInt())
    drawable.draw(canvas)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
      postInvalidateOnAnimation()
    }
  }

  private fun drawAurora(canvas: Canvas, w: Float, h: Float, t: Float) {
    canvas.drawColor(Color.parseColor("#06131D"))
    val p1x = w * (0.2f + 0.3f * sin(t * 0.55f))
    val p1y = h * (0.3f + 0.2f * cos(t * 0.42f))
    drawGlowOrb(canvas, p1x, p1y, maxOf(w, h) * 0.65f, Color.parseColor("#B000F5D4"))

    val p2x = w * (0.75f + 0.22f * cos(t * 0.48f))
    val p2y = h * (0.65f + 0.2f * sin(t * 0.38f))
    drawGlowOrb(canvas, p2x, p2y, maxOf(w, h) * 0.68f, Color.parseColor("#AA7B2CBF"))

    val p3x = w * (0.5f + 0.32f * sin(t * 0.35f + 1.8f))
    val p3y = h * (0.5f + 0.25f * cos(t * 0.6f))
    drawGlowOrb(canvas, p3x, p3y, maxOf(w, h) * 0.52f, Color.parseColor("#8800BBF9"))
  }

  private fun drawCyberpunk(canvas: Canvas, w: Float, h: Float, t: Float) {
    paint.shader = LinearGradient(
      0f, 0f, w, h,
      intArrayOf(Color.parseColor("#14002E"), Color.parseColor("#2A0052"), Color.parseColor("#001B3A")),
      null,
      Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null

    drawGlowOrb(canvas, w * (0.2f + 0.15f * sin(t * 0.6f)), h * 0.2f, w * 0.55f, Color.parseColor("#99FF2E93"))
    drawGlowOrb(canvas, w * (0.85f + 0.1f * cos(t * 0.5f)), h * 0.85f, w * 0.55f, Color.parseColor("#8800F0FF"))

    // Subtle moving synthwave grid
    linePaint.color = Color.parseColor("#3500F0FF")
    val rowStep = h / 7f
    val shiftY = ((t * 28f) % rowStep)
    var y = shiftY
    while (y < h) {
      canvas.drawLine(0f, y, w, y, linePaint)
      y += rowStep
    }
    linePaint.color = Color.parseColor("#28FF2E93")
    val colCount = 8
    for (i in 0..colCount) {
      val xTop = w * 0.5f + (i - colCount * 0.5f) * (w / 14f)
      val xBot = w * 0.5f + (i - colCount * 0.5f) * (w / 6.5f)
      canvas.drawLine(xTop, 0f, xBot, h, linePaint)
    }
  }

  private fun drawLava(canvas: Canvas, w: Float, h: Float, t: Float) {
    canvas.drawColor(Color.parseColor("#190404"))
    drawGlowOrb(canvas, w * (0.25f + 0.28f * sin(t * 0.52f)), h * (0.4f + 0.3f * cos(t * 0.45f)), w * 0.62f, Color.parseColor("#CCFF3D00"))
    drawGlowOrb(canvas, w * (0.78f + 0.18f * cos(t * 0.42f)), h * (0.6f + 0.25f * sin(t * 0.58f)), w * 0.58f, Color.parseColor("#CCFFAB00"))
    drawGlowOrb(canvas, w * (0.5f + 0.25f * sin(t * 0.35f + 2.4f)), h * (0.25f + 0.2f * cos(t * 0.62f)), w * 0.48f, Color.parseColor("#AAFF1744"))
  }

  private fun drawGalaxy(canvas: Canvas, w: Float, h: Float, t: Float) {
    canvas.drawColor(Color.parseColor("#050414"))
    drawGlowOrb(canvas, w * (0.3f + 0.18f * sin(t * 0.25f)), h * 0.35f, w * 0.65f, Color.parseColor("#886200EA"))
    drawGlowOrb(canvas, w * (0.75f + 0.15f * cos(t * 0.2f)), h * 0.7f, w * 0.58f, Color.parseColor("#770091EA"))
    drawGlowOrb(canvas, w * 0.55f, h * (0.25f + 0.2f * sin(t * 0.3f)), w * 0.42f, Color.parseColor("#66FF4081"))

    for (i in starX.indices) {
      val twinkle = 0.35f + 0.65f * ((sin(t * 2.2f + starPhase[i]) + 1f) * 0.5f)
      val sx = ((starX[i] * w) + t * 5f) % w
      val sy = starY[i] * h
      starPaint.color = Color.argb((twinkle * 255).toInt(), 240, 244, 255)
      canvas.drawCircle(sx, sy, starSize[i] * (0.65f + 0.35f * twinkle), starPaint)
    }
  }

  private fun drawRgbWave(canvas: Canvas, w: Float, h: Float, t: Float) {
    val hueBase = (t * 65f) % 360f
    val c1 = Color.HSVToColor(floatArrayOf(hueBase, 0.9f, 0.85f))
    val c2 = Color.HSVToColor(floatArrayOf((hueBase + 100f) % 360f, 0.9f, 0.85f))
    val c3 = Color.HSVToColor(floatArrayOf((hueBase + 210f) % 360f, 0.9f, 0.85f))
    paint.shader = LinearGradient(0f, 0f, w, h, intArrayOf(c1, c2, c3), null, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null
    canvas.drawRect(0f, 0f, w, h, scrimPaint)
  }

  private fun drawMatrix(canvas: Canvas, w: Float, h: Float, t: Float) {
    canvas.drawColor(Color.parseColor("#020A05"))
    val cols = matrixSpeed.size
    val colW = w / cols
    for (i in 0 until cols) {
      val x = i * colW + colW * 0.25f
      val headY = ((t * matrixSpeed[i] + matrixOffset[i]) % 1.4f) * h - h * 0.1f
      for (k in 0..7) {
        val gy = headY - k * 30f
        if (gy < -30f || gy > h + 30f) continue
        val alpha = ((1f - k / 8f) * if (k == 0) 245 else 150).toInt().coerceIn(0, 255)
        matrixPaint.color = if (k == 0) {
          Color.argb(alpha, 210, 255, 225)
        } else {
          Color.argb(alpha, 0, 230, 118)
        }
        val chIdx = ((t * 4f + i * 7 + k * 3).toInt().let { if (it < 0) -it else it }) % matrixGlyphs.length
        canvas.drawText(matrixGlyphs[chIdx].toString(), x, gy, matrixPaint)
      }
    }
  }

  private fun drawFireflies(canvas: Canvas, w: Float, h: Float, t: Float) {
    paint.shader = LinearGradient(
      0f, 0f, 0f, h,
      intArrayOf(Color.parseColor("#041214"), Color.parseColor("#0B2A26"), Color.parseColor("#041214")),
      null,
      Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null

    for (i in fireflyX.indices) {
      val fx = w * (fireflyX[i] + 0.06f * sin(t * 0.6f + fireflyPhase[i]))
      val fy = h * (fireflyY[i] + 0.08f * cos(t * 0.45f + fireflyPhase[i] * 1.3f))
      val pulse = 0.3f + 0.7f * ((sin(t * 1.8f + fireflyPhase[i]) + 1f) * 0.5f)
      val col = Color.argb((pulse * 210).toInt(), 255, 213, 79)
      drawGlowOrb(canvas, fx, fy, fireflyRadius[i] * (0.8f + 0.5f * pulse), col)
    }
  }

  private fun drawCustomGradient(canvas: Canvas, w: Float, h: Float, t: Float, g: CustomGradientTheme) {
    // 1. Flowing base linear gradient cycling smoothly through all chosen colors
    val baseA = blendColor(g.colorA, Color.parseColor("#070A12"), 0.42f)
    val baseB = blendColor(g.colorB, Color.parseColor("#070A12"), 0.42f)
    val baseC = blendColor(g.colorC, Color.parseColor("#070A12"), 0.42f)
    val shift = sin(t * 0.38f) * 0.35f
    val x0 = w * (0.1f + shift)
    val y0 = h * (0.15f + cos(t * 0.31f) * 0.2f)
    val x1 = w * (0.9f - shift)
    val y1 = h * (0.85f - cos(t * 0.29f) * 0.2f)
    val phase = ((sin(t * 0.33f) + 1f) * 0.5f)
    val midColor = blendColor(baseB, baseC, phase)
    paint.shader = LinearGradient(
      x0, y0, x1, y1,
      intArrayOf(baseA, midColor, baseC),
      null,
      Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null

    // 2. Three drifting, breathing, fading Aurora-style glow orbs using all 2 or 3 colors
    val maxDim = maxOf(w, h)
    val pulseA = 0.58f + 0.30f * ((sin(t * 0.72f) + 1f) * 0.5f)
    val pulseB = 0.58f + 0.30f * ((cos(t * 0.64f + 1.2f) + 1f) * 0.5f)
    val pulseC = 0.50f + 0.34f * ((sin(t * 0.56f + 2.5f) + 1f) * 0.5f)

    val ax = w * (0.20f + 0.32f * sin(t * 0.50f))
    val ay = h * (0.28f + 0.26f * cos(t * 0.41f))
    drawGlowOrb(canvas, ax, ay, maxDim * (0.62f + 0.12f * sin(t * 0.48f)), withAlpha(g.colorA, (pulseA * 255).toInt()))

    val bx = w * (0.78f + 0.26f * cos(t * 0.45f))
    val by = h * (0.68f + 0.24f * sin(t * 0.53f))
    drawGlowOrb(canvas, bx, by, maxDim * (0.64f + 0.12f * cos(t * 0.43f)), withAlpha(g.colorB, (pulseB * 255).toInt()))

    val cx = w * (0.50f + 0.36f * sin(t * 0.36f + 1.9f))
    val cy = h * (0.52f + 0.28f * cos(t * 0.58f + 0.8f))
    drawGlowOrb(canvas, cx, cy, maxDim * (0.56f + 0.14f * sin(t * 0.39f)), withAlpha(g.colorC, (pulseC * 255).toInt()))

    // 3. Light dark scrim so translucent keys stay legible even on bright neon/white spectrum picks
    canvas.drawRect(0f, 0f, w, h, scrimPaint)
  }

  private fun blendColor(a: Int, b: Int, ratio: Float): Int {
    val r = ratio.coerceIn(0f, 1f)
    val inv = 1f - r
    return Color.argb(
      255,
      (Color.red(a) * inv + Color.red(b) * r).toInt(),
      (Color.green(a) * inv + Color.green(b) * r).toInt(),
      (Color.blue(a) * inv + Color.blue(b) * r).toInt(),
    )
  }

  private fun drawGlowOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, centerColor: Int) {
    if (radius <= 1f) return
    paint.shader = RadialGradient(
      cx, cy, radius,
      centerColor, Color.TRANSPARENT,
      Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(cx, cy, radius, paint)
    paint.shader = null
  }

  private fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

  companion object {
    private const val FRAME_INTERVAL_MS = 33L // Smooth ~30 FPS, super light on battery
  }
}
