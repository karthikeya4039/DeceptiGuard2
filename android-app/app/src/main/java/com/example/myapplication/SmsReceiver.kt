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
                    Log.w(TAG, "Failed to parse SMS messages from intent: ${e.message}")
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


                if (isDuplicateSeenMessage(appContext, sender, rawBody)) {
                    Log.d(TAG, "Skipped duplicate message: fingerprint matches seen/blocked history")
                    return@launch
                }
                markMessageSeen(appContext, sender, rawBody)

                Log.d(TAG, "Incoming SMS captured")
                ThreatRepository.incrementSmsIntercepted(appContext)
                updateBackgroundShieldNotification(appContext)

                val sanitized = PiiSanitizer.sanitize(rawBody)
                val maskedSender = PiiSanitizer.maskSender(sender)
                val titleWithSender = if (sanitized.isNotBlank()) "\"$sanitized\" \u200B[$maskedSender]" else "SMS from $maskedSender"

                if (ThreatRepository.isWhitelisted(sender, sanitized)) {
                    Log.d(TAG, "Sender/Message is whitelisted. Recording safe analysis in Room DB.")
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = titleWithSender,
                        modality = "SMS",
                        score = 0,
                        severity = "SAFE (Whitelisted)",
                        reasons = listOf("Verified Safe by User (Trusted Sender / Whitelisted)"),
                        sourceType = "AUTO",
                        sender = sender,
                        triggerOverlay = false
                    )
                    return@launch
                }

                val result = ThreatAnalyzer.analyze(sender, sanitized)
                Log.d(TAG, "SMS analysis complete. score=${result.score}, severity=${result.severity}")

                ThreatRepository.recordAnalysis(
                    sanitizedTitle = titleWithSender,
                    modality = "SMS",
                    score = result.score,
                    severity = result.severity,
                    reasons = result.reasons,
                    sourceType = "AUTO",
                    sender = sender,
                    triggerOverlay = true
                )

                if (result.score >= ALERT_THRESHOLD) {
                    Log.d(TAG, "High-risk threat detected (score=${result.score} >= $ALERT_THRESHOLD). Triggering danger warning notification.")
                    val eventId = ThreatRepository.auditLogs.firstOrNull()?.id ?: 1
                    showThreatNotification(
                        context = appContext,
                        maskedSender = maskedSender,
                        severity = result.severity,
                        score = result.score,
                        reason = result.reasons.firstOrNull() ?: "Suspicious pattern detected",
                        eventId = eventId
                    )
                }
            } catch (e: Throwable) {
                Log.e(TAG, "SMS processing failed: ${e.message}", e)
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

        val plainReason = plainLanguageReason(reason)
        val titleText = when {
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
        private const val DEDUP_WINDOW_MS = 1500L

        private val recentSmsMap = ConcurrentHashMap<String, Long>()
        private val recentNotifyMap = ConcurrentHashMap<Int, Long>()
        private val seenFingerprintsSet = ConcurrentHashMap.newKeySet<String>()

        fun isSmsRecentlyProcessed(sender: String, rawBody: String): Boolean {
            val key = "$sender|$rawBody"
            val now = System.currentTimeMillis()
            val lastSeen = recentSmsMap[key]
            return lastSeen != null && (now - lastSeen) < 10000L
        }

        fun isDuplicateSeenMessage(context: Context, sender: String, rawBody: String): Boolean {
            val fingerprint = PiiSanitizer.computeHash("${sender.trim().lowercase()}|${rawBody.trim().lowercase()}")
            if (seenFingerprintsSet.contains(fingerprint)) return true
            val sp = context.getSharedPreferences("seen_fingerprints_prefs", Context.MODE_PRIVATE)
            val storedSet = sp.getStringSet("seen_hashes", null)
            if (storedSet != null && storedSet.contains(fingerprint)) {
                seenFingerprintsSet.add(fingerprint)
                return true
            }
            return false
        }

        fun markMessageSeen(context: Context, sender: String, rawBody: String) {
            val fingerprint = PiiSanitizer.computeHash("${sender.trim().lowercase()}|${rawBody.trim().lowercase()}")
            seenFingerprintsSet.add(fingerprint)
            if (seenFingerprintsSet.size > 300) {
                seenFingerprintsSet.clear()
            }
            try {
                val sp = context.getSharedPreferences("seen_fingerprints_prefs", Context.MODE_PRIVATE)
                val current = (sp.getStringSet("seen_hashes", null) ?: emptySet()).toMutableSet()
                current.add(fingerprint)
                if (current.size > 300) {
                    val trimmed = current.toList().takeLast(200).toSet()
                    sp.edit().putStringSet("seen_hashes", trimmed).apply()
                } else {
                    sp.edit().putStringSet("seen_hashes", current).apply()
                }
            } catch (_: Exception) {}
        }
    }
}
