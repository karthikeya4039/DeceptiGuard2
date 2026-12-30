package com.example.myapplication

import java.security.MessageDigest

/**
 * On-device PII redaction.
 *
 * Key rule: URLs are PROTECTED before redaction and restored afterwards, so the
 * backend / local engine can still inspect the real link (e.g. sbi-kyc-2024.xyz).
 */
object PiiSanitizer {
    private val URL_REGEX = Regex(
        "(?i)(?:https?://[^\\s<>\"']+|" +
            "(?<![@\\w.-])(?:[a-z0-9-]+\\.)+" +
            "(?:com|in|org|net|xyz|top|click|ly|sbi|gov|co|info|live|shop|buzz|tk|ml|ga|cf|gq|online|site|link|me|app|icu|vip)" +
            "(?![a-z0-9-])(?:/[^\\s<>\"']*)?)"
    )
    private val UPI_REGEX = Regex("[a-zA-Z0-9._-]+@[a-zA-Z][a-zA-Z0-9-]*(?:\\.[a-zA-Z]{2,})*")
    private val PHONE_REGEX = Regex("(?:\\+91[-\\s]?|0)?[6-9]\\d{9}\\b")
    private val PAN_REGEX = Regex("\\b[A-Z]{5}\\d{4}[A-Z]\\b")
    private val ID_REGEX = Regex("\\b\\d{4}\\s\\d{4}\\s\\d{4}\\b")
    private val ACCOUNT_REGEX = Regex("\\b\\d{9,18}\\b")
    private val OTP_DIGITS = Regex("\\b\\d{4,8}\\b")
    private val OTP_CONTEXT = Regex(
        "(?i)\\b(?:otp|one[- ]time|one[- ]time[- ]password|passcode|password|verification|cvv|pin|code)\\b|ओटीपी|ओ\\.टी\\.पी|पिन|पासवर्ड|कोड"
    )

    fun sanitize(rawText: String): String {
        // 1) hide URLs behind placeholders so the digit/UPI regexes cannot corrupt them
        val originals = mutableListOf<String>()
        var cleaned = URL_REGEX.replace(rawText) { m ->
            originals.add(m.value)
            "\u27E6U${originals.size - 1}\u27E7"
        }

        // 2) redact personal data
        cleaned = UPI_REGEX.replace(cleaned, "[REDACTED_UPI]")
        cleaned = PHONE_REGEX.replace(cleaned, "[REDACTED_PHONE]")
        cleaned = PAN_REGEX.replace(cleaned, "[REDACTED_PAN]")
        cleaned = ID_REGEX.replace(cleaned, "[REDACTED_ID]")
        cleaned = ACCOUNT_REGEX.replace(cleaned, "[REDACTED_ACCOUNT]")
        // only treat short numbers as OTPs when the message talks about OTP / codes / PINs
        if (OTP_CONTEXT.containsMatchIn(cleaned)) {
            cleaned = OTP_DIGITS.replace(cleaned, "[REDACTED_OTP]")
        }

        // 3) put the real URLs back
        originals.forEachIndexed { i, url ->
            cleaned = cleaned.replace("\u27E6U$i\u27E7", url)
        }
        return cleaned
    }

    /** Links found in raw text, trailing punctuation removed. */
    fun extractUrls(rawText: String): List<String> =
        URL_REGEX.findAll(rawText)
            .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', '"', '\'') }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

    /**
     * Phone-number senders are masked (+XXXXXXXXXX98). Alphanumeric sender IDs such as
     * VK-SBIALERT are not personal data and are kept because they are a scam signal.
     */
    fun maskSender(sender: String): String {
        val s = sender.trim()
        val totalDigits = s.count { it.isDigit() }
        if (totalDigits < 7) return s
        var seen = 0
        return buildString {
            for (c in s) {
                if (c.isDigit()) {
                    seen++
                    append(if (seen > totalDigits - 2) c else 'X')
                } else append(c)
            }
        }
    }

    fun computeHash(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.trim().lowercase().toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun detectTelemetryCounts(text: String): Map<String, Int> {
        val lower = text.lowercase()
        val urls = URL_REGEX.findAll(lower).count()
        val phones = PHONE_REGEX.findAll(text).count()
        val otps = if (OTP_CONTEXT.containsMatchIn(text)) OTP_DIGITS.findAll(text).count() else 0
        val urgencyWords = listOf("urgent", "kyc", "blocked", "suspended", "disconnected", "claim", "won", "verify")
            .count { lower.contains(it) }
        return mapOf(
            "urls" to urls,
            "phones" to phones,
            "otps" to otps,
            "urgency" to urgencyWords
        )
    }
}
