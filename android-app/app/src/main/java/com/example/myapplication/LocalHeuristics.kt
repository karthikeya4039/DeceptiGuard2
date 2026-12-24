package com.example.myapplication

/** On-device scam scoring: the only detector the app uses. */
object LocalHeuristics {
    data class Result(val score: Int, val severity: String, val reasons: List<String>)

    private val TRUSTED = listOf(
        "onlinesbi.sbi", "sbi.co.in", "hdfcbank.com", "icicibank.com", "axisbank.com",
        "npci.org.in", "github.com", "google.com", "amazon.in", "flipkart.com", "irctc.co.in",
        "paytm.com", "phonepe.com", "gpay.com", "paypal.com", "incometax.gov.in", "indiapost.gov.in",
        "rbi.org.in"
    )
    private val SUSPICIOUS_TLDS = listOf(".xyz", ".top", ".click", ".tk", ".ml", ".ga", ".cf", ".gq", ".buzz", ".shop")
    private val SHORTENERS = listOf("bit.ly", "tinyurl.com", "t.co", "rb.gy", "is.gd", "cutt.ly")
    private val BRANDS = listOf(
        "sbi", "hdfc", "icici", "axis", "npci", "epfo", "irctc", "paytm",
        "gpay", "phonepe", "amazon", "flipkart", "indiapost", "rbi"
    )
    private val LONG_BRANDS = listOf("paypal", "icicibank", "hdfcbank", "phonepe", "incometax", "amazon", "flipkart")
    private val SHORT_BRANDS = listOf("sbi", "gpay", "rbi", "axis", "paytm")
    private val SHORT_HOMOGLYPHS = listOf("sb1", "rb1", "gp4y", "4xis", "paytm1", "paypa1")

    private val URGENCY = listOf(
        "urgent", "immediately", "today", "now", "blocked", "suspended", "expire", "expires", "expired",
        "last date", "within 24 hours", "verify now", "तुरंत", "आज"
    )
    private val ACCOUNT = listOf(
        "kyc", "pan update", "bank account", "bank accounts",
        "account blocked", "accounts blocked", "account suspended", "accounts suspended"
    )
    private val DELIVERY = listOf(
        "parcel", "parcels", "delivery", "deliveries", "delivered",
        "package", "packages", "courier", "couriers", "shipment", "shipments",
        "customs", "redelivery", "redeliveries", "tracking"
    )
    private val LURES = listOf(
        "cashback", "cashbacks", "lottery", "lotteries", "prize", "prizes",
        "won rs", "won", "winner", "winners", "reward", "rewards",
        "refund of rs", "refunds of rs", "claim reward", "claim rewards",
        "claim", "claims", "free gift", "free gifts"
    )
    private val PAYMENT = listOf(
        "pay now", "pay fee", "pay fees", "processing fee", "processing fees",
        "payment required", "payments required", "send money",
        "upi transfer", "refund fee", "pay rs", "enter card", "bank details"
    )

    private val DIGITAL_ARREST_AUTHORITY = listOf(
        "cbi", "police", "crime branch", "cyber crime", "cyber cell", "ed",
        "enforcement directorate", "narcotics", "customs", "court", "warrant"
    )
    private val DIGITAL_ARREST_THREAT = listOf(
        "arrest", "jail", "warrant", "seizure", "illegal", "money laundering", "drugs", "custody"
    )
    private val DIGITAL_ARREST_DEMAND = listOf(
        "video call", "skype", "stay on call", "do not disconnect", "pay fine",
        "transfer money", "virtual court", "[redacted_phone]", "call"
    )

    private val ELECTRICITY_UTILITY = listOf(
        "electricity", "power supply", "power line", "power cut", "electricity bill",
        "eb bill", "mseb", "bescom", "tneb", "pvvnl", "electricity officer", "bses", "dhbvn"
    )
    private val ELECTRICITY_THREAT = listOf(
        "cut tonight", "will be disconnected", "supply cutting", "line disconnected",
        "unpaid bill order", "blackout", "disconnected at", "cutting tonight", "cutting"
    )
    private val ELECTRICITY_ACTION = listOf(
        "[redacted_phone]", "http://", "https://", ".apk", "pay", "contact", "call"
    )

    private val SAFE_WARNING = Regex(
        """(?i)\b(?:do not|don't|never)\s+(?:share|send|provide|reveal|disclose|reply|pay)\b|""" +
        """(?i)\b(?:beware of|awareness|warning|police warning|bank safety tip|fake digital arrest)\b|""" +
        """(?:शेयर|शेयर करें|दें|बताएं|भेजें)\s*(?:न|मत)\s*(?:करें|दें|बताएं)?|""" +
        """किसी\s*(?:के\s*साथ\s*)?ओटीपी\s*(?:शेयर|दें)?\s*न|""" +
        """ओटीपी\s*(?:किसी को\s*)?न\s*दें|""" +
        """बैंक\s*कभी\s*ओटीपी\s*नहीं\s*मांगता|""" +
        """\bnever\s+share\s+your\s+otp\b"""
    )

    private val MULTILINGUAL_OTP_REQUEST = Regex(
        """(?i)\b(?:share|send|provide|confirm|verify|update|submit|enter|reply|tell|batao|bhejo|bhejdo)\b.{0,40}(?:\[redacted_otp]|\bone[- ]time[- ]password\b|\botp\b|\bpin\b|\bcvv\b|\bpasscode\b|ओटीपी|ओ\.टी\.पी|पिन|पासवर्ड|कोड)|""" +
        """(?i)(?:\[redacted_otp]|\bone[- ]time[- ]password\b|\botp\b|\bpin\b|\bcvv\b|\bpasscode\b|ओटीपी|ओ\.टी\.पी|पिन|पासवर्ड|कोड).{0,40}\b(?:share|send|provide|confirm|verify|update|submit|enter|reply|tell|batao|bhejo|bhejdo)\b|""" +
        """(?:बताएं|बताओ|भेजें|दें|शेयर\s+करें|शेयर).{0,40}(?:\[redacted_otp]|one[- ]time[- ]password|ओटीपी|ओ\.टी\.पी|पिन|पासवर्ड|कोड)|""" +
        """(?:\[redacted_otp]|one[- ]time[- ]password|ओटीपी|ओ\.टी\.पी|पिन|पासवर्ड|कोड).{0,40}(?:बताएं|बताओ|भेजें|दें|शेयर\s+करें|शेयर)"""
    )

    private val ACCOUNT_THREAT_TERMS = listOf(
        "account block", "khata block", "account suspend", "suspended", "blocked",
        "खाता ब्लॉक", "सस्पेंड", "अकाउंट ब्लॉक", "अकाउंट सस्पेंड", "kyc", "pan update"
    )
    private val AUTHORITY_TERMS = listOf("cbi", "police", "bank officer", "officer", "अधिकारी")

    fun severityFor(score: Int): String = when {
        score >= 90 -> "CRITICAL"
        score >= 80 -> "HIGH"
        score >= 60 -> "MEDIUM"
        score >= 50 -> "LOW"
        else -> "SAFE"
    }

    private fun isDevanagari(text: String): Boolean {
        return text.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.DEVANAGARI }
    }

    private fun containsTerm(text: String, term: String): Boolean {
        return if (isDevanagari(term)) {
            text.contains(term)
        } else {
            val startBoundary = if (term.first().isLetterOrDigit()) """\b""" else ""
            val endBoundary = if (term.last().isLetterOrDigit()) """\b""" else ""
            Regex(startBoundary + Regex.escape(term) + endBoundary, RegexOption.IGNORE_CASE)
                .containsMatchIn(text)
        }
    }

    private fun find(lower: String, terms: List<String>): List<String> =
        terms.filter { containsTerm(lower, it) }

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

    private fun levenshteinDistance(s1: String, s2: String): Int {
        val m = s1.length
        val n = s2.length
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j
        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[m][n]
    }

    private fun isLookalikeDomain(host: String): Boolean {
        if (isTrusted(host)) return false
        val hostParts = host.split('.')
        for (part in hostParts) {
            for (brand in LONG_BRANDS) {
                if (part != brand && part.length >= 5) {
                    val dist = levenshteinDistance(part, brand)
                    if (dist in 1..2) return true
                }
            }
            for (homo in SHORT_HOMOGLYPHS) {
                if (part == homo || part.contains(homo)) return true
            }
            for (brand in SHORT_BRANDS) {
                if (part.contains("$brand-") || part.contains("-$brand")) return true
            }
            for (brand in LONG_BRANDS) {
                if (part.contains("$brand-") || part.contains("-$brand")) return true
            }
        }
        return false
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

            if (isLookalikeDomain(host)) {
                score += 55
                reasons += "Link uses a lookalike domain imitating an official bank, payment app, or government site ($host)"
            } else {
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
            }
            if (url.startsWith("http://")) reasons += "Link uses unencrypted HTTP"
        }

        val strippedForRules = SAFE_WARNING.replace(lower, " ")

        // 1. Digital Arrest Check
        val daAuthority = DIGITAL_ARREST_AUTHORITY.any { containsTerm(strippedForRules, it) }
        val daThreat = DIGITAL_ARREST_THREAT.any { containsTerm(strippedForRules, it) }
        val daDemand = DIGITAL_ARREST_DEMAND.any { containsTerm(strippedForRules, it) }
        val daCount = (if (daAuthority) 1 else 0) + (if (daThreat) 1 else 0) + (if (daDemand) 1 else 0)

        if (daCount == 3) {
            score += 65
            reasons += "Combines law enforcement authority claims, arrest threats, and video call or payment demands (Digital Arrest Scam)"
        } else if (daCount == 2) {
            score += 35
            reasons += "Combines authority claims with threat or demand indicators"
        }

        // 2. Electricity Disconnection Check
        val elUtility = ELECTRICITY_UTILITY.any { containsTerm(strippedForRules, it) }
        val elThreat = ELECTRICITY_THREAT.any { containsTerm(strippedForRules, it) }
        val elAction = ELECTRICITY_ACTION.any { containsTerm(strippedForRules, it) }
        val elCount = (if (elUtility) 1 else 0) + (if (elThreat) 1 else 0) + (if (elAction) 1 else 0)

        if (elCount == 3) {
            score += 65
            reasons += "Combines urgent electricity disconnection threats with a phone number, link, or payment request"
        } else if (elCount == 2) {
            score += 35
            reasons += "Combines electricity utility terms with disconnection threat or action"
        }

        // 3. Multilingual OTP Theft Check
        val strippedForOtp = SAFE_WARNING.replace(lower, " ")
        val credentialRequested = MULTILINGUAL_OTP_REQUEST.containsMatchIn(strippedForOtp)
        if (credentialRequested) {
            val hasAccThreat = ACCOUNT_THREAT_TERMS.any { containsTerm(lower, it) }
            val hasAuthClaim = AUTHORITY_TERMS.any { containsTerm(lower, it) }
            val hasUrgency = urgency.isNotEmpty()

            if (hasAccThreat || hasAuthClaim || hasUrgency) {
                score += 65
                reasons += "Combines an OTP request with account threat, authority claim, or urgency"
            } else {
                score += 40
                reasons += "Asks the recipient to share or disclose a sensitive credential (OTP/PIN)"
            }
        }

        if (accountTerms.isNotEmpty() && urgency.isNotEmpty() && !credentialRequested) {
            score += 50
            reasons += "Urgent account or KYC language pressures the recipient to act"
        }

        if (lures.isNotEmpty()) {
            score += 30
            reasons += "Contains an unsolicited prize, reward, cashback, or refund lure"
            if (containsTerm(lower, "claim") || containsTerm(lower, "claims") || urgency.isNotEmpty()) {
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
