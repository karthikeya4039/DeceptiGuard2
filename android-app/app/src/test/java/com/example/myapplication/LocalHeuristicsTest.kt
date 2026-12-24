package com.example.myapplication

import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHeuristicsTest {
    private fun score(text: String) = LocalHeuristics.analyze(PiiSanitizer.sanitize(text)).score

    @Test fun ordinaryMessagesStaySafe() {
        assertTrue(score("Hi mom, I will be home by 8") < 50)
        assertTrue(score("Your OTP for login is 482910. Do not share with anyone.") < 50)
        assertTrue(score("upi://pay?pa=store@okaxis&pn=Local%20Store&am=125") < 50)
    }

    @Test fun commonScamsAreFlagged() {
        assertTrue(score("URGENT: your KYC is blocked, verify at http://bit.ly/x and share OTP") >= 50)
        assertTrue(score("Install AnyDesk so we can reverse the charge") >= 50)
        assertTrue(score("upi://collect?pa=refund@unknown") >= 50)
        assertTrue(score("Enter your UPI PIN to receive money") >= 50)
        assertTrue(score("Download http://example.com/bank.apk") >= 50)
    }
}
