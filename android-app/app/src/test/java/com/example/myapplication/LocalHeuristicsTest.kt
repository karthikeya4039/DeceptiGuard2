package com.example.myapplication

import org.junit.Assert.assertTrue
import org.junit.Test

class LocalHeuristicsTest {

    private fun analyze(text: String): LocalHeuristics.Result {
        val sanitized = PiiSanitizer.sanitize(text)
        return LocalHeuristics.analyze(sanitized)
    }

    private fun score(text: String): Int = analyze(text).score

    private fun printScore(label: String, text: String) {
        val result = analyze(text)
        println("$label score: ${result.score}, severity: ${result.severity}")
    }

    // Original tests from HEAD
    @Test fun ordinaryMessagesStaySafe() {
        printScore("Original safe 1", "Hi mom, I will be home by 8")
        printScore("Original safe 2", "Your OTP for login is 482910. Do not share with anyone.")
        printScore("Original safe 3", "upi://pay?pa=store@okaxis&pn=Local%20Store&am=125")
        assertTrue(score("Hi mom, I will be home by 8") < 50)
        assertTrue(score("Your OTP for login is 482910. Do not share with anyone.") < 50)
        assertTrue(score("upi://pay?pa=store@okaxis&pn=Local%20Store&am=125") < 50)
    }

    @Test fun commonScamsAreFlagged() {
        printScore("Original scam 1", "URGENT: your KYC is blocked, verify at http://bit.ly/x and share OTP")
        printScore("Original scam 2", "Install AnyDesk so we can reverse the charge")
        printScore("Original scam 3", "upi://collect?pa=refund@unknown")
        printScore("Original scam 4", "Enter your UPI PIN to receive money")
        printScore("Original scam 5", "Download http://example.com/bank.apk")
        assertTrue(score("URGENT: your KYC is blocked, verify at http://bit.ly/x and share OTP") >= 50)
        assertTrue(score("Install AnyDesk so we can reverse the charge") >= 50)
        assertTrue(score("upi://collect?pa=refund@unknown") >= 50)
        assertTrue(score("Enter your UPI PIN to receive money") >= 50)
        assertTrue(score("Download http://example.com/bank.apk") >= 50)
    }

    // 1. Digital Arrest Scams vs Safe
    @Test
    fun testDigitalArrestScams() {
        val scam1 = "CBI ALERT: Digital arrest warrant issued for cyber crime. Stay on video call or police will arrive. Call 9876543210."
        val scam2 = "ED Cyber Cell: Your parcel contained illegal drugs. Virtual court hearing starting. Pay fine rs 50000 immediately."
        val scam3 = "Police Department: You are under digital arrest for money laundering. Do not disconnect Skype call. Contact 9123456789."
        val scam4 = "ED issued a warrant. Pay the fine by video call."

        val res1 = analyze(scam1)
        val res2 = analyze(scam2)
        val res3 = analyze(scam3)
        val res4 = analyze(scam4)

        println("Digital Arrest Scam 1 score: ${res1.score}, severity: ${res1.severity}")
        println("Digital Arrest Scam 2 score: ${res2.score}, severity: ${res2.severity}")
        println("Digital Arrest Scam 3 score: ${res3.score}, severity: ${res3.severity}")
        println("Digital Arrest Scam 4 score: ${res4.score}, severity: ${res4.severity}")

        assertTrue("Scam 1 should be flagged", res1.score >= 50)
        assertTrue("Scam 2 should be flagged", res2.score >= 50)
        assertTrue("Scam 3 should be flagged", res3.score >= 50)
        assertTrue("Standalone ED authority should be flagged", res4.score >= 50)

        val safe1 = "Delhi Police awareness: Beware of fake digital arrest calls by scammers impersonating CBI or police. Report to 1930."
        val safe2 = "Your courier package #84920 has been dispatched. Track status on official site."
        val safe3 = "CBI Officer exam admit card available for download on official ssc.gov.in portal."

        val safeRes1 = analyze(safe1)
        val safeRes2 = analyze(safe2)
        val safeRes3 = analyze(safe3)

        println("Digital Arrest Safe 1 score: ${safeRes1.score}, severity: ${safeRes1.severity}")
        println("Digital Arrest Safe 2 score: ${safeRes2.score}, severity: ${safeRes2.severity}")
        println("Digital Arrest Safe 3 score: ${safeRes3.score}, severity: ${safeRes3.severity}")

        assertTrue("Safe 1 should stay safe", safeRes1.score < 50)
        assertTrue("Safe 2 should stay safe", safeRes2.score < 50)
        assertTrue("Safe 3 should stay safe", safeRes3.score < 50)
    }

    // 2. Electricity Disconnection Scams vs Safe
    @Test
    fun testElectricityCutScams() {
        val scam1 = "Electricity Alert: Dear customer your power line will be disconnected tonight at 9:30 PM due to unpaid bill. Call 9876543210."
        val scam2 = "MSEB Notice: Electricity supply cutting tonight. Pay bill immediately or contact electricity officer at http://bit.ly/eb-bill"
        val scam3 = "BESCOM Update: Power disconnection order issued. Download bill app at http://bescom-update.xyz to avoid blackout."

        val res1 = analyze(scam1)
        val res2 = analyze(scam2)
        val res3 = analyze(scam3)

        println("Electricity Scam 1 score: ${res1.score}, severity: ${res1.severity}")
        println("Electricity Scam 2 score: ${res2.score}, severity: ${res2.severity}")
        println("Electricity Scam 3 score: ${res3.score}, severity: ${res3.severity}")

        assertTrue("Electricity Scam 1 should be flagged", res1.score >= 50)
        assertTrue("Electricity Scam 2 should be flagged", res2.score >= 50)
        assertTrue("Electricity Scam 3 should be flagged", res3.score >= 50)

        val safe1 = "Your electricity bill for account 49201 is Rs 850. Due date is 25th Nov. Pay via official portal."
        val safe2 = "Scheduled power outage for maintenance in Sector 4 tomorrow from 10 AM to 2 PM. Inconvenience regretted."
        val safe3 = "TNEB Notice: Your monthly bill receipt #94820 generated. Thank you for timely payment."

        val safeRes1 = analyze(safe1)
        val safeRes2 = analyze(safe2)
        val safeRes3 = analyze(safe3)

        println("Electricity Safe 1 score: ${safeRes1.score}, severity: ${safeRes1.severity}")
        println("Electricity Safe 2 score: ${safeRes2.score}, severity: ${safeRes2.severity}")
        println("Electricity Safe 3 score: ${safeRes3.score}, severity: ${safeRes3.severity}")

        assertTrue("Electricity Safe 1 should stay safe", safeRes1.score < 50)
        assertTrue("Electricity Safe 2 should stay safe", safeRes2.score < 50)
        assertTrue("Electricity Safe 3 should stay safe", safeRes3.score < 50)
    }

    // 3. Multilingual OTP Theft Scams vs Safe
    @Test
    fun testMultilingualOtpScams() {
        val scam1 = "Dear user your account blocked ho gaya hai. Immediate verify karne ke liye OTP 492010 share karein."
        val scam2 = "प्रिय ग्राहक आपका एसबीआई खाता सस्पेंड हो गया है। एक्टिव करने के लिए ओटीपी 583920 मैसेज में भेजें।"
        val scam3 = "Bank notice: OTP 948201 आया है अधिकारी को बताओ वरना अकाउंट सस्पेंड हो जाएगा।"

        val res1 = analyze(scam1)
        val res2 = analyze(scam2)
        val res3 = analyze(scam3)

        println("Multilingual OTP Scam 1 score: ${res1.score}, severity: ${res1.severity}")
        println("Multilingual OTP Scam 2 score: ${res2.score}, severity: ${res2.severity}")
        println("Multilingual OTP Scam 3 score: ${res3.score}, severity: ${res3.severity}")

        assertTrue("Multilingual OTP Scam 1 should be flagged", res1.score >= 50)
        assertTrue("Multilingual OTP Scam 2 should be flagged", res2.score >= 50)
        assertTrue("Multilingual OTP Scam 3 should be flagged", res3.score >= 50)

        val safe1 = "Your OTP for login is 482910. Do not share this OTP with anyone, including bank staff."
        val safe2 = "आपका लॉगिन ओटीपी 593021 है। इसे किसी के साथ शेयर न करें। बैंक कभी ओटीपी नहीं मांगता।"
        val safe3 = "Never share your OTP or PIN with anyone. HDFC Bank safety tip."

        val safeRes1 = analyze(safe1)
        val safeRes2 = analyze(safe2)
        val safeRes3 = analyze(safe3)

        println("Multilingual OTP Safe 1 score: ${safeRes1.score}, severity: ${safeRes1.severity}")
        println("Multilingual OTP Safe 2 score: ${safeRes2.score}, severity: ${safeRes2.severity}")
        println("Multilingual OTP Safe 3 score: ${safeRes3.score}, severity: ${safeRes3.severity}")

        assertTrue("Multilingual OTP Safe 1 should stay safe", safeRes1.score < 50)
        assertTrue("Multilingual OTP Safe 2 should stay safe", safeRes2.score < 50)
        assertTrue("Multilingual OTP Safe 3 should stay safe", safeRes3.score < 50)
    }

    // 4. Lookalike Domains Scams vs Safe
    @Test
    fun testLookalikeDomainScams() {
        val scam1 = "PayPal Alert: Unauthorized login attempt. Verify your account at http://paypa1.com/login"
        val scam2 = "SBI Security: Update your PAN card details to avoid blocking at http://sb1.co.in/kyc"
        val scam3 = "Income Tax Refund: Rs 15,400 approved. Claim directly to bank at http://incometax-refund.xyz"

        val res1 = analyze(scam1)
        val res2 = analyze(scam2)
        val res3 = analyze(scam3)

        println("Lookalike Scam 1 score: ${res1.score}, severity: ${res1.severity}")
        println("Lookalike Scam 2 score: ${res2.score}, severity: ${res2.severity}")
        println("Lookalike Scam 3 score: ${res3.score}, severity: ${res3.severity}")

        assertTrue("Lookalike Scam 1 should be flagged", res1.score >= 50)
        assertTrue("Lookalike Scam 2 should be flagged", res2.score >= 50)
        assertTrue("Lookalike Scam 3 should be flagged", res3.score >= 50)

        val safe1 = "Welcome to SBI NetBanking. Visit https://onlinesbi.sbi for secure banking."
        val safe2 = "File your income tax return online at official portal https://incometax.gov.in"
        val safe3 = "Download genuine HDFC MobileBanking app from official store or https://www.hdfcbank.com"

        val safeRes1 = analyze(safe1)
        val safeRes2 = analyze(safe2)
        val safeRes3 = analyze(safe3)

        println("Lookalike Safe 1 score: ${safeRes1.score}, severity: ${safeRes1.severity}")
        println("Lookalike Safe 2 score: ${safeRes2.score}, severity: ${safeRes2.severity}")
        println("Lookalike Safe 3 score: ${safeRes3.score}, severity: ${safeRes3.severity}")

        assertTrue("Lookalike Safe 1 should stay safe", safeRes1.score < 50)
        assertTrue("Lookalike Safe 2 should stay safe", safeRes2.score < 50)
        assertTrue("Lookalike Safe 3 should stay safe", safeRes3.score < 50)
    }

    // 5. Additional Specific Tests for "blocked", "received", "know", "called", customs parcel scam, do not share, rbi.org.in, delivery OTP
    @Test
    fun testAdditionalWordsAndEdgeCases() {
        val safeBlockedKnow = "I received your message about the meeting and let me know when you arrive."
        val safeCalledBlocked = "He called me yesterday to ask if the road was blocked."
        val safeWholeWordTerms = "I received the update, know the parcel was blocked, and called support about an arrest in a movie."
        val customsParcelScam = "Customs Alert: Your parcel #94820 is held at customs due to unpaid fee. Clear charges at http://customs-clearance.xyz"

        val resSafe1 = analyze(safeBlockedKnow)
        val resSafe2 = analyze(safeCalledBlocked)
        val resSafe3 = analyze(safeWholeWordTerms)
        val resScamCustoms = analyze(customsParcelScam)

        println("Safe 'received/know' score: ${resSafe1.score}, severity: ${resSafe1.severity}")
        println("Safe 'called/blocked' score: ${resSafe2.score}, severity: ${resSafe2.severity}")
        println("Safe whole-word terms score: ${resSafe3.score}, severity: ${resSafe3.severity}")
        println("Customs Parcel Scam score: ${resScamCustoms.score}, severity: ${resScamCustoms.severity}")

        assertTrue("Safe 'received/know' should stay safe", resSafe1.score < 50)
        assertTrue("Safe 'called/blocked' should stay safe", resSafe2.score < 50)
        assertTrue("Safe whole-word terms should stay safe", resSafe3.score < 50)
        assertTrue("Customs Parcel Scam should be flagged", resScamCustoms.score >= 50)

        // Mandatory edge cases
        val scamWithDoNotShare = "Dear customer your account blocked. Send OTP 492010 to 9876543210. Do not share OTP with others."
        val officialRbi = "Check official RBI guidelines at https://rbi.org.in for financial safety."
        val deliveryOtp = "Your delivery OTP for Amazon order #49201 is 5839. Share with delivery agent. Do not share with anyone else."

        val resDoNotShare = analyze(scamWithDoNotShare)
        val resRbi = analyze(officialRbi)
        val resDeliveryOtp = analyze(deliveryOtp)

        println("Scam with 'do not share' score: ${resDoNotShare.score}, severity: ${resDoNotShare.severity}")
        println("Official rbi.org.in score: ${resRbi.score}, severity: ${resRbi.severity}")
        println("Genuine delivery OTP score: ${resDeliveryOtp.score}, severity: ${resDeliveryOtp.severity}")

        assertTrue("Scam with 'do not share' should still be flagged", resDoNotShare.score >= 50)
        assertTrue("Official RBI domain should stay safe", resRbi.score < 50)
        assertTrue("Genuine delivery OTP should stay safe", resDeliveryOtp.score < 50)
    }
}
