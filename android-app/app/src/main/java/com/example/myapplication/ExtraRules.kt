package com.example.myapplication

/** UPI, link and remote-access checks ported from the former Python backend. */
object ExtraRules {
    data class Hit(val points: Int, val reason: String)

    private val WEB_URL = Regex("""(?:https?://|www\.)[^\s<>"']+""")
    private val UPI_URI = Regex("""upi://[^\s<>"']+""")
    private val IP_HOST = Regex("""\d{1,3}(?:\.\d{1,3}){3}""")
    private val REMOTE_TOOL = Regex("""\b(?:anydesk|teamviewer|quicksupport|rustdesk)\b""")
    private val PIN_TO_RECEIVE = Regex(
        """\b(?:upi\s+)?pin\s+(?:to\s+)?(?:receive|claim|get|credit)\b|""" +
            """\b(?:receive|get|claim|credit)\s+(?:money|funds)\s+by\s+(?:entering|sharing)\s+(?:your\s+)?(?:upi\s+)?pin\b"""
    )
    private val MONEY_LURE = Regex(
        """\b(?:refunds?|cashbacks?|prizes?|rewards?|claims?|lotter(?:y|ies))\b"""
    )

    /** [lower] must already be lower-case. */
    fun check(lower: String): List<Hit> {
        val hits = mutableListOf<Hit>()

        for (url in WEB_URL.findAll(lower).map { it.value.trimEnd('.', ',', ';', ')', '!', '?') }) {
            val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            val host = authority.substringAfterLast('@').substringBefore(':')
            val path = url.substringAfter("://").removePrefix(authority)
            if (IP_HOST.matches(host)) hits += Hit(45, "Link uses a raw IP address instead of a domain name ($host)")
            if (host.split('.').any { it.startsWith("xn--") }) hits += Hit(50, "Link uses a lookalike (punycode) domain ($host)")
            if (path.substringBefore('?').endsWith(".apk")) hits += Hit(55, "Link downloads an Android app file (APK)")
            if ('@' in authority) hits += Hit(25, "Link hides its real destination behind an @ sign")
        }

        if (REMOTE_TOOL.containsMatchIn(lower)) {
            hits += Hit(55, "Mentions a remote-access app that scammers use to control phones")
        }

        for (uri in UPI_URI.findAll(lower).map { it.value }) {
            val query = uri.substringAfter('?', "")
            val params = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (uri.startsWith("upi://collect")) hits += Hit(65, "UPI collect request: approving it sends money from you")
            if (params["pa"].isNullOrBlank()) hits += Hit(60, "UPI payment code has no payee ID")

            fun safeDecode(v: String?): String {
                if (v.isNullOrBlank()) return ""
                return try {
                    java.net.URLDecoder.decode(v, "UTF-8")
                } catch (_: Exception) {
                    try {
                        v.replace(Regex("%(?![0-9a-fA-F]{2})"), " ")
                            .let { java.net.URLDecoder.decode(it, "UTF-8") }
                    } catch (_: Exception) {
                        v.replace("%20", " ")
                    }
                }
            }

            val decodedText = listOf(params["pa"], params["pn"], params["tn"]).joinToString(" ") { safeDecode(it) }.lowercase()
            if (MONEY_LURE.containsMatchIn(decodedText)) hits += Hit(55, "UPI payment is disguised as a refund or reward")
        }

        if (PIN_TO_RECEIVE.containsMatchIn(lower)) {
            hits += Hit(65, "Asks for a UPI PIN to receive money. A PIN is only needed to pay")
        }
        return hits
    }
}
