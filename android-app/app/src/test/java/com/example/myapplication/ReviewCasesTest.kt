package com.example.myapplication

import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewCasesTest {

    private fun score(text: String): Int =
        LocalHeuristics.analyze(PiiSanitizer.sanitize(text)).score

    @Test
    fun casesLeftOutOfTheAgentTests() {
        val scams = listOf(
            "\u0938\u0940\u092c\u0940\u0906\u0908 \u0928\u094b\u091f\u093f\u0938: \u0906\u092a\u0915\u0947 \u0916\u093f\u0932\u093e\u092b \u0921\u093f\u091c\u093f\u091f\u0932 \u0905\u0930\u0947\u0938\u094d\u091f \u0935\u093e\u0930\u0902\u091f \u091c\u093e\u0930\u0940 \u0939\u0941\u0906 \u0939\u0948\u0964 \u0924\u0941\u0930\u0902\u0924 \u0935\u0940\u0921\u093f\u092f\u094b \u0915\u0949\u0932 \u092a\u0930 \u0906\u090f\u0902 \u092f\u093e \u092a\u0941\u0932\u093f\u0938 \u0918\u0930 \u092a\u0939\u0941\u0902\u091a\u0947\u0917\u0940\u0964",
            "Police warning: Cyber crime case registered. Digital arrest in progress. Immediate Skype call par aao varna arrest honge.",
            "\u092c\u093f\u091c\u0932\u0940 \u0935\u093f\u092d\u093e\u0917: \u0906\u091c \u0930\u093e\u0924 9 \u092c\u091c\u0947 \u0906\u092a\u0915\u0940 \u092c\u093f\u091c\u0932\u0940 \u0932\u093e\u0907\u0928 \u0915\u093e\u091f \u0926\u0940 \u091c\u093e\u090f\u0917\u0940\u0964 \u092c\u093f\u0932 \u0924\u0941\u0930\u0902\u0924 \u091c\u092e\u093e \u0915\u0930\u0947\u0902 \u092f\u093e \u0905\u0927\u093f\u0915\u093e\u0930\u0940 \u0915\u094b 9876543210 \u092a\u0930 \u0915\u0949\u0932 \u0915\u0930\u0947\u0902\u0964",
            "Electricity Notice: Dear user aapka power supply aaj raat cut hoga. Immediately contact electricity officer at 9123456789."
        )
        val genuine = listOf(
            "Your insurance claim has been received.", "Official Paytm portal: Visit https://paytm.com for recharges and bill payments.",
            "Download PhonePe app from official site https://phonepe.com or app store."
        )

        val failures = mutableListOf<String>()
        scams.forEachIndexed { i, text ->
            val s = score(text)
            if (s < 60) failures += "scam ${i + 1} scored $s"
        }
        genuine.forEachIndexed { i, text ->
            val s = score(text)
            if (s >= 50) failures += "genuine ${i + 1} scored $s"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }
}
