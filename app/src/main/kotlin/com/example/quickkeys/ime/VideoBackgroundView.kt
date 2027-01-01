package com.example.quickkeys.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import java.io.File

/**
 * Hardware-accelerated, muted, looping video background rendered behind the translucent keyboard.
 * Uses TextureView (instead of SurfaceView) so it stays strictly inside the IME bounds and
 * supports pixel-accurate center-crop scaling without ever gliding or punching through windows.
 */
class VideoBackgroundView(context: Context) : FrameLayout(context), TextureView.SurfaceTextureListener {

  private val textureView = TextureView(context).apply {
    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
  }

  private val scrimView = View(context).apply {
    setBackgroundColor(Color.parseColor("#52080B14"))
    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
  }

  private var mediaPlayer: MediaPlayer? = null
  private var surface: Surface? = null
  private var currentFile: File? = null
  private var loadedStamp: Long = -1L
  private var isPrepared = false
  private var shouldPlay = false
  private var videoWidth = 0
  private var videoHeight = 0

  init {
    addView(textureView)
    addView(scrimView)
    textureView.surfaceTextureListener = this
    visibility = GONE
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val hMode = MeasureSpec.getMode(heightMeasureSpec)
    val h = if (hMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else 0
    super.onMeasure(
      MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
    )
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    applyCenterCropTransform()
  }

  fun configure(videoFile: File?) {
    if (videoFile == null || !videoFile.exists() || videoFile.length() <= 0L) {
      currentFile = null
      loadedStamp = -1L
      shouldPlay = false
      releasePlayer()
      visibility = GONE
      return
    }

    val stamp = videoFile.lastModified() * 31L + videoFile.length()
    currentFile = videoFile
    shouldPlay = true
    visibility = VISIBLE

    if (stamp != loadedStamp || mediaPlayer == null) {
      loadedStamp = stamp
      if (textureView.isAvailable) {
        startPlayerIfReady()
      }
    } else {
      resumePlayback()
    }
  }

  fun resumePlayback() {
    shouldPlay = true
    val file = currentFile ?: return
    if (!file.exists()) return
    if (visibility != VISIBLE) visibility = VISIBLE
    val mp = mediaPlayer
    if (mp == null) {
      if (textureView.isAvailable) startPlayerIfReady()
      return
    }
    if (isPrepared) {
      try {
        if (!mp.isPlaying) mp.start()
      } catch (_: Exception) {
        // Ignore transient state errors
      }
    }
  }

  fun pausePlayback() {
    shouldPlay = false
    val mp = mediaPlayer ?: return
    if (!isPrepared) return
    try {
      if (mp.isPlaying) mp.pause()
    } catch (_: Exception) {
      // Ignore transient state errors
    }
  }

  fun releasePlayer() {
    isPrepared = false
    videoWidth = 0
    videoHeight = 0
    val mp = mediaPlayer
    mediaPlayer = null
    if (mp != null) {
      try {
        mp.reset()
      } catch (_: Exception) {
      }
      try {
        mp.release()
      } catch (_: Exception) {
      }
    }
    val s = surface
    surface = null
    try {
      s?.release()
    } catch (_: Exception) {
    }
  }

  private fun startPlayerIfReady() {
    val file = currentFile ?: return
    val st = textureView.surfaceTexture ?: return
    releasePlayer()
    if (!file.exists() || file.length() <= 0L) return

    val surf = Surface(st)
    surface = surf
    val mp = MediaPlayer()
    mediaPlayer = mp

    try {
      mp.setSurface(surf)
      mp.isLooping = true
      mp.setVolume(0f, 0f)
      mp.setOnVideoSizeChangedListener { _, w, h ->
        if (w > 0 && h > 0) {
          videoWidth = w
          videoHeight = h
          applyCenterCropTransform()
        }
      }
      mp.setOnPreparedListener { prepared ->
        if (mediaPlayer !== prepared) return@setOnPreparedListener
        isPrepared = true
        if (prepared.videoWidth > 0 && prepared.videoHeight > 0) {
          videoWidth = prepared.videoWidth
          videoHeight = prepared.videoHeight
          applyCenterCropTransform()
        }
        try {
          prepared.setVolume(0f, 0f)
          if (shouldPlay && visibility == VISIBLE) {
            prepared.start()
          }
        } catch (_: Exception) {
        }
      }
      mp.setOnErrorListener { _, _, _ ->
        releasePlayer()
        true
      }
      mp.setDataSource(file.absolutePath)
      mp.prepareAsync()
    } catch (_: Exception) {
      releasePlayer()
    }
  }

  private fun applyCenterCropTransform() {
    val viewW = textureView.width.toFloat()
    val viewH = textureView.height.toFloat()
    if (viewW <= 0f || viewH <= 0f || videoWidth <= 0 || videoHeight <= 0) return

    val scale = maxOf(viewW / videoWidth.toFloat(), viewH / videoHeight.toFloat())
    val scaledW = videoWidth * scale
    val scaledH = videoHeight * scale
    val sx = scaledW / viewW
    val sy = scaledH / viewH

    val matrix = Matrix()
    matrix.setScale(sx, sy, viewW * 0.5f, viewH * 0.5f)
    textureView.setTransform(matrix)
  }

  override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
    if (currentFile != null && shouldPlay) {
      startPlayerIfReady()
    }
  }

  override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
    applyCenterCropTransform()
  }

  override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
    releasePlayer()
    return true
  }

  override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

  override fun onDetachedFromWindow() {
    releasePlayer()
    super.onDetachedFromWindow()
  }
}
