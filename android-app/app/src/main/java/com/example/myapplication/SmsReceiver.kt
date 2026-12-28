package com.example.myapplication

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.myapplication.ui.screens.plainLanguageReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

open class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.d(TAG, "Broadcast received with action=$action")
        if (action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION && action != Telephony.Sms.Intents.SMS_DELIVER_ACTION && action != TEST_ACTION) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ThreatRepository.init(appContext)

                val sp = appContext.getSharedPreferences("deceptiguard_prefs", Context.MODE_PRIVATE)
                val smsReadingOn = sp.getBoolean("sms_reading_on", true)

                if (!ThreatRepository.masterProtectionOn || !ThreatRepository.smsShieldOn || !smsReadingOn) {
                    Log.d(TAG, "Skipped: SMS protection toggle is OFF (master=${ThreatRepository.masterProtectionOn}, sms=${ThreatRepository.smsShieldOn}, smsReading=$smsReadingOn)")
                    return@launch
                }

                val sender: String
                val rawBody: String
                val messages = try {
                    Telephony.Sms.Intents.getMessagesFromIntent(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to parse SMS messages from intent: ${e.javaClass.simpleName}")
                    null
                }
                if (!messages.isNullOrEmpty()) {
                    rawBody = messages.joinToString("") { it.displayMessageBody ?: it.messageBody ?: "" }
                    sender = messages.firstOrNull()?.originatingAddress ?: "Unknown"
                } else {
                    rawBody = intent.getStringExtra("message")
                        ?: intent.getStringExtra("sms_body")
                        ?: intent.getStringExtra("body")
                        ?: intent.getStringExtra("text")
                        ?: intent.getStringExtra("msg")
                        ?: ""
                    sender = intent.getStringExtra("sender")
                        ?: intent.getStringExtra("originatingAddress")
                        ?: intent.getStringExtra("from")
                        ?: "Unknown"
                }
                if (rawBody.isBlank()) {
                    Log.d(TAG, "Skipped: empty message body")
                    return@launch
                }


                val processor = MessageProcessor()
                processor.processMessage(
                    context = appContext,
                    receiverId = "SmsReceiver",
                    sender = sender,
                    rawBody = rawBody,
                    modality = "SMS",
                    sourceType = "AUTO",
                    triggerInAppAlert = false
                )
            } catch (e: Throwable) {
                Log.e(TAG, "SMS processing exception: ${e.javaClass.simpleName}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showThreatNotification(
        context: Context,
        maskedSender: String,
        severity: String,
        score: Int,
        reason: String,
        eventId: Int
    ) {
        val now = System.currentTimeMillis()
        val lastNotify = recentNotifyMap[eventId]
        if (lastNotify != null && (now - lastNotify) < 2000L) {
            Log.d(TAG, "Throttled notification enqueue for eventId=$eventId within 2s window")
            return
        }
        recentNotifyMap[eventId] = now
        if (recentNotifyMap.size > 50) {
            recentNotifyMap.entries.removeIf { (now - it.value) > 30000L }
        }

        val channelId = "deceptiguard_threats"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "DeceptiGuard Threat Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Real-time AI threat warnings for incoming SMS"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("OPEN_EVENT_ID", eventId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, eventId, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val plainReason = if (score < 0 || severity == "NOT_CHECKED") "New message not checked (analysis failed after retries)" else plainLanguageReason(reason)
        val titleText = when {
            score < 0 || severity == "NOT_CHECKED" -> "New message not checked from $maskedSender"
            score >= 90 -> "Critical ($severity) scam message from $maskedSender"
            score >= 80 -> "Likely ($severity) scam message from $maskedSender"
            else -> "Suspicious link detected from $maskedSender"
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(titleText)
            .setContentText(plainReason)
            .setStyle(NotificationCompat.BigTextStyle().bigText("Why: $plainReason\nSender: $maskedSender"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()

        manager.notify(eventId, notification)
    }

    companion object {
        private const val TAG = "DeceptiGuardSms"
        const val TEST_ACTION = "com.example.myapplication.TEST_SMS_RECEIVED"
        const val ALERT_THRESHOLD = 50

        private val recentNotifyMap = ConcurrentHashMap<Int, Long>()

        fun showThreatNotificationHelper(
            context: Context,
            maskedSender: String,
            severity: String,
            score: Int,
            reason: String,
            eventId: Int
        ) {
            val instance = SmsReceiver()
            instance.showThreatNotification(context, maskedSender, severity, score, reason, eventId)
        }
    }
}
