package com.example.myapplication

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallGuardTest {

    @Test
    fun testEnglishCallScam() {
        val transcript = "CBI ALERT: Digital arrest warrant issued for cyber crime. Stay on video call or police will arrive. Call 9876543210."
        val assessment = VoiceCallGuard.inspectCall(
            incomingNumber = "+919876543210",
            callStateLabel = "ACTIVE / OFFHOOK",
            spokenOrNotesTranscript = transcript,
            isRecording = false
        )

        println("English Call Scam score: ${assessment.score}, severity: ${assessment.severity}")
        assertTrue("English call scam should score >= 50", assessment.score >= 50)
    }

    @Test
    fun testHindiCallScam() {
        val transcript = "प्रिय ग्राहक आपका एसबीआई खाता सस्पेंड हो गया है। एक्टिव करने के लिए ओटीपी 583920 मैसेज में भेजें।"
        val assessment = VoiceCallGuard.inspectCall(
            incomingNumber = "+919876543210",
            callStateLabel = "ACTIVE / OFFHOOK",
            spokenOrNotesTranscript = transcript,
            isRecording = false
        )

        println("Hindi Call Scam score: ${assessment.score}, severity: ${assessment.severity}")
        assertTrue("Hindi call scam should score >= 50", assessment.score >= 50)
    }

    @Test
    fun testSpinningTopStaySafe() {
        val transcript = "I went shopping for a spinning top"
        val assessment = VoiceCallGuard.inspectCall(
            incomingNumber = "+919876543210",
            callStateLabel = "ACTIVE / OFFHOOK",
            spokenOrNotesTranscript = transcript,
            isRecording = false
        )

        println("Spinning top score: ${assessment.score}, severity: ${assessment.severity}")
        assertTrue("Spinning top transcript should score < 50", assessment.score < 50)
    }

    @Test
    fun testOtpIsNotInSavedTitle() {
        val rawTranscript = "Caller asked for OTP 492010 to unblock bank account."
        val sanitizedNotes = PiiSanitizer.sanitize(rawTranscript)
        val maskedSender = PiiSanitizer.maskSender("+919876543210")
        val savedTitle = "Call ($maskedSender): $sanitizedNotes"

        println("Saved Title: $savedTitle")
        assertFalse("Raw OTP 492010 must not be present in saved title", savedTitle.contains("492010"))
        assertTrue("Redacted OTP placeholder must be in saved title", savedTitle.contains("[REDACTED_OTP]"))
    }
}
