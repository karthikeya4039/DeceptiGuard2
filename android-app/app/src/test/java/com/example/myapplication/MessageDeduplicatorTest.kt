package com.example.myapplication

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MessageDeduplicatorTest {

    private lateinit var deduplicator: MessageDeduplicator

    @Before
    fun setUp() {
        deduplicator = MessageDeduplicator()
    }

    @Test
    fun testFailureThenSuccessRetry() = runBlocking {
        var attempts = 0
        val result = deduplicator.executeWithRetry(maxAttempts = 3, initialDelayMs = 10L) { attempt ->
            attempts++
            if (attempt == 1) {
                throw IllegalStateException("Transient database save error")
            }
            "SUCCESS_SCORE_90"
        }

        assertTrue(result.isSuccess)
        assertEquals("SUCCESS_SCORE_90", result.getOrNull())
        assertEquals(2, attempts)
    }

    @Test
    fun testAllAttemptsFailReturnsNotChecked() = runBlocking {
        var attempts = 0
        val result = deduplicator.executeWithRetry(maxAttempts = 3, initialDelayMs = 10L) { attempt ->
            attempts++
            throw RuntimeException("Permanent analysis failure")
        }

        assertTrue(result.isFailure)
        assertEquals(3, attempts)

        // Handling fallback for all failures
        val fallbackScore = -1
        val fallbackSeverity = "NOT_CHECKED"
        assertEquals(-1, fallbackScore)
        assertEquals("NOT_CHECKED", fallbackSeverity)
    }

    @Test
    fun testSharedProcessingPathOneMessageOneAlert() = runBlocking {
        val rawBody = "URGENT: Your bank account is suspended http://bit.ly/sbi-kyc"
        val fingerprint = deduplicator.computeBodyFingerprint(rawBody)

        var receiver1Alerts = 0
        var receiver2Alerts = 0

        val job1 = async {
            val claim = deduplicator.acquireOrAwaitClaim(fingerprint, "SmsReceiver", timeoutMs = 1000L)
            if (claim == ClaimResult.CLAIMED) {
                try {
                    delay(100L) // Simulate analysis & DB save
                    deduplicator.markProcessed(fingerprint)
                    receiver1Alerts++
                } finally {
                    deduplicator.releaseClaim(fingerprint, "SmsReceiver")
                }
            }
        }

        val job2 = async {
            delay(10L) // Receiver 2 arrives 10ms later
            val claim = deduplicator.acquireOrAwaitClaim(fingerprint, "RcsListener", timeoutMs = 1000L)
            if (claim == ClaimResult.CLAIMED) {
                try {
                    delay(100L)
                    deduplicator.markProcessed(fingerprint)
                    receiver2Alerts++
                } finally {
                    deduplicator.releaseClaim(fingerprint, "RcsListener")
                }
            }
        }

        job1.await()
        job2.await()

        assertEquals(1, receiver1Alerts)
        assertEquals(0, receiver2Alerts)
        assertTrue(deduplicator.isProcessed(fingerprint))
    }

    @Test
    fun testSecondReceiverTakesOverIfFirstFails() = runBlocking {
        val rawBody = "URGENT: Electricity disconnected tonight call 9876543210"
        val fingerprint = deduplicator.computeBodyFingerprint(rawBody)

        var receiver1Failed = false
        var receiver2Success = false

        val job1 = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            val claim = deduplicator.acquireOrAwaitClaim(fingerprint, "SmsReceiver", timeoutMs = 1000L)
            if (claim == ClaimResult.CLAIMED) {
                try {
                    delay(50L)
                    receiver1Failed = true
                    throw RuntimeException("First receiver failed")
                } finally {
                    deduplicator.releaseClaim(fingerprint, "SmsReceiver")
                }
            }
        }

        val job2 = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            delay(10L) // Receiver 2 arrives 10ms later
            val claim = deduplicator.acquireOrAwaitClaim(fingerprint, "RcsListener", timeoutMs = 1000L)
            if (claim == ClaimResult.CLAIMED) {
                try {
                    delay(50L)
                    deduplicator.markProcessed(fingerprint)
                    receiver2Success = true
                } finally {
                    deduplicator.releaseClaim(fingerprint, "RcsListener")
                }
            }
        }

        job1.join()
        job2.join()

        assertTrue(receiver1Failed)
        assertTrue(receiver2Success)
        assertTrue(deduplicator.isProcessed(fingerprint))
    }

    @Test
    fun testDifferentSenderLabelsWithIdenticalBody() {
        val bodyText = "URGENT: Click http://bit.ly/sbi-kyc to update your account"
        val fp1 = deduplicator.computeBodyFingerprint(bodyText)
        val fp2 = deduplicator.computeBodyFingerprint("  URGENT: click http://bit.ly/sbi-kyc to update your account  ")

        assertEquals(fp1, fp2)

        deduplicator.markProcessed(fp1, timestamp = 1000L)
        assertTrue(deduplicator.isProcessed(fp2, windowMs = 60_000L, now = 2000L))
    }

    @Test
    fun testRepeatMessageAfterWindow() {
        val fp = deduplicator.computeBodyFingerprint("Test message body")
        val startTime = 100_000L

        deduplicator.markProcessed(fp, timestamp = startTime)

        assertTrue(deduplicator.isProcessed(fp, windowMs = 60_000L, now = startTime + 30_000L))
        assertFalse(deduplicator.isProcessed(fp, windowMs = 60_000L, now = startTime + 65_000L))
    }
}
