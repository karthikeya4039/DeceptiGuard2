package com.example.myapplication

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Scores content entirely on the device. Nothing is sent over the network. */
object ThreatAnalyzer {
    data class Analysis(
        val score: Int,
        val severity: String,
        val reasons: List<String>,
        val offline: Boolean = false
    )

    suspend fun analyze(sender: String, sanitizedText: String): Analysis = run(sanitizedText, sender)

    suspend fun analyzeLink(link: String): Analysis = run(link, "LinkScan")

    suspend fun analyzeQr(qrPayload: String): Analysis = run(qrPayload, "QrScan")

    private suspend fun run(text: String, sender: String): Analysis = withContext(Dispatchers.Default) {
        val result = LocalHeuristics.analyze(text, sender)
        Analysis(result.score, result.severity, result.reasons)
    }
}
