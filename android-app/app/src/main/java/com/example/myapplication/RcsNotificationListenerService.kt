package com.example.myapplication

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.myapplication.ui.screens.plainLanguageReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class RcsNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "NotificationListener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.d(TAG, "NotificationListener disconnected, requesting rebind...")
        requestRebind(ComponentName(this, RcsNotificationListenerService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkgName = sbn.packageName ?: return
        val appContext = applicationContext
        if (pkgName == appContext.packageName) return // Ignore own notifications

        val lowerPkg = pkgName.lowercase()
        val isTargetMessagingApp = lowerPkg.contains("messaging") ||
                lowerPkg.contains("mms") ||
                lowerPkg.contains("sms") ||
                lowerPkg.contains("whatsapp") ||
                lowerPkg.contains("telegram") ||
                lowerPkg.contains("signal") ||
                lowerPkg.contains("coloros") ||
                lowerPkg.contains("oppo") ||
                lowerPkg.contains("samsung")

        val notification = sbn.notification ?: return
        if (!isTargetMessagingApp && !notification.extras.containsKey(Notification.EXTRA_MESSAGES)) {
            return
        }

        // Offload all heavy Bundle parsing, PII sanitization, and DB writes off main thread to Dispatchers.IO
        serviceScope.launch(Dispatchers.IO) {
            try {
                ThreatRepository.init(appContext)

                if (!ThreatRepository.masterProtectionOn || !ThreatRepository.smsShieldOn) {
                    return@launch
                }

                if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
                    return@launch // Skip group summary containers
                }

                val extras = notification.extras ?: return@launch

                var sender = ""
                var rawBody = ""

                val titleCharSeq = extras.getCharSequence(NotificationCompat.EXTRA_TITLE)
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)
                    ?: extras.getCharSequence("android.title")

                val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
                if (messagingStyle != null) {
                    val latestMsg = messagingStyle.messages.lastOrNull()
                    if (latestMsg != null) {
                        rawBody = latestMsg.text?.toString()?.trim().orEmpty()
                        sender = latestMsg.person?.name?.toString()?.trim()
                            ?: latestMsg.sender?.toString()?.trim()
                            ?: messagingStyle.conversationTitle?.toString()?.trim()
                            ?: titleCharSeq?.toString()?.trim().orEmpty()
                    }
                }

                if (rawBody.isBlank()) {
                    val textCharSeq = extras.getCharSequence(NotificationCompat.EXTRA_TEXT)
                        ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                        ?: extras.getCharSequence("android.text")
                    val bigTextCharSeq = extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)
                        ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                        ?: extras.getCharSequence("android.bigText")

                    sender = titleCharSeq?.toString()?.trim() ?: "Unknown"
                    rawBody = (bigTextCharSeq ?: textCharSeq)?.toString()?.trim().orEmpty()
                }

                if (sender.isBlank() || sender.equals(pkgName, ignoreCase = true)) {
                    sender = titleCharSeq?.toString()?.trim().takeIf { !it.isNullOrBlank() } ?: when {
                        pkgName.contains("messaging", ignoreCase = true) -> "RCS Sender"
                        pkgName.contains("whatsapp", ignoreCase = true) -> "Message Sender"
                        else -> "Messaging App"
                    }
                }

                if (rawBody.isBlank()) return@launch

                val sp = appContext.getSharedPreferences("deceptiguard_prefs", Context.MODE_PRIVATE)
                val isWhatsApp = pkgName.contains("whatsapp", ignoreCase = true)
                val whatsappReadingOn = sp.getBoolean("whatsapp_reading_on", true)
                val smsReadingOn = sp.getBoolean("sms_reading_on", true)

                if (isWhatsApp && !whatsappReadingOn) {
                    Log.d(TAG, "Skipped: WhatsApp message reading toggle is OFF")
                    return@launch
                }
                if (!isWhatsApp && !smsReadingOn) {
                    Log.d(TAG, "Skipped: SMS/RCS message reading toggle is OFF")
                    return@launch
                }

                val lowerBody = rawBody.lowercase()
                if (lowerBody == "checking for new messages" ||
                    (lowerBody.endsWith("new messages") && lowerBody.length < 25)
                ) {
                    return@launch
                }

                // Deduplicate & block repeated duplicate messages against seen/blocked history
                if (SmsReceiver.isDuplicateSeenMessage(appContext, sender, rawBody)) {
                    Log.d(TAG, "Skipping notification: fingerprint matches seen/blocked history")
                    return@launch
                }
                SmsReceiver.markMessageSeen(appContext, sender, rawBody)

                val modality = "SMS"
                val sanitized = PiiSanitizer.sanitize(rawBody)
                val maskedSender = PiiSanitizer.maskSender(sender)
                val titleWithSender = if (sanitized.isNotBlank()) "\"$sanitized\" \u200B[$maskedSender]" else "SMS from $maskedSender"

                if (ThreatRepository.isWhitelisted(sender, sanitized)) {
                    Log.d(TAG, "Notification is whitelisted.")
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = titleWithSender,
                        modality = modality,
                        score = 0,
                        severity = "SAFE (Whitelisted)",
                        reasons = listOf("Verified Safe by User (Trusted Sender / Whitelisted)"),
                        sourceType = "AUTO",
                        sender = sender,
                        triggerOverlay = false
                    )
                    return@launch
                }

                ThreatRepository.incrementSmsIntercepted(appContext)
                updateBackgroundShieldNotification(appContext)
                Log.d(TAG, "Analyzing RCS/Chat notification ($modality)...")
                val result = ThreatAnalyzer.analyze(sender, sanitized)
                Log.d(TAG, "Analysis result for $modality: score=${result.score}, severity=${result.severity}")

                ThreatRepository.recordAnalysis(
                    sanitizedTitle = titleWithSender,
                    modality = modality,
                    score = result.score,
                    severity = result.severity,
                    reasons = result.reasons,
                    sourceType = "MANUAL",
                    sender = sender,
                    triggerOverlay = true
                )

                if (result.score >= ALERT_THRESHOLD) {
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
            } catch (e: Exception) {
                Log.e(TAG, "Notification processing failed: ${e.message}", e)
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
            return
        }
        recentNotifyMap[eventId] = now

        val channelId = "deceptiguard_threats"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "DeceptiGuard Threat Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Real-time AI threat warnings for incoming messages"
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
        private const val TAG = "DeceptiGuardRcs"
        const val ALERT_THRESHOLD = 50
        private const val DEDUP_WINDOW_MS = 2000L
        private const val DEDUP_CLEANUP_MS = 60000L

        private val recentNotifications = ConcurrentHashMap<String, Long>()
        private val recentNotifyMap = ConcurrentHashMap<Int, Long>()

        fun checkNotificationAccessGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: ""
            return enabledListeners.contains(context.packageName)
        }

        fun openNotificationListenerSettings(context: Context) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }
}
