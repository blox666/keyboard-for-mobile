package com.example.quickkeys.ime

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Privacy-first notification listener that ONLY reads notification text while the user
 * has explicitly tapped "Auto-Enter OTP" on the QuickKeys dialpad.
 * Never logs, stores, or transmits notification content.
 */
class OtpNotificationListenerService : NotificationListenerService() {

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (!isAwaitingOtp || sbn == null) return
    if (sbn.packageName == packageName) return

    val notification = sbn.notification ?: return
    val text = extractNotificationText(notification)
    if (text.isBlank()) return

    val otp = OtpExtractor.extract(text, requireKeyword = true) ?: return
    if (!isAwaitingOtp) return
    isAwaitingOtp = false
    mainHandler.post {
      otpCallback?.invoke(otp)
    }
  }

  private fun extractNotificationText(notification: Notification): String {
    val extras = notification.extras ?: return notification.tickerText?.toString().orEmpty()
    val parts = ArrayList<String>(4)
    extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      val messages = try {
        @Suppress("DEPRECATION")
        extras.getParcelableArray(Notification.EXTRA_MESSAGES)
      } catch (_: Exception) {
        null
      }
      messages?.forEach { raw ->
        val bundle = raw as? Bundle ?: return@forEach
        bundle.getCharSequence("text")?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
      }
    }
    notification.tickerText?.toString()?.let { if (it.isNotBlank()) parts.add(it) }
    return parts.joinToString(" ")
  }

  companion object {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isAwaitingOtp: Boolean = false

    @Volatile
    private var otpCallback: ((String) -> Unit)? = null

    fun isListening(): Boolean = isAwaitingOtp

    fun startWaiting(onOtpFound: (String) -> Unit) {
      otpCallback = onOtpFound
      isAwaitingOtp = true
    }

    fun stopWaiting() {
      isAwaitingOtp = false
      otpCallback = null
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
      val flat = Settings.Secure.getString(
        context.contentResolver,
        "enabled_notification_listeners",
      ).orEmpty()
      if (flat.isBlank()) return false
      val target = ComponentName(context, OtpNotificationListenerService::class.java)
      return flat.split(':').any { entry ->
        val cn = ComponentName.unflattenFromString(entry)
        cn == target
      }
    }

    fun openNotificationAccessSettings(context: Context) {
      val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      try {
        context.startActivity(intent)
      } catch (_: Exception) {
        val fallback = Intent(Settings.ACTION_SETTINGS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(fallback)
      }
    }
  }
}
