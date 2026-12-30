package com.example.myapplication.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.myapplication.AudioDecoder
import com.example.myapplication.PiiSanitizer
import com.example.myapplication.ThreatRepository
import com.example.myapplication.VoiceCallGuard
import com.example.myapplication.VoskTranscriber
import com.example.myapplication.domain.CallGuardAssessment
import com.example.myapplication.ui.components.CalmBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class CallGuardUiState {
    READY,
    LISTENING,
    ALERT
}

data class CallRecordingResult(
    val riskScore: Int,
    val severity: String,
    val action: String,
    val reasons: List<String>,
    val transcript: String,
    val offline: Boolean = false
)

@Composable
fun VoiceCallGuardScreen(
    sharedAudioUri: Uri? = null,
    onConsumeSharedAudioUri: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var callerInput by remember { mutableStateOf("") }
    var isEditingCaller by remember { mutableStateOf(false) }
    var callStateLabel by remember { mutableStateOf("IDLE") }
    var callTranscriptNotes by remember { mutableStateOf("") }
    var assessment by remember { mutableStateOf<CallGuardAssessment?>(null) }
    var uiState by remember { mutableStateOf(CallGuardUiState.READY) }

    var selectedAudioUri by remember { mutableStateOf<Uri?>(null) }
    var isAnalyzingRecording by remember { mutableStateOf(false) }
    var recordingResult by remember { mutableStateOf<CallRecordingResult?>(null) }

    var hasPhoneStatePerm by remember { mutableStateOf(true) }
    var hasAudioPerm by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        val (pPerm, aPerm) = withContext(Dispatchers.IO) {
            val phone = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
            val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            Pair(phone, audio)
        }
        hasPhoneStatePerm = pPerm
        hasAudioPerm = aPerm
    }

    val phonePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPhoneStatePerm = granted
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPerm = granted
    }

    fun analyzeCallRecordingFile(ctx: Context, uri: Uri) {
        isAnalyzingRecording = true
        recordingResult = null
        scope.launch(Dispatchers.IO) {
            val pcmBytes = AudioDecoder.decodeToPcm16kMono(ctx, uri)
            val transcript = if (pcmBytes != null) VoskTranscriber.transcribePcm(ctx, pcmBytes) else null

            if (!transcript.isNullOrBlank()) {
                val sanitizedTranscript = PiiSanitizer.sanitize(transcript)
                val maskedSender = PiiSanitizer.maskSender("Call Recording")
                val res = VoiceCallGuard.inspectCall(
                    incomingNumber = "Call Recording",
                    callStateLabel = "RECORDING",
                    spokenOrNotesTranscript = sanitizedTranscript,
                    isRecording = true
                )

                val recResult = CallRecordingResult(
                    riskScore = res.score,
                    severity = res.severity,
                    action = if (res.score >= 80) "BLOCK_CALL" else if (res.score >= 50) "WARN" else "ALLOW",
                    reasons = res.reasons,
                    transcript = sanitizedTranscript,
                    offline = true
                )

                withContext(Dispatchers.Main) {
                    recordingResult = recResult
                    callTranscriptNotes = sanitizedTranscript
                    isAnalyzingRecording = false
                    uiState = if (res.score >= 50) CallGuardUiState.ALERT else CallGuardUiState.READY
                }

                ThreatRepository.recordAnalysis(
                    sanitizedTitle = "Recording (${res.severity}): $sanitizedTranscript",
                    modality = "CALL",
                    score = res.score,
                    severity = res.severity,
                    reasons = res.reasons,
                    sourceType = "MANUAL",
                    sender = maskedSender,
                    triggerOverlay = true
                )
            } else {
                // Untranscribed recording or error: show NOT_CHECKED in grey, NEVER Safe!
                val fallbackResult = CallRecordingResult(
                    riskScore = -1,
                    severity = "NOT_CHECKED",
                    action = "NOT_CHECKED",
                    reasons = listOf("Recording not checked (transcription unavailable or failed)"),
                    transcript = "[Recording not checked]",
                    offline = true
                )

                withContext(Dispatchers.Main) {
                    recordingResult = fallbackResult
                    isAnalyzingRecording = false
                    uiState = CallGuardUiState.READY
                }

                ThreatRepository.recordAnalysis(
                    sanitizedTitle = "Call Recording (Not checked)",
                    modality = "CALL",
                    score = -1,
                    severity = "NOT_CHECKED",
                    reasons = listOf("Recording not checked (transcription unavailable or failed)"),
                    sourceType = "MANUAL",
                    sender = "Call Recording",
                    triggerOverlay = false
                )
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            selectedAudioUri = uri
            analyzeCallRecordingFile(context, uri)
        }
    }

    LaunchedEffect(sharedAudioUri) {
        if (sharedAudioUri != null) {
            selectedAudioUri = sharedAudioUri
            onConsumeSharedAudioUri()
            analyzeCallRecordingFile(context, sharedAudioUri)
        }
    }

    fun runEvaluationAndLog() {
        val res = VoiceCallGuard.inspectCall(
            incomingNumber = callerInput,
            callStateLabel = callStateLabel,
            spokenOrNotesTranscript = callTranscriptNotes,
            isRecording = false
        )
        assessment = res
        uiState = if (res.score >= 50) CallGuardUiState.ALERT else CallGuardUiState.READY
        scope.launch(Dispatchers.IO) {
            val sanitizedNotes = PiiSanitizer.sanitize(callTranscriptNotes)
            val maskedSender = PiiSanitizer.maskSender(res.callerLabel)
            val titleText = if (sanitizedNotes.isNotBlank()) "Call ($maskedSender): $sanitizedNotes" else "Call ($maskedSender)"
            ThreatRepository.recordAnalysis(
                sanitizedTitle = titleText,
                modality = "CALL",
                score = res.score,
                severity = res.severity,
                reasons = res.reasons,
                sourceType = "MANUAL",
                sender = maskedSender,
                triggerOverlay = true
            )
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        try {
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val spoken = matches?.firstOrNull().orEmpty().trim()
                if (spoken.isNotBlank()) {
                    callTranscriptNotes = spoken
                    runEvaluationAndLog()
                } else {
                    uiState = CallGuardUiState.READY
                    Toast.makeText(context, "No speech detected", Toast.LENGTH_SHORT).show()
                }
            } else {
                uiState = CallGuardUiState.READY
            }
        } catch (_: Exception) {
            uiState = CallGuardUiState.READY
        }
    }

    var lastProcessedCallKey by remember { mutableStateOf("") }
    var lastCallLoggedTime by remember { mutableLongStateOf(0L) }

    DisposableEffect(hasPhoneStatePerm, ThreatRepository.masterProtectionOn) {
        if (!hasPhoneStatePerm || !ThreatRepository.masterProtectionOn) {
            onDispose {}
        } else {
            val unregister = VoiceCallGuard.registerCallListener(context) { state, incoming ->
                val currentNum = incoming ?: callerInput
                val eventKey = "$state|$currentNum"
                val now = System.currentTimeMillis()

                if (state != callStateLabel) {
                    callStateLabel = state
                }
                if (!incoming.isNullOrBlank() && incoming != callerInput) {
                    callerInput = incoming
                }

                if (state == "RINGING" || state == "ACTIVE / OFFHOOK") {
                    if (eventKey != lastProcessedCallKey || (now - lastCallLoggedTime) > 3000L) {
                        lastProcessedCallKey = eventKey
                        lastCallLoggedTime = now

                        val liveEval = VoiceCallGuard.inspectCall(
                            incomingNumber = currentNum,
                            callStateLabel = state,
                            spokenOrNotesTranscript = callTranscriptNotes,
                            isRecording = false
                        )
                        assessment = liveEval
                        if (liveEval.score >= 50) {
                            uiState = CallGuardUiState.ALERT
                            scope.launch(Dispatchers.IO) {
                                val maskedCaller = PiiSanitizer.maskSender(liveEval.callerLabel)
                                val sanitizedNotes = PiiSanitizer.sanitize(callTranscriptNotes)
                                val titleText = if (sanitizedNotes.isNotBlank()) "Call ($maskedCaller): $sanitizedNotes" else "Call ($maskedCaller): ${liveEval.reasons.firstOrNull() ?: state}"
                                ThreatRepository.recordAnalysis(
                                    sanitizedTitle = titleText,
                                    modality = "CALL",
                                    score = liveEval.score,
                                    severity = liveEval.severity,
                                    reasons = liveEval.reasons,
                                    sourceType = "LIVE_CALL",
                                    sender = maskedCaller,
                                    triggerOverlay = true
                                )
                            }
                        }
                    }
                }
            }
            onDispose { unregister?.invoke() }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Audio Call Recording File Picker & Analysis Card
        item(key = "audio_recording_picker", contentType = "audio_picker") {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.AudioFile, contentDescription = "Audio File", tint = AppShieldAccent, modifier = Modifier.size(20.dp))
                        Text("Call Recording Analysis", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                    }

                    Text(
                        text = "Upload or share a call recording audio file (.wav, .mp3, .m4a, .ogg) to inspect for vishing fraud.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = { audioPickerLauncher.launch("audio/*") },
                        colors = ButtonDefaults.buttonColors(containerColor = AppShieldAccent, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text(
                                text = if (isAnalyzingRecording) "Analyzing Call Recording..." else "Select Call Recording (Audio)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    if (isAnalyzingRecording) {
                        ScanningIndicator("Analyzing call recording payload...")
                    }

                    recordingResult?.let { res ->
                        val resColor = colorForScore(res.riskScore)
                        Surface(
                            color = resColor.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, resColor.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        RiskRing(score = res.riskScore)
                                        Column {
                                            Text(
                                                text = if (res.riskScore >= 80) "DANGER: SCAM CALL RECORDING" else if (res.riskScore >= 50) "SUSPICIOUS CALL RECORDING" else if (res.riskScore >= 0) "NO SCAM SIGNS HEARD (words may be missed)" else "RECORDING NOT CHECKED",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = resColor
                                            )
                                            Text(
                                                text = "Action: ${res.action}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    CalmBadge(
                                        text = if (res.severity == "SAFE") "NO WARNING" else res.severity,
                                        containerColor = resColor.copy(alpha = 0.2f),
                                        contentColor = resColor
                                    )
                                }

                                Text("Vishing Risk Signals & Reasons:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                res.reasons.forEach { r ->
                                    Text("• ${plainLanguageReason(r)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text("Transcribed Audio:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppShieldAccent)
                                        Text(text = res.transcript, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "voice_call_guard_content", contentType = "voice_call_guard") {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header & Caller Chip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Voice Call & Vishing Guard",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        // State pill
                        Surface(
                            color = when (uiState) {
                                CallGuardUiState.ALERT -> AppHighRiskRed.copy(alpha = 0.15f)
                                CallGuardUiState.LISTENING -> AppShieldAccent.copy(alpha = 0.15f)
                                CallGuardUiState.READY -> AppSafeGreen.copy(alpha = 0.15f)
                            },
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = uiState.name,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = when (uiState) {
                                    CallGuardUiState.ALERT -> AppHighRiskRed
                                    CallGuardUiState.LISTENING -> AppShieldAccent
                                    CallGuardUiState.READY -> AppSafeGreen
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    // Caller Chip with "Edit caller" option
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.Phone, contentDescription = null, tint = AppShieldAccent, modifier = Modifier.size(16.dp))
                                    Text("Caller: $callerInput", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!hasPhoneStatePerm) {
                                        TextButton(onClick = { phonePermLauncher.launch(Manifest.permission.READ_PHONE_STATE) }) {
                                            Text("Grant Perm", fontSize = 11.sp, color = AppSuspiciousAmber, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    TextButton(onClick = { isEditingCaller = !isEditingCaller }) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(12.dp))
                                            Text(if (isEditingCaller) "Done" else "Edit caller", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = isEditingCaller) {
                                OutlinedTextField(
                                    value = callerInput,
                                    onValueChange = { callerInput = it },
                                    label = { Text("Caller Number / ID", fontSize = 11.sp) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                )
                            }
                        }
                    }

                    // Pulsing Mic Orb
                    PulsingMicOrb(
                        isListening = uiState == CallGuardUiState.LISTENING,
                        onClick = {
                            if (hasAudioPerm) {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak call statement or vishing phrase...")
                                }
                                if (context.packageManager.queryIntentActivities(intent, 0).isNotEmpty()) {
                                    uiState = CallGuardUiState.LISTENING
                                    try {
                                        speechLauncher.launch(intent)
                                    } catch (e: ActivityNotFoundException) {
                                        uiState = CallGuardUiState.READY
                                        Toast.makeText(context, "Speech recognition is not available on this device", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        uiState = CallGuardUiState.READY
                                        Toast.makeText(context, "Voice input error: ${e.message}", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    uiState = CallGuardUiState.READY
                                    Toast.makeText(context, "Speech recognition app not available on this device", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    )

                    Text(
                        text = if (uiState == CallGuardUiState.LISTENING) "Listening live for vishing keywords..." else "Tap mic orb to start live voice analysis",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Transcript with Risky Phrase Highlighting
                    OutlinedTextField(
                        value = callTranscriptNotes,
                        onValueChange = {
                            callTranscriptNotes = it
                            assessment = null; uiState = CallGuardUiState.READY
                        },
                        label = { Text("Call Transcript / Notes") },
                        placeholder = { Text("e.g. Caller claims customs officer and demands immediate OTP or AnyDesk access...") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (callTranscriptNotes.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Live Keyword Highlight Preview:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppShieldAccent)
                                HighlightedTranscriptText(text = callTranscriptNotes)
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                callerInput = "+91 98765 43210"
                                callTranscriptNotes = "Caller claims customs officer and demands immediate OTP and AnyDesk remote access."
                                runEvaluationAndLog()
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Sample Vishing", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                        }

                        Button(
                            onClick = { runEvaluationAndLog() },
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Evaluate Call", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Assessment Result
                    assessment?.let { res ->
                        RiskGaugeCard(
                            score = res.score,
                            severity = res.severity,
                            reasons = res.reasons,
                            offline = true
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)

                    // Concise Note at Bottom
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(
                            text = "Voice typing uses your phone's speech service, which may process audio online.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private val RISKY_CALL_KEYWORDS = setOf("otp", "customs", "arrest", "anydesk", "quicksupport", "police", "kyc", "bank", "account", "suspended", "transfer", "cbi", "money")
private val CLEAN_WORD_REGEX = Regex("[^a-z0-9]")

@Composable
fun PulsingMicOrb(isListening: Boolean, onClick: () -> Unit) {
    val infiniteTransition = rememberInfiniteTransition(label = "MicOrbPulseTransition")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "OrbScale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(72.dp)
            .padding(4.dp)
    ) {
        if (isListening) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(AppHighRiskRed.copy(alpha = 0.25f))
            )
        }
        Surface(
            color = if (isListening) AppHighRiskRed else AppShieldAccent,
            shape = CircleShape,
            modifier = Modifier
                .size(56.dp)
                .clickable { onClick() }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isListening) Icons.Default.Mic else Icons.Default.MicNone,
                    contentDescription = "Voice Input",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}

@Composable
fun HighlightedTranscriptText(text: String) {
    val annotated = remember(text) {
        buildAnnotatedString {
            val words = text.split(" ")
            words.forEachIndexed { idx, word ->
                val cleanWord = word.lowercase().replace(CLEAN_WORD_REGEX, "")
                val isRisky = RISKY_CALL_KEYWORDS.contains(cleanWord)
                if (isRisky) {
                    withStyle(style = SpanStyle(color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)) {
                        append(word)
                    }
                } else {
                    append(word)
                }
                if (idx < words.size - 1) append(" ")
            }
        }
    }

    Text(
        text = annotated,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurface
    )
}
