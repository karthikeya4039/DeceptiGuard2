package com.example.myapplication

/** On-device scam scoring: the only detector the app uses. */
object LocalHeuristics {
    data class Result(val score: Int, val severity: String, val reasons: List<String>)

    private val TRUSTED = listOf(
        "onlinesbi.sbi", "sbi.co.in", "hdfcbank.com", "icicibank.com", "axisbank.com",
        "npci.org.in", "github.com", "google.com", "amazon.in", "flipkart.com", "irctc.co.in"
    )
    private val SUSPICIOUS_TLDS = listOf(".xyz", ".top", ".click", ".tk", ".ml", ".ga", ".cf", ".gq", ".buzz", ".shop")
    private val SHORTENERS = listOf("bit.ly", "tinyurl.com", "t.co", "rb.gy", "is.gd", "cutt.ly")
    private val BRANDS = listOf(
        "sbi", "hdfc", "icici", "axis", "npci", "epfo", "irctc", "paytm",
        "gpay", "phonepe", "amazon", "flipkart", "indiapost"
    )
    private val URGENCY = listOf(
        "urgent", "immediately", "today", "now", "blocked", "suspended", "expire",
        "last date", "within 24 hours", "verify now"
    )
    private val ACCOUNT = listOf("kyc", "pan update", "bank account", "account blocked", "account suspended")
    private val DELIVERY = listOf("parcel", "delivery", "package", "courier", "shipment", "customs", "redelivery", "tracking")
    private val LURES = listOf(
        "cashback", "lottery", "prize", "won rs", "won ", "winner", "reward",
        "refund of rs", "claim reward", "free gift"
    )
    private val PAYMENT = listOf(
        "pay now", "pay fee", "processing fee", "payment required", "send money",
        "upi transfer", "refund fee", "pay rs", "enter card", "bank details"
    )

    private val SAFE_WARNING = Regex(
        """\b(?:do not|don't|never)\s+(?:share|send|provide|reveal|disclose|reply)\b""",
        RegexOption.IGNORE_CASE
    )
    private const val CRED = """\[redacted_otp\]|\bone[- ]time[- ]password\b|\b(?:otp|pin|cvv|password|passcode)\b"""
    private const val VERBS = """\b(?:share|send|provide|confirm|verify|update|submit|enter|reply|tell)\b"""
    private val CRED_REQUEST = Regex("$VERBS.{0,40}(?:$CRED)|(?:$CRED).{0,40}$VERBS")

    fun severityFor(score: Int): String = when {
        score >= 90 -> "CRITICAL"
        score >= 80 -> "HIGH"
        score >= 60 -> "MEDIUM"
        score >= 50 -> "LOW"
        else -> "SAFE"
    }

    private fun find(lower: String, terms: List<String>): List<String> =
        terms.filter { Regex("\\b" + Regex.escape(it)).containsMatchIn(lower) }

    private fun hostOf(url: String): String {
        var s = url.trim().trimEnd('.', ',', ';', ':', '!', '?', ')', '"', '\'').lowercase()
        s = s.removePrefix("http://").removePrefix("https://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfter('@').substringBefore(':')
        return s.trim('.')
    }

    private fun isTrusted(host: String): Boolean {
        if (host.endsWith(".gov.in") || host.endsWith(".nic.in") || host.endsWith(".ac.in")) return true
        return TRUSTED.any { host == it || host.endsWith(".$it") }
    }

    fun analyze(message: String, sender: String? = null): Result {
        val lower = message.trim().lowercase()
        var score = 0
        val reasons = linkedSetOf<String>()

        val urgency = find(lower, URGENCY)
        val accountTerms = find(lower, ACCOUNT)
        val delivery = find(lower, DELIVERY)
        val lures = find(lower, LURES)
        val payment = find(lower, PAYMENT)

        var hasUntrustedUrl = false
        for (url in PiiSanitizer.extractUrls(lower)) {
            val host = hostOf(url)
            if (host.isEmpty() || !host.contains('.') || isTrusted(host)) continue
            hasUntrustedUrl = true
            score += 10
            reasons += "Link points to an unverified domain ($host)"
            if (SHORTENERS.any { host == it || host.endsWith(".$it") }) {
                score += 50
                reasons += "Link uses a URL shortener that hides its final destination ($host)"
            }
            if (SUSPICIOUS_TLDS.any { host.endsWith(it) }) {
                score += 50
                reasons += "Link uses a high-risk domain ending ($host)"
            }
            if (BRANDS.any { host.contains(it) }) {
                score += 40
                reasons += "Unverified link contains a bank, payment, or service brand name ($host)"
            }
            if (url.startsWith("http://")) reasons += "Link uses unencrypted HTTP"
        }

        val credentialRequested = CRED_REQUEST.containsMatchIn(SAFE_WARNING.replace(lower, " "))
        if (credentialRequested) {
            score += 40
            reasons += "Message asks the recipient to share or enter a sensitive credential"
        }

        if (accountTerms.isNotEmpty() && urgency.isNotEmpty()) {
            score += 50
            reasons += "Urgent account or KYC language pressures the recipient to act"
            if (credentialRequested) {
                score += 15
                reasons += "Combines an account threat with a request for a sensitive credential"
            }
        }

        if (lures.isNotEmpty()) {
            score += 30
            reasons += "Contains an unsolicited prize, reward, cashback, or refund lure"
            if ("claim" in lower || urgency.isNotEmpty()) {
                score += 20
                reasons += "Pressures the recipient to claim the promised financial reward"
            }
        }

        if (delivery.isNotEmpty() && hasUntrustedUrl) {
            score += 40
            reasons += "Delivery or parcel message directs the recipient to an unverified link"
        }
        if (payment.isNotEmpty() && (lures.isNotEmpty() || delivery.isNotEmpty())) {
            score += 25
            reasons += "Requests payment or financial details in connection with a lure"
        }

        val senderLower = (sender ?: "").trim().lowercase()
        if (senderLower.isNotEmpty() && hasUntrustedUrl && BRANDS.any { senderLower.contains(it) }) {
            score += 15
            reasons += "Brand-like sender is paired with an unverified link"
        }

        for ((points, reason) in ExtraRules.check(lower)) {
            score += points
            reasons += reason
        }

        if (reasons.isEmpty()) {
            reasons += "No scam, credential-harvesting, or suspicious-link indicators detected"
        }
        val finalScore = score.coerceIn(0, 100)
        return Result(finalScore, severityFor(finalScore), reasons.toList())
    }
}
