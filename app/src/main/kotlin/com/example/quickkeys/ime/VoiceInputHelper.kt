package com.example.quickkeys.ime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Wrapper around Android's built-in SpeechRecognizer (zero API key required).
 */
class VoiceInputHelper(
  private val context: Context,
  private val onStatus: (String) -> Unit,
  private val onTextResult: (String) -> Unit,
  private val onFinished: () -> Unit,
) {
  private var recognizer: SpeechRecognizer? = null
  var isListening: Boolean = false
    private set

  fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

  fun start() {
    if (isListening) return
    if (!isAvailable()) {
      onStatus("Speech service unavailable")
      onFinished()
      return
    }

    val sr = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
      it.setRecognitionListener(listener)
      recognizer = it
    }

    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
      putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    try {
      isListening = true
      onStatus("Listening… tap 🎤 to stop")
      sr.startListening(intent)
    } catch (_: Exception) {
      isListening = false
      onStatus("Could not start mic")
      onFinished()
    }
  }

  fun stop() {
    if (!isListening) return
    isListening = false
    try {
      recognizer?.stopListening()
    } catch (_: Exception) {
      // Ignore
    }
    onFinished()
  }

  fun destroy() {
    isListening = false
    try {
      recognizer?.destroy()
    } catch (_: Exception) {
      // Ignore
    }
    recognizer = null
  }

  private val listener = object : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) {
      onStatus("Listening… speak now")
    }

    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() {
      onStatus("Processing…")
    }

    override fun onError(error: Int) {
      isListening = false
      val msg = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow mic permission in QuickKeys"
        SpeechRecognizer.ERROR_AUDIO -> "Mic error"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network error"
        else -> "Voice input stopped"
      }
      onStatus(msg)
      onFinished()
    }

    override fun onResults(results: Bundle?) {
      isListening = false
      val text = results
        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()
        ?.trim()
        .orEmpty()
      if (text.isNotEmpty()) {
        onTextResult(text)
      } else {
        onStatus("Didn't catch that")
      }
      onFinished()
    }

    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
  }
}
