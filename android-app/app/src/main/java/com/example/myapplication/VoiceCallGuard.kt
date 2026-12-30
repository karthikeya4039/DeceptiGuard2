package com.example.myapplication

import android.content.Context
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.os.Build
import com.example.myapplication.domain.CallGuardAssessment

object VoiceCallGuard {

    fun inspectCall(
        incomingNumber: String?,
        callStateLabel: String,
        spokenOrNotesTranscript: String = "",
        isRecording: Boolean = false
    ): CallGuardAssessment {
        val cleanedNumber = incomingNumber?.trim().orEmpty()
        var score = 0
        val reasons = mutableListOf<String>()

        if (!isRecording) {
            if (cleanedNumber.equals("unknown", ignoreCase = true) || cleanedNumber.equals("private", ignoreCase = true)) {
                score += 32
                reasons.add("Blocked, hidden, or unknown caller ID during $callStateLabel state")
            } else if (cleanedNumber.isNotBlank()) {
                val digitsOnly = cleanedNumber.filter { it.isDigit() }
                if (digitsOnly.length < 7) {
                    score += 25
                    reasons.add("Unusually short caller identifier ($cleanedNumber)")
                } else if (digitsOnly.startsWith("000") || digitsOnly.startsWith("1900") || digitsOnly.startsWith("0800")) {
                    score += 20
                    reasons.add("Heuristic caller prefix check: Non-standard or toll/international prefix ($cleanedNumber)")
                }
                if (cleanedNumber.startsWith("+") && !cleanedNumber.startsWith("+91") && digitsOnly.length > 10) {
                    score += 18
                    reasons.add("Heuristic international caller check: Foreign country code call ($cleanedNumber)")
                }
            }
        }

        val textToInspect = spokenOrNotesTranscript.trim()
        if (textToInspect.isNotBlank()) {
            val sanitized = PiiSanitizer.sanitize(textToInspect)
            val heuristicResult = LocalHeuristics.analyze(sanitized, cleanedNumber)
            score += heuristicResult.score
            reasons.addAll(heuristicResult.reasons)
        }

        if (reasons.isEmpty()) {
            reasons.add("No immediate vishing or caller-ID risk signals detected ($callStateLabel)")
        }

        val clamped = score.coerceIn(0, 100)
        return CallGuardAssessment(
            callerLabel = PiiSanitizer.maskSender(cleanedNumber.ifBlank { "Unknown / Hidden Caller" }),
            callState = callStateLabel,
            score = clamped,
            severity = LocalHeuristics.severityFor(clamped),
            reasons = reasons.distinct(),
            scriptSignals = emptyList()
        )
    }

    fun registerCallListener(
        context: Context,
        onStateChange: (callStateLabel: String, incomingNumber: String?) -> Unit
    ): (() -> Unit)? {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        val label = when (state) {
                            TelephonyManager.CALL_STATE_RINGING -> "RINGING"
                            TelephonyManager.CALL_STATE_OFFHOOK -> "ACTIVE / OFFHOOK"
                            else -> "IDLE"
                        }
                        onStateChange(label, null)
                    }
                }
                tm.registerTelephonyCallback(context.mainExecutor, callback)
                ({
                    try {
                        tm.unregisterTelephonyCallback(callback)
                    } catch (_: Exception) {
                    }
                })
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Android")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        val label = when (state) {
                            TelephonyManager.CALL_STATE_RINGING -> "RINGING"
                            TelephonyManager.CALL_STATE_OFFHOOK -> "ACTIVE / OFFHOOK"
                            else -> "IDLE"
                        }
                        onStateChange(label, phoneNumber)
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                ({
                    try {
                        @Suppress("DEPRECATION")
                        tm.listen(listener, PhoneStateListener.LISTEN_NONE)
                    } catch (_: Exception) {
                    }
                })
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
