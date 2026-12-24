package com.example.myapplication

import android.content.Context
import android.util.Log

interface ThreatAnalyzerInterface {
    suspend fun analyze(sender: String, text: String): ThreatAnalyzer.Analysis
}

interface ThreatSaverInterface {
    suspend fun recordAnalysis(
        sanitizedTitle: String,
        modality: String,
        score: Int,
        severity: String,
        reasons: List<String>,
        sourceType: String,
        sender: String,
        triggerOverlay: Boolean = false,
        triggerInAppAlert: Boolean = false
    ): Int

    fun isWhitelisted(sender: String, text: String): Boolean
    fun incrementInterceptedCount(context: Context)
}

interface ThreatNotifierInterface {
    fun showNotification(
        context: Context,
        maskedSender: String,
        severity: String,
        score: Int,
        reason: String,
        eventId: Int
    )
}

private fun safeLogE(tag: String, message: String) {
    try {
        Log.e(tag, message)
    } catch (_: Throwable) {}
}

class MessageProcessor(
    private val deduplicator: MessageDeduplicator = MessageDeduplicator.shared,
    private val analyzer: ThreatAnalyzerInterface = DefaultThreatAnalyzer,
    private val saver: ThreatSaverInterface = DefaultThreatSaver,
    private val notifier: ThreatNotifierInterface = DefaultThreatNotifier
) {
    suspend fun processMessage(
        context: Context,
        receiverId: String,
        sender: String,
        rawBody: String,
        modality: String = "SMS",
        sourceType: String = "AUTO",
        triggerInAppAlert: Boolean = false
    ): MessageProcessingResult {
        val fingerprint = deduplicator.computeBodyFingerprint(rawBody)

        val claimResult = deduplicator.acquireOrAwaitClaim(fingerprint, receiverId, timeoutMs = 2000L)
        if (claimResult != ClaimResult.CLAIMED) {
            return MessageProcessingResult.SkippedDuplicate
        }

        try {
            // Count each message once, outside the retry loop
            saver.incrementInterceptedCount(context)

            val sanitized = PiiSanitizer.sanitize(rawBody)
            val maskedSender = PiiSanitizer.maskSender(sender)
            val titleWithSender = if (sanitized.isNotBlank()) "\"$sanitized\" \u200B[$maskedSender]" else "SMS from $maskedSender"

            val retryResult = deduplicator.executeWithRetry(maxAttempts = 3, initialDelayMs = 100L) {
                if (saver.isWhitelisted(sender, sanitized)) {
                    val eventId = saver.recordAnalysis(
                        sanitizedTitle = titleWithSender,
                        modality = modality,
                        score = 0,
                        severity = "SAFE (Whitelisted)",
                        reasons = listOf("Verified Safe by User (Trusted Sender / Whitelisted)"),
                        sourceType = sourceType,
                        sender = sender,
                        triggerOverlay = false,
                        triggerInAppAlert = false
                    )
                    ProcessedOutcome(score = 0, severity = "SAFE (Whitelisted)", reason = "Verified Safe by User", eventId = eventId)
                } else {
                    val analysis = analyzer.analyze(sender, sanitized)
                    val eventId = saver.recordAnalysis(
                        sanitizedTitle = titleWithSender,
                        modality = modality,
                        score = analysis.score,
                        severity = analysis.severity,
                        reasons = analysis.reasons,
                        sourceType = sourceType,
                        sender = sender,
                        triggerOverlay = true,
                        triggerInAppAlert = triggerInAppAlert
                    )
                    ProcessedOutcome(
                        score = analysis.score,
                        severity = analysis.severity,
                        reason = analysis.reasons.firstOrNull() ?: "Suspicious pattern detected",
                        eventId = eventId
                    )
                }
            }

            if (retryResult.isSuccess) {
                deduplicator.markProcessed(fingerprint)
                val outcome = retryResult.getOrThrow()
                if (outcome.score >= 50) {
                    notifier.showNotification(
                        context = context,
                        maskedSender = maskedSender,
                        severity = outcome.severity,
                        score = outcome.score,
                        reason = outcome.reason,
                        eventId = outcome.eventId
                    )
                }
                return MessageProcessingResult.Success(outcome)
            } else {
                // All 3 attempts failed: record NOT_CHECKED and show notification even if saving fallback fails
                var fallbackEventId = 1
                try {
                    fallbackEventId = saver.recordAnalysis(
                        sanitizedTitle = "New message not checked",
                        modality = modality,
                        score = -1,
                        severity = "NOT_CHECKED",
                        reasons = listOf("Analysis failed after retries"),
                        sourceType = sourceType,
                        sender = maskedSender,
                        triggerOverlay = false,
                        triggerInAppAlert = false
                    )
                } catch (e: Throwable) {
                    safeLogE("MessageProcessor", "Fallback save exception: ${e.javaClass.simpleName}")
                }

                notifier.showNotification(
                    context = context,
                    maskedSender = maskedSender,
                    severity = "NOT_CHECKED",
                    score = -1,
                    reason = "Analysis failed after retries",
                    eventId = fallbackEventId
                )
                return MessageProcessingResult.FailedNotChecked(fallbackEventId)
            }
        } catch (e: Throwable) {
            safeLogE("MessageProcessor", "Message processing exception: ${e.javaClass.simpleName}")
            return MessageProcessingResult.Error(e.javaClass.simpleName)
        } finally {
            deduplicator.releaseClaim(fingerprint, receiverId)
        }
    }

    data class ProcessedOutcome(
        val score: Int,
        val severity: String,
        val reason: String,
        val eventId: Int
    )

    sealed class MessageProcessingResult {
        data class Success(val outcome: ProcessedOutcome) : MessageProcessingResult()
        data class FailedNotChecked(val eventId: Int) : MessageProcessingResult()
        object SkippedDuplicate : MessageProcessingResult()
        data class Error(val exceptionType: String) : MessageProcessingResult()
    }

    object DefaultThreatAnalyzer : ThreatAnalyzerInterface {
        override suspend fun analyze(sender: String, text: String): ThreatAnalyzer.Analysis {
            return ThreatAnalyzer.analyze(sender, text)
        }
    }

    object DefaultThreatSaver : ThreatSaverInterface {
        override suspend fun recordAnalysis(
            sanitizedTitle: String,
            modality: String,
            score: Int,
            severity: String,
            reasons: List<String>,
            sourceType: String,
            sender: String,
            triggerOverlay: Boolean,
            triggerInAppAlert: Boolean
        ): Int {
            return ThreatRepository.recordAnalysis(
                sanitizedTitle = sanitizedTitle,
                modality = modality,
                score = score,
                severity = severity,
                reasons = reasons,
                sourceType = sourceType,
                sender = sender,
                triggerOverlay = triggerOverlay,
                triggerInAppAlert = triggerInAppAlert
            )
        }

        override fun isWhitelisted(sender: String, text: String): Boolean {
            return ThreatRepository.isWhitelisted(sender, text)
        }

        override fun incrementInterceptedCount(context: Context) {
            ThreatRepository.incrementSmsIntercepted(context)
        }
    }

    object DefaultThreatNotifier : ThreatNotifierInterface {
        override fun showNotification(
            context: Context,
            maskedSender: String,
            severity: String,
            score: Int,
            reason: String,
            eventId: Int
        ) {
            SmsReceiver.showThreatNotificationHelper(context, maskedSender, severity, score, reason, eventId)
        }
    }
}
