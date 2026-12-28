package com.example.myapplication

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.myapplication.data.DeceptiGuardDatabase
import com.example.myapplication.data.ThreatDao
import com.example.myapplication.data.ThreatEventEntity
import com.example.myapplication.data.WhitelistEntryEntity
import com.example.myapplication.domain.ThreatEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ThreatRepository {
    private val recordMutex = Mutex()
    private const val PREFS_NAME = "deceptiguard_prefs"
    private const val KEY_MASTER_ON = "master_protection_on"
    private const val KEY_SMS_SHIELD_ON = "sms_shield_on"
    private const val KEY_LINK_GUARD_ON = "link_guard_on"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"
    private const val KEY_TOTAL_SMS = "total_sms_intercepted"
    private const val KEY_BLOCKED_COUNT = "blocked_count"
    private const val KEY_HIGH_RISK_COUNT = "high_risk_count"
    private const val KEY_LAST_INTERCEPTED = "last_intercepted_at"
    private const val KEY_LEGACY_AUDIT_LOGS = "audit_logs_json"
    private const val KEY_LEGACY_WHITELIST = "whitelist_json"
    private const val KEY_NEXT_ID = "next_event_id"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private var dao: ThreatDao? = null

    private val _eventsFlow = MutableStateFlow<List<ThreatEvent>>(emptyList())
    val eventsFlow: StateFlow<List<ThreatEvent>> = _eventsFlow.asStateFlow()

    var masterProtectionOn by mutableStateOf(true)
        private set
    var smsShieldOn by mutableStateOf(true)
        private set
    var linkGuardOn by mutableStateOf(true)
        private set
    var onboardingCompleted by mutableStateOf(false)
        private set
    var totalSmsIntercepted by mutableIntStateOf(0)
        private set
    var blockedCount by mutableIntStateOf(0)
        private set
    var highRiskCount by mutableIntStateOf(0)
        private set
    var lastInterceptedAt by mutableStateOf("Never")
        private set
    var auditLogs by mutableStateOf<List<ThreatEvent>>(emptyList())
        private set
    var activeAlert by mutableStateOf<ThreatEvent?>(null)

    private var whitelistedKeys: MutableSet<String> = linkedSetOf()
    private var nextEventId: Int = 1

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) {
            appContext = ctx
        }
        if (prefs == null) {
            val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val dbDao = DeceptiGuardDatabase.getInstance(ctx).threatDao()
            dao = dbDao

            masterProtectionOn = sp.getBoolean(KEY_MASTER_ON, true)
            smsShieldOn = sp.getBoolean(KEY_SMS_SHIELD_ON, true)
            linkGuardOn = sp.getBoolean(KEY_LINK_GUARD_ON, true)
            onboardingCompleted = sp.getBoolean(KEY_ONBOARDING_DONE, false)
            totalSmsIntercepted = sp.getInt(KEY_TOTAL_SMS, 0)
            lastInterceptedAt = sp.getString(KEY_LAST_INTERCEPTED, "Never") ?: "Never"
            nextEventId = sp.getInt(KEY_NEXT_ID, 1)

            try {
                runBlocking(Dispatchers.IO) {
                    val existingDbEvents = dbDao.getAllEvents()
                    val existingWhitelist = dbDao.getWhitelistKeys()

                    if (existingDbEvents.isEmpty()) {
                        val legacyRaw = sp.getString(KEY_LEGACY_AUDIT_LOGS, "[]") ?: "[]"
                        val migrated = parseLegacyLogs(legacyRaw)
                        for (ev in migrated.reversed()) {
                            dbDao.insertIgnore(
                                ThreatEventEntity(
                                    contentHash = ev.contentHash,
                                    title = ev.title,
                                    modality = ev.modality,
                                    score = ev.score,
                                    severity = ev.severity,
                                    reasons = ev.reasons,
                                    time = ev.time,
                                    sourceType = ev.sourceType,
                                    sender = ev.sender,
                                    occurrenceCount = ev.occurrenceCount,
                                    isUserOverride = ev.isUserOverride
                                )
                            )
                        }
                        if (migrated.isNotEmpty()) {
                            sp.edit().remove(KEY_LEGACY_AUDIT_LOGS).apply()
                        }
                    }

                    val mergedWhitelist = linkedSetOf<String>().apply {
                        addAll(existingWhitelist)
                        addAll(parseLegacyWhitelist(sp.getString(KEY_LEGACY_WHITELIST, "[]") ?: "[]"))
                    }
                    for (key in mergedWhitelist) {
                        dbDao.insertWhitelistKey(WhitelistEntryEntity(entryKey = key))
                    }
                    whitelistedKeys = mergedWhitelist

                    val loaded = dbDao.getAllEvents().mapIndexed { idx, ent ->
                        ThreatEvent(
                            id = if (ent.id > 0) ent.id else idx + 1,
                            contentHash = ent.contentHash,
                            title = ent.title,
                            modality = ent.modality,
                            score = ent.score,
                            severity = ent.severity,
                            reasons = ent.reasons,
                            time = ent.time,
                            sourceType = ent.sourceType,
                            sender = ent.sender,
                            occurrenceCount = ent.occurrenceCount.coerceAtLeast(1),
                            isUserOverride = ent.isUserOverride
                        )
                    }
                    nextEventId = ((loaded.maxOfOrNull { it.id } ?: 0) + 1).coerceAtLeast(nextEventId)
                    auditLogs = loaded
                    _eventsFlow.value = loaded
                    recalculateCounts(loaded)
                }
            } catch (e: Exception) {
                android.util.Log.e("ThreatRepository", "Database init/migration failed: ${e.javaClass.simpleName}")
            }
        }
        syncForegroundService(ctx)
    }

    fun completeOnboarding(context: Context) {
        init(context)
        onboardingCompleted = true
        persistPrefs()
    }

    fun setMasterProtection(context: Context, enabled: Boolean) {
        init(context)
        masterProtectionOn = enabled
        persistPrefs()
        syncForegroundService(context.applicationContext)
    }

    fun setSmsShield(context: Context, enabled: Boolean) {
        init(context)
        smsShieldOn = enabled
        persistPrefs()
        syncForegroundService(context.applicationContext)
    }

    fun setLinkGuard(enabled: Boolean) {
        linkGuardOn = enabled
        persistPrefs()
    }

    fun incrementSmsIntercepted(context: Context) {
        init(context)
        totalSmsIntercepted += 1
        lastInterceptedAt = currentTimestamp()
        persistPrefs()
        syncForegroundService(context.applicationContext)
    }

    fun isWhitelisted(sender: String, text: String): Boolean {
        val senderKey = whitelistSenderKey(sender)
        val contentHash = PiiSanitizer.computeHash(text)
        return (senderKey.isNotEmpty() && whitelistedKeys.contains(senderKey)) ||
            whitelistedKeys.contains("HASH:$contentHash")
    }

    suspend fun recordAnalysis(
        sanitizedTitle: String,
        modality: String,
        score: Int,
        severity: String,
        reasons: List<String>,
        sourceType: String,
        sender: String,
        triggerOverlay: Boolean = false,
        triggerInAppAlert: Boolean = false
    ): Int = recordMutex.withLock {
        withContext(Dispatchers.IO) {
            val ctx = appContext
            if (ctx != null && prefs == null) {
                init(ctx)
            }
            val now = currentTimestamp()
            val normalizedSource = if (sourceType.equals("AUTO", ignoreCase = true) || sourceType.equals("AUTO_SHIELD", ignoreCase = true)) {
                "AUTO"
            } else {
                "MANUAL"
            }
            val isNotChecked = score < 0 || severity.equals("NOT_CHECKED", ignoreCase = true)
            val whitelisted = !isNotChecked && isWhitelisted(sender, sanitizedTitle)
            val effectiveScore = if (whitelisted) 0 else if (isNotChecked) -1 else score.coerceIn(0, 100)
            val effectiveSeverity = if (whitelisted) "SAFE (Whitelisted)" else if (isNotChecked) "NOT_CHECKED" else severity
            val effectiveReasons = if (whitelisted) {
                listOf("Verified Safe by User (Trusted Sender / Whitelisted)")
            } else if (isNotChecked) {
                if (reasons.isNotEmpty()) reasons else listOf("Analysis failed after retries")
            } else {
                reasons
            }
            val contentHash = PiiSanitizer.computeHash("$modality|$normalizedSource|${sanitizedTitle.trim().lowercase()}")

            val currentList = auditLogs.toMutableList()
            val existingIndex = currentList.indexOfFirst { it.contentHash == contentHash }
            val updatedEvent: ThreatEvent

            if (existingIndex >= 0) {
                val existing = currentList.removeAt(existingIndex)
                val finalScore = if (existing.isUserOverride) 0 else effectiveScore
                val finalSeverity = if (existing.isUserOverride) "SAFE (User Override)" else effectiveSeverity
                val finalReasons = if (existing.isUserOverride) {
                    listOf("Verified Safe by User (Trusted Sender / Whitelisted)")
                } else {
                    effectiveReasons
                }
                updatedEvent = existing.copy(
                    title = sanitizedTitle,
                    score = finalScore,
                    severity = finalSeverity,
                    reasons = finalReasons,
                    time = now,
                    occurrenceCount = existing.occurrenceCount + 1
                )
                dao?.let { dbDao ->
                    try {
                        dbDao.updateByHash(
                            contentHash = updatedEvent.contentHash,
                            title = updatedEvent.title,
                            score = updatedEvent.score,
                            severity = updatedEvent.severity,
                            reasons = updatedEvent.reasons,
                            time = updatedEvent.time,
                            occurrenceCount = updatedEvent.occurrenceCount,
                            isUserOverride = updatedEvent.isUserOverride
                        )
                        android.util.Log.d("ThreatRepository", "Room DB updated event: hash=${updatedEvent.contentHash}, score=${updatedEvent.score}, count=${updatedEvent.occurrenceCount}")
                    } catch (e: Exception) {
                        android.util.Log.e("ThreatRepository", "Failed to update Room DB event: ${e.javaClass.simpleName}")
                        throw e
                    }
                }
                currentList.add(0, updatedEvent)
            } else {
                updatedEvent = ThreatEvent(
                    id = nextEventId++,
                    contentHash = contentHash,
                    title = sanitizedTitle,
                    modality = modality,
                    score = effectiveScore,
                    severity = effectiveSeverity,
                    reasons = effectiveReasons,
                    time = now,
                    sourceType = normalizedSource,
                    sender = sender,
                    occurrenceCount = 1,
                    isUserOverride = whitelisted
                )
                dao?.let { dbDao ->
                    try {
                        dbDao.insertIgnore(
                            ThreatEventEntity(
                                contentHash = updatedEvent.contentHash,
                                title = updatedEvent.title,
                                modality = updatedEvent.modality,
                                score = updatedEvent.score,
                                severity = updatedEvent.severity,
                                reasons = updatedEvent.reasons,
                                time = updatedEvent.time,
                                sourceType = updatedEvent.sourceType,
                                sender = updatedEvent.sender,
                                occurrenceCount = updatedEvent.occurrenceCount,
                                isUserOverride = updatedEvent.isUserOverride
                            )
                        )
                        android.util.Log.d("ThreatRepository", "Room DB inserted new event: hash=${updatedEvent.contentHash}, score=${updatedEvent.score}")
                    } catch (e: Exception) {
                        android.util.Log.e("ThreatRepository", "Failed to insert Room DB event: ${e.javaClass.simpleName}")
                        throw e
                    }
                }
                currentList.add(0, updatedEvent)
            }

            withContext(Dispatchers.Main) {
                auditLogs = currentList
                _eventsFlow.value = currentList
                recalculateCounts(currentList)
                if (triggerOverlay && !updatedEvent.isUserOverride && (updatedEvent.score >= 80 || updatedEvent.score < 0) && (normalizedSource == "MANUAL" || triggerInAppAlert)) {
                    activeAlert = updatedEvent
                }
            }
            persistPrefs()
            return@withContext updatedEvent.id
        }
    }

    fun reportFalsePositive(event: ThreatEvent) {
        val senderKey = whitelistSenderKey(event.sender)
        val newKeys = mutableListOf<String>()
        if (senderKey.isNotEmpty() && whitelistedKeys.add(senderKey)) {
            newKeys.add(senderKey)
        }
        val hashKey = "HASH:${PiiSanitizer.computeHash(event.title)}"
        if (whitelistedKeys.add(hashKey)) {
            newKeys.add(hashKey)
        }

        val updatedList = auditLogs.map { item ->
            if (item.id == event.id || (senderKey.isNotEmpty() && whitelistSenderKey(item.sender) == senderKey)) {
                item.copy(
                    score = 0,
                    severity = "SAFE (User Override)",
                    reasons = listOf("Verified Safe by User (Trusted Sender / Whitelisted)"),
                    isUserOverride = true
                )
            } else {
                item
            }
        }
        auditLogs = updatedList
        _eventsFlow.value = updatedList
        recalculateCounts(updatedList)
        activeAlert = updatedList.firstOrNull { it.id == event.id } ?: activeAlert?.takeIf { it.id != event.id }

        dao?.let { dbDao ->
            ioScope.launch {
                for (k in newKeys) {
                    dbDao.insertWhitelistKey(WhitelistEntryEntity(entryKey = k))
                }
                for (item in updatedList) {
                    if (item.id == event.id || (senderKey.isNotEmpty() && whitelistSenderKey(item.sender) == senderKey)) {
                        dbDao.updateByHash(
                            contentHash = item.contentHash,
                            title = item.title,
                            score = item.score,
                            severity = item.severity,
                            reasons = item.reasons,
                            time = item.time,
                            occurrenceCount = item.occurrenceCount,
                            isUserOverride = item.isUserOverride
                        )
                    }
                }
            }
        }
    }

    fun clearLogs() {
        auditLogs = emptyList()
        _eventsFlow.value = emptyList()
        blockedCount = 0
        highRiskCount = 0
        dao?.let { dbDao ->
            ioScope.launch {
                dbDao.clearAllEvents()
            }
        }
        persistPrefs()
    }

    private fun recalculateCounts(events: List<ThreatEvent>) {
        var blocked = 0
        var highRisk = 0
        for (item in events) {
            if (!item.isUserOverride) {
                if (item.score >= 50) {
                    blocked += item.occurrenceCount
                }
                if (item.score >= 80) {
                    highRisk += item.occurrenceCount
                }
            }
        }
        blockedCount = blocked
        highRiskCount = highRisk
    }

    private fun whitelistSenderKey(sender: String): String {
        val trimmed = sender.trim().lowercase()
        if (trimmed.isEmpty() || trimmed == "unknown" || trimmed == "inappscanner") return ""
        return "SENDER:$trimmed"
    }

    private fun currentTimestamp(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    private fun syncForegroundService(context: Context) {
        // No-op: ShieldForegroundService has been removed for Task 2.
    }

    private fun persistPrefs() {
        val sp = prefs ?: return
        val masterSnapshot = masterProtectionOn
        val smsSnapshot = smsShieldOn
        val linkSnapshot = linkGuardOn
        val onboardingSnapshot = onboardingCompleted
        val totalSnapshot = totalSmsIntercepted
        val blockedSnapshot = blockedCount
        val highSnapshot = highRiskCount
        val lastSnapshot = lastInterceptedAt
        val nextIdSnapshot = nextEventId

        ioScope.launch {
            sp.edit()
                .putBoolean(KEY_MASTER_ON, masterSnapshot)
                .putBoolean(KEY_SMS_SHIELD_ON, smsSnapshot)
                .putBoolean(KEY_LINK_GUARD_ON, linkSnapshot)
                .putBoolean(KEY_ONBOARDING_DONE, onboardingSnapshot)
                .putInt(KEY_TOTAL_SMS, totalSnapshot)
                .putInt(KEY_BLOCKED_COUNT, blockedSnapshot)
                .putInt(KEY_HIGH_RISK_COUNT, highSnapshot)
                .putString(KEY_LAST_INTERCEPTED, lastSnapshot)
                .putInt(KEY_NEXT_ID, nextIdSnapshot)
                .apply()
        }
    }

    private fun parseLegacyLogs(raw: String): List<ThreatEvent> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val reasonsArr = obj.optJSONArray("reasons")
                    val reasons = buildList {
                        if (reasonsArr != null) {
                            for (j in 0 until reasonsArr.length()) {
                                add(reasonsArr.optString(j))
                            }
                        }
                    }
                    val title = obj.optString("title", "")
                    val modality = obj.optString("modality", "SMS")
                    val sourceType = obj.optString("sourceType", "MANUAL")
                    val computedHash = obj.optString("contentHash", "").ifBlank {
                        PiiSanitizer.computeHash("$modality|$sourceType|${title.trim().lowercase()}")
                    }
                    add(
                        ThreatEvent(
                            id = obj.optInt("id", i + 1),
                            contentHash = computedHash,
                            title = title,
                            modality = modality,
                            score = obj.optInt("score", 0),
                            severity = obj.optString("severity", "SAFE"),
                            reasons = reasons,
                            time = obj.optString("time", ""),
                            sourceType = sourceType,
                            sender = obj.optString("sender", "Unknown"),
                            occurrenceCount = obj.optInt("occurrenceCount", 1).coerceAtLeast(1),
                            isUserOverride = obj.optBoolean("isUserOverride", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseLegacyWhitelist(raw: String): MutableSet<String> {
        return try {
            val arr = JSONArray(raw)
            linkedSetOf<String>().apply {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "")
                    if (item.isNotBlank()) add(item)
                }
            }
        } catch (_: Exception) {
            linkedSetOf()
        }
    }
}
