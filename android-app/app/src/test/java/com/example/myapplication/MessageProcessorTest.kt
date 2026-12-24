package com.example.myapplication

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MessageProcessorTest {

    private lateinit var deduplicator: MessageDeduplicator
    private lateinit var fakeContext: Context

    @Before
    fun setUp() {
        deduplicator = MessageDeduplicator()
        fakeContext = FakeContext()
    }

    private class FakeContext : android.content.ContextWrapper(null)

    @Test
    fun testSharedProcessingPathOneMessageOneAlert() = runBlocking {
        val rawBody = "URGENT: Your bank account is suspended http://bit.ly/sbi-kyc"
        val fingerprint = deduplicator.computeBodyFingerprint(rawBody)

        var analysisCount = 0
        var notificationCount = 0
        var interceptedCount = 0

        val fakeAnalyzer = object : ThreatAnalyzerInterface {
            override suspend fun analyze(sender: String, text: String): ThreatAnalyzer.Analysis {
                analysisCount++
                return ThreatAnalyzer.Analysis(score = 90, severity = "CRITICAL", reasons = listOf("Phishing link"), offline = false)
            }
        }

        val fakeSaver = object : ThreatSaverInterface {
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
                return 101
            }

            override fun isWhitelisted(sender: String, text: String): Boolean = false

            override fun incrementInterceptedCount(context: Context) {
                interceptedCount++
            }
        }

        val fakeNotifier = object : ThreatNotifierInterface {
            override fun showNotification(
                context: Context,
                maskedSender: String,
                severity: String,
                score: Int,
                reason: String,
                eventId: Int
            ) {
                notificationCount++
            }
        }

        val processor = MessageProcessor(
            deduplicator = deduplicator,
            analyzer = fakeAnalyzer,
            saver = fakeSaver,
            notifier = fakeNotifier
        )

        val job1 = async {
            processor.processMessage(
                context = fakeContext,
                receiverId = "SmsReceiver",
                sender = "+919876543210",
                rawBody = rawBody,
                modality = "SMS",
                sourceType = "AUTO"
            )
        }

        val job2 = async {
            delay(10L) // Receiver 2 arrives 10ms later
            processor.processMessage(
                context = fakeContext,
                receiverId = "RcsListener",
                sender = "John Doe",
                rawBody = rawBody,
                modality = "SMS",
                sourceType = "AUTO"
            )
        }

        val res1 = job1.await()
        val res2 = job2.await()

        assertTrue(res1 is MessageProcessor.MessageProcessingResult.Success)
        assertEquals(MessageProcessor.MessageProcessingResult.SkippedDuplicate, res2)
        assertEquals(1, analysisCount)
        assertEquals(1, notificationCount)
        assertEquals(1, interceptedCount)
    }

    @Test
    fun testFailedSaveRetriesAndSucceeds() = runBlocking {
        val rawBody = "URGENT: Electricity disconnected call 9876543210"
        var saveAttempts = 0

        val fakeAnalyzer = object : ThreatAnalyzerInterface {
            override suspend fun analyze(sender: String, text: String): ThreatAnalyzer.Analysis {
                return ThreatAnalyzer.Analysis(score = 80, severity = "HIGH", reasons = listOf("Vishing cue"), offline = false)
            }
        }

        val fakeSaver = object : ThreatSaverInterface {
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
                saveAttempts++
                if (saveAttempts == 1) {
                    throw RuntimeException("Database write error on attempt 1")
                }
                return 102
            }

            override fun isWhitelisted(sender: String, text: String): Boolean = false
            override fun incrementInterceptedCount(context: Context) {}
        }

        val fakeNotifier = object : ThreatNotifierInterface {
            override fun showNotification(context: Context, maskedSender: String, severity: String, score: Int, reason: String, eventId: Int) {}
        }

        val processor = MessageProcessor(
            deduplicator = deduplicator,
            analyzer = fakeAnalyzer,
            saver = fakeSaver,
            notifier = fakeNotifier
        )

        val res = processor.processMessage(
            context = fakeContext,
            receiverId = "SmsReceiver",
            sender = "+919876543210",
            rawBody = rawBody
        )

        assertTrue(res is MessageProcessor.MessageProcessingResult.Success)
        assertEquals(2, saveAttempts)
    }

    @Test
    fun testAllFailuresGiveNotCheckedNotification() = runBlocking {
        val rawBody = "Test message for all failures"
        var notificationFired = false
        var notifiedSeverity = ""

        val fakeAnalyzer = object : ThreatAnalyzerInterface {
            override suspend fun analyze(sender: String, text: String): ThreatAnalyzer.Analysis {
                throw RuntimeException("Fatal analysis error")
            }
        }

        val fakeSaver = object : ThreatSaverInterface {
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
                throw RuntimeException("Database save error during fallback")
            }

            override fun isWhitelisted(sender: String, text: String): Boolean = false
            override fun incrementInterceptedCount(context: Context) {}
        }

        val fakeNotifier = object : ThreatNotifierInterface {
            override fun showNotification(
                context: Context,
                maskedSender: String,
                severity: String,
                score: Int,
                reason: String,
                eventId: Int
            ) {
                notificationFired = true
                notifiedSeverity = severity
            }
        }

        val processor = MessageProcessor(
            deduplicator = deduplicator,
            analyzer = fakeAnalyzer,
            saver = fakeSaver,
            notifier = fakeNotifier
        )

        val res = processor.processMessage(
            context = fakeContext,
            receiverId = "SmsReceiver",
            sender = "+919876543210",
            rawBody = rawBody
        )

        assertTrue(res is MessageProcessor.MessageProcessingResult.FailedNotChecked)
        assertTrue(notificationFired)
        assertEquals("NOT_CHECKED", notifiedSeverity)
    }
}
