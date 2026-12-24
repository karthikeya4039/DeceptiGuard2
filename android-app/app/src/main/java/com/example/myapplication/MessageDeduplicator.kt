package com.example.myapplication

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

enum class ClaimResult {
    CLAIMED,
    ALREADY_PROCESSED,
    TIMEOUT
}

class MessageDeduplicator {

    private val inFlightMap = ConcurrentHashMap<String, String>()
    private val completedMap = ConcurrentHashMap<String, Long>()
    private val normalizedSpaceRegex = Regex("\\s+")

    fun computeBodyFingerprint(rawBody: String): String {
        val normalized = rawBody.trim().lowercase().replace(normalizedSpaceRegex, " ")
        return PiiSanitizer.computeHash(normalized)
    }

    fun tryClaim(fingerprint: String, receiverId: String): Boolean {
        if (fingerprint.isBlank()) return false
        val existing = inFlightMap.putIfAbsent(fingerprint, receiverId)
        return existing == null
    }

    suspend fun acquireOrAwaitClaim(fingerprint: String, receiverId: String, timeoutMs: Long = 2000L): ClaimResult {
        if (fingerprint.isBlank()) return ClaimResult.CLAIMED
        val start = System.currentTimeMillis()
        while (true) {
            if (isProcessed(fingerprint)) return ClaimResult.ALREADY_PROCESSED
            val existing = inFlightMap.putIfAbsent(fingerprint, receiverId)
            if (existing == null) {
                return ClaimResult.CLAIMED
            }
            if ((System.currentTimeMillis() - start) >= timeoutMs) {
                return if (isProcessed(fingerprint)) ClaimResult.ALREADY_PROCESSED else ClaimResult.TIMEOUT
            }
            delay(50L)
        }
    }

    fun releaseClaim(fingerprint: String, receiverId: String) {
        if (fingerprint.isBlank()) return
        inFlightMap.remove(fingerprint, receiverId)
    }

    fun markProcessed(fingerprint: String, timestamp: Long = System.currentTimeMillis()) {
        if (fingerprint.isBlank()) return
        completedMap[fingerprint] = timestamp
        if (completedMap.size > 200) {
            val cutoff = timestamp - 120_000L
            completedMap.entries.removeIf { it.value < cutoff }
        }
    }

    fun isProcessed(fingerprint: String, windowMs: Long = 60_000L, now: Long = System.currentTimeMillis()): Boolean {
        if (fingerprint.isBlank()) return false
        val lastTime = completedMap[fingerprint] ?: return false
        return (now - lastTime) < windowMs
    }

    fun clear() {
        inFlightMap.clear()
        completedMap.clear()
    }

    suspend fun <T> executeWithRetry(
        maxAttempts: Int = 3,
        initialDelayMs: Long = 100L,
        block: suspend (attempt: Int) -> T
    ): Result<T> {
        var currentDelay = initialDelayMs
        var lastException: Throwable? = null

        for (attempt in 1..maxAttempts) {
            try {
                val result = block(attempt)
                return Result.success(result)
            } catch (e: Throwable) {
                lastException = e
                if (attempt < maxAttempts) {
                    delay(currentDelay)
                    currentDelay *= 2
                }
            }
        }
        return Result.failure(lastException ?: RuntimeException("Max retries exceeded"))
    }

    companion object {
        val shared = MessageDeduplicator()
    }
}
