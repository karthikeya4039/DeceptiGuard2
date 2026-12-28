package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Task6JvmTest {

    // 1. PiiSanitizer Redaction Tests
    @Test
    fun testPiiSanitizerRedaction() {
        val rawText = "Call +919876543210 or send OTP 482910 to john.doe@okaxis. Also PAN ABCDE1234F and Aadhaar 1234 5678 9012 at http://sbi-kyc.xyz/update"
        val sanitized = PiiSanitizer.sanitize(rawText)

        println("Sanitized Output: $sanitized")

        // Verify URLs are preserved
        assertTrue("URL must be preserved for scanning", sanitized.contains("http://sbi-kyc.xyz/update"))

        // Verify PII redactions
        assertTrue("Phone number must be redacted", sanitized.contains("[REDACTED_PHONE]"))
        assertTrue("OTP must be redacted", sanitized.contains("[REDACTED_OTP]"))
        assertTrue("UPI ID must be redacted", sanitized.contains("[REDACTED_UPI]"))
        assertTrue("PAN must be redacted", sanitized.contains("[REDACTED_PAN]"))
        assertTrue("Aadhaar ID must be redacted", sanitized.contains("[REDACTED_ID]"))

        // Verify sender masking
        val maskedPhoneSender = PiiSanitizer.maskSender("+919876543210")
        assertEquals("+XXXXXXXXXX10", maskedPhoneSender)

        val alphaSender = PiiSanitizer.maskSender("VK-SBIALERT")
        assertEquals("VK-SBIALERT", alphaSender)
    }

    // 2. Whitelisting Tests
    @Test
    fun testWhitelistingOfSendersAndMessages() {
        val trustedSender = "VK-TRUSTED"
        val title = "Official Bank Update"

        assertFalse("Initially not whitelisted", ThreatRepository.isWhitelisted(trustedSender, title))

        val fakeEvent = com.example.myapplication.domain.ThreatEvent(
            id = 999,
            contentHash = PiiSanitizer.computeHash(title),
            title = title,
            modality = "SMS",
            score = 85,
            severity = "HIGH",
            reasons = listOf("Phishing link"),
            time = "10:00",
            sourceType = "AUTO",
            sender = trustedSender
        )

        ThreatRepository.reportFalsePositive(fakeEvent)

        assertTrue("Sender/hash must be whitelisted after reporting false positive", ThreatRepository.isWhitelisted(trustedSender, title))
    }

    // 3. UPI Link Parsing and Scoring in ExtraRules
    @Test
    fun testUpiParsingAndScoringInExtraRules() {
        val collectText = "upi://collect?pa=scammer@okaxis&am=5000".lowercase()
        val collectHits = ExtraRules.check(collectText)
        assertTrue("UPI collect request must score +65", collectHits.any { it.points == 65 && it.reason.contains("collect request") })

        val missingPaText = "upi://pay?pn=PrizeWinner&am=1000".lowercase()
        val missingPaHits = ExtraRules.check(missingPaText)
        assertTrue("Missing payee ID must score +60", missingPaHits.any { it.points == 60 && it.reason.contains("no payee ID") })

        val lureText = "upi://pay?pa=store@okaxis&tn=Cashback%20Reward&am=500".lowercase()
        val lureHits = ExtraRules.check(lureText)
        assertTrue("Disguised UPI refund/reward must score +55", lureHits.any { it.points == 55 && it.reason.contains("refund or reward") })

        val refundText = "upi://pay?pa=store@okaxis&tn=your%20refund&am=500".lowercase()
        val refundHits = ExtraRules.check(refundText)
        assertTrue("Decoded refund parameter must score +55", refundHits.any { it.points == 55 && it.reason.contains("refund or reward") })

        val malformedText = "upi://pay?pa=store@okaxis&tn=your%20refund%ZZ&am=500".lowercase()
        val malformedHits = ExtraRules.check(malformedText)
        assertTrue("Malformed % sequence must not crash and still detect refund", malformedHits.any { it.points == 55 && it.reason.contains("refund or reward") })

        val pinToReceiveText = "enter your upi pin to receive money into your bank account".lowercase()
        val pinHits = ExtraRules.check(pinToReceiveText)
        assertTrue("PIN to receive money must score +65", pinHits.any { it.points == 65 && it.reason.contains("UPI PIN to receive money") })

        val genuineUpiText = "upi://pay?pa=merchant@okaxis&pn=LocalStore&am=150".lowercase()
        val genuineHits = ExtraRules.check(genuineUpiText)
        assertTrue("Genuine UPI payment link should score 0 hits in ExtraRules", genuineHits.isEmpty())
    }

    // 4. MessageDeduplicator: Same receiverId claiming twice MUST fail the second time
    @Test
    fun testSameReceiverIdClaimingTwiceFailsSecondTime() {
        val deduplicator = MessageDeduplicator()
        val fingerprint = deduplicator.computeBodyFingerprint("URGENT: Click http://bit.ly/kyc-update")

        val firstClaim = deduplicator.tryClaim(fingerprint, "SmsReceiver")
        val secondClaim = deduplicator.tryClaim(fingerprint, "SmsReceiver")

        assertTrue("First claim by SmsReceiver must succeed", firstClaim)
        assertFalse("Second claim by the SAME SmsReceiver must fail", secondClaim)
    }
}
