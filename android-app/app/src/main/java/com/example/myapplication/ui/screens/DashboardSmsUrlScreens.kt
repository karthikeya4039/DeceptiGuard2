package com.example.myapplication.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.myapplication.PiiSanitizer
import com.example.myapplication.ThreatAnalyzer
import com.example.myapplication.ThreatRepository
import com.example.myapplication.domain.LinkScanItem
import com.example.myapplication.domain.ThreatEvent
import com.example.myapplication.ui.components.CalmBadge
import com.example.myapplication.ui.components.CalmButton
import com.example.myapplication.ui.components.CalmCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DashboardScreen(
    permissionsGranted: Boolean,
    batteryOptimizationIgnored: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onNavigateTab: (Int) -> Unit,
    onOpenScannerTab: (Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current

    // Smart clipboard detection with host extraction
    var clipboardLink by remember { mutableStateOf<String?>(null) }
    var clipboardHost by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val clipText = clipboardManager.getText()?.text?.toString()?.trim().orEmpty()
            val found = PiiSanitizer.extractUrls(clipText).firstOrNull()
            if (found != null) {
                val hostStr = try {
                    Uri.parse(found).host ?: found
                } catch (_: Exception) {
                    found
                }
                withContext(Dispatchers.Main) {
                    clipboardLink = found
                    clipboardHost = hostStr
                }
            }
        }
    }

    // Shield animated pulsing scale
    val infiniteTransition = rememberInfiniteTransition(label = "ShieldPulseTransition")
    val shieldScaleState = infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ShieldScale"
    )

    // Cache Hero Navy Gradient Brush allocation
    val heroGradient = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0xFF0A192F), Color(0xFF12305A))
        )
    }

    // Summary Metrics Derivation: Cached in remember block
    val auditLogs = ThreatRepository.auditLogs
    val totalSms = ThreatRepository.totalSmsIntercepted
    val repoBlocked = ThreatRepository.blockedCount
    val repoHighRisk = ThreatRepository.highRiskCount

    val (totalChecked, blockedCount, highRiskCount) = remember(auditLogs, totalSms, repoBlocked, repoHighRisk) {
        val checked = maxOf(
            auditLogs.sumOf { it.occurrenceCount },
            totalSms
        )
        val blocked = repoBlocked.coerceAtMost(checked)
        val highRisk = repoHighRisk.coerceAtMost(blocked)
        Triple(checked, blocked, highRisk)
    }

    val bgPrimary = MaterialTheme.colorScheme.background
    val bgVariant = MaterialTheme.colorScheme.surfaceVariant

    val backgroundGradient = remember(bgPrimary, bgVariant) {
        Brush.verticalGradient(
            colors = listOf(
                bgPrimary,
                bgVariant.copy(alpha = 0.4f),
                bgPrimary
            )
        )
    }

    val recent = remember(auditLogs) { auditLogs.take(3) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundGradient),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Protection Status Hero Card
        item(key = "navy_hero", contentType = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                    .background(heroGradient)
                    .padding(20.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF3B82F6).copy(alpha = 0.25f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = "Protection Shield",
                                    tint = Color(0xFF60A5FA),
                                    modifier = Modifier
                                        .size(26.dp)
                                        .graphicsLayer {
                                            val s = if (ThreatRepository.masterProtectionOn) shieldScaleState.value else 1.0f
                                            scaleX = s
                                            scaleY = s
                                        }
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                val isSmsActive = permissionsGranted && ThreatRepository.masterProtectionOn && ThreatRepository.smsShieldOn
                                Text(
                                    text = if (isSmsActive) "SMS protection active" else if (!permissionsGranted) "SMS Permission Required" else "Protection is paused",
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (isSmsActive) "Real-time on-device scam detection" else if (!permissionsGranted) "Grant SMS permission to enable protection" else "Protection toggle disabled",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Switch(
                            checked = ThreatRepository.masterProtectionOn,
                            onCheckedChange = { ThreatRepository.setMasterProtection(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = Color(0xFF10B981),
                                uncheckedThumbColor = Color(0xFF94A3B8),
                                uncheckedTrackColor = Color(0xFF1E293B)
                            )
                        )
                    }

                    if (!ThreatRepository.masterProtectionOn) {
                        Surface(
                            color = Color(0xFFEF4444).copy(alpha = 0.2f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.35f)),
                            modifier = Modifier.clickable {
                                ThreatRepository.setMasterProtection(context, true)
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Protection is currently paused", color = Color.White, fontSize = 12.sp)
                                Button(
                                    onClick = {
                                        ThreatRepository.setMasterProtection(context, true)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981), contentColor = Color.White),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Resume", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Threat count badge
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = Color.White.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                        ) {
                            Text(
                                text = "$blockedCount threats flagged",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. 3 Summary Tiles
        item(key = "summary_tiles", contentType = "summary") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SummaryTile(
                    title = "Checked",
                    count = totalChecked.toString(),
                    subtitle = "Messages",
                    modifier = Modifier.weight(1f)
                )
                SummaryTile(
                    title = "Flagged",
                    count = blockedCount.toString(),
                    subtitle = "Threats",
                    modifier = Modifier.weight(1f)
                )
                SummaryTile(
                    title = "High-Risk",
                    count = highRiskCount.toString(),
                    subtitle = "Flagged",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Quick Actions Row
        item(key = "quick_actions", contentType = "quick_actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Quick Actions",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QuickActionCard(
                        icon = Icons.Default.Link,
                        label = "Paste Link",
                        onClick = { onOpenScannerTab(0) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionCard(
                        icon = Icons.Default.Image,
                        label = "Scan Image",
                        onClick = { onOpenScannerTab(2) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionCard(
                        icon = Icons.Default.CenterFocusStrong,
                        label = "Start Lens",
                        onClick = {
                            if (android.provider.Settings.canDrawOverlays(context)) {
                                val intent = Intent(context, com.example.myapplication.FloatingScannerService::class.java).apply {
                                    action = com.example.myapplication.FloatingScannerService.ACTION_SHOW_OVERLAY
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    ContextCompat.startForegroundService(context, intent)
                                } else {
                                    context.startService(intent)
                                }
                                Toast.makeText(context, "Floating Lens Overlay Started", Toast.LENGTH_SHORT).show()
                            } else {
                                val intent = Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                Toast.makeText(context, "Please grant 'Display over other apps' permission", Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Smart Clipboard Banner
        clipboardLink?.let { copiedUrl ->
            item(key = "clipboard_banner", contentType = "clipboard_banner") {
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Scan copied link from ${clipboardHost ?: "clipboard"}?",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = copiedUrl,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = {
                                    clipboardLink = null
                                    onOpenScannerTab(0)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Inspect", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // 4. Recent Activity Header
        item(key = "recent_activity_header", contentType = "recent_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recent Activity",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onNavigateTab(3) }) {
                    Text("See all", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // 5. Recent Activity Items (Recycled individually via items)
        if (recent.isEmpty()) {
            item(key = "recent_empty", contentType = "recent_empty") {
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    CalmCard {
                        Text(
                            text = "No recent threat activity recorded.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(recent, key = { it.id }, contentType = { "recent_item" }) { event ->
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    RecentActivityItem(event = event)
                }
            }
        }
    }
}

@Composable
private fun HealthCheckDetailItem(label: String, status: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(status, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF10B981))
    }
}

@Composable
fun RiskRing(score: Int, isOverride: Boolean = false, modifier: Modifier = Modifier) {
    val color = colorForScore(score, isOverride)
    val animatedProgress by animateFloatAsState(
        targetValue = (score.coerceIn(0, 100)) / 100f,
        animationSpec = tween(600),
        label = "RiskProgress"
    )
    Box(contentAlignment = Alignment.Center, modifier = modifier.size(68.dp)) {
        CircularProgressIndicator(
            progress = { 1f },
            color = color.copy(alpha = 0.18f),
            strokeWidth = 6.dp,
            modifier = Modifier.fillMaxSize()
        )
        CircularProgressIndicator(
            progress = { animatedProgress },
            color = color,
            strokeWidth = 6.dp,
            modifier = Modifier.fillMaxSize()
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (isOverride) "SAFE" else "$score",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = color
            )
            Text(
                text = "/ 100",
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ScanningIndicator(message: String = "Analyzing link payload...") {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(24.dp)
            )
            Column {
                Text(message, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("Checking domain heuristics, SSL, and threat feeds...", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ScanHubScreen(
    initialSubTab: Int = 0,
    pendingSharedSms: String = "",
    onConsumePendingSms: () -> Unit = {},
    pendingSharedUrl: String = "",
    onConsumePendingUrl: () -> Unit = {},
    pendingSharedAudioUri: Uri? = null,
    onConsumePendingAudioUri: () -> Unit = {}
) {
    var subTab by remember { mutableIntStateOf(initialSubTab) }

    LaunchedEffect(initialSubTab) {
        subTab = initialSubTab
    }

    val scanTabs = remember {
        listOf(
            "Link Guard" to Icons.Default.Link,
            "SMS Sandbox" to Icons.Default.Message,
            "Image & QR" to Icons.Default.QrCode,
            "Call Guard" to Icons.Default.Phone
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = subTab,
            containerColor = MaterialTheme.colorScheme.surface,
            edgePadding = 16.dp
        ) {
            scanTabs.forEachIndexed { index, (title, icon) ->
                Tab(
                    selected = subTab == index,
                    onClick = { subTab = index },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(title, fontSize = 12.sp, fontWeight = if (subTab == index) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                )
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            when (subTab) {
                0 -> UrlScreen(sharedUrl = pendingSharedUrl, onConsumeSharedUrl = onConsumePendingUrl)
                1 -> SmsScreen(initialText = pendingSharedSms, onConsumeInitialText = onConsumePendingSms)
                2 -> ImageQrScannerScreen()
                else -> VoiceCallGuardScreen(sharedAudioUri = pendingSharedAudioUri, onConsumeSharedAudioUri = onConsumePendingAudioUri)
            }
        }
    }
}

@Composable
fun UrlScreen(
    sharedUrl: String = "",
    onConsumeSharedUrl: () -> Unit = {}
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var urlInput by remember { mutableStateOf("") }
    var clipboardCandidate by remember { mutableStateOf<String?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<LinkScanItem>>(emptyList()) }

    fun refreshClipboardOffer() {
        scope.launch(Dispatchers.IO) {
            val clipText = clipboardManager.getText()?.text?.toString()?.trim().orEmpty()
            val found = PiiSanitizer.extractUrls(clipText).firstOrNull()
            val candidate = if (found != null && found != urlInput.trim()) found else null
            withContext(Dispatchers.Main) {
                clipboardCandidate = candidate
            }
        }
    }

    LaunchedEffect(sharedUrl) {
        if (sharedUrl.isNotBlank()) {
            val extracted = PiiSanitizer.extractUrls(sharedUrl).firstOrNull() ?: sharedUrl.trim()
            urlInput = extracted
            onConsumeSharedUrl()
            isScanning = true
            scope.launch(Dispatchers.IO) {
                try {
                    val res = ThreatAnalyzer.analyzeLink(extracted)
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = extracted,
                        modality = "URL",
                        score = res.score,
                        severity = res.severity,
                        reasons = res.reasons,
                        sourceType = "MANUAL",
                        sender = "SharedLink",
                        triggerOverlay = true
                    )
                    withContext(Dispatchers.Main) {
                        results = listOf(LinkScanItem(extracted, res.score, res.severity, res.reasons, res.offline))
                    }
                } catch (_: Exception) {
                } finally {
                    withContext(Dispatchers.Main) {
                        isScanning = false
                    }
                }
            }
        } else {
            refreshClipboardOffer()
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "url_input_card", contentType = "url_input") {
            CalmCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Link & URL Guard", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = {
                        clipboardManager.getText()?.text?.let { urlInput = it.toString().trim() }
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Paste URL", modifier = Modifier.size(14.dp))
                            Text("Paste", fontSize = 12.sp)
                        }
                    }
                }

                clipboardCandidate?.let { copiedUrl ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Scan copied link?", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                Text(copiedUrl, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    urlInput = copiedUrl
                                    clipboardCandidate = null
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Use Link", fontSize = 11.sp)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("Enter or paste a URL to inspect...", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    singleLine = true
                )

                CalmButton(
                    text = if (isScanning) "Inspecting Link..." else "Scan Link",
                    onClick = {
                        if (urlInput.isBlank() || isScanning) return@CalmButton
                        isScanning = true
                        val links = PiiSanitizer.extractUrls(urlInput).ifEmpty { listOf(urlInput.trim()) }
                        scope.launch(Dispatchers.IO) {
                            try {
                                val scanned = links.map { link ->
                                    val r = ThreatAnalyzer.analyzeLink(link)
                                    ThreatRepository.recordAnalysis(
                                        sanitizedTitle = link,
                                        modality = "URL",
                                        score = r.score,
                                        severity = r.severity,
                                        reasons = r.reasons,
                                        sourceType = "MANUAL",
                                        sender = "LinkGuard",
                                        triggerOverlay = true
                                    )
                                    LinkScanItem(link, r.score, r.severity, r.reasons, r.offline)
                                }
                                withContext(Dispatchers.Main) {
                                    results = scanned
                                }
                            } catch (_: Exception) {
                            } finally {
                                withContext(Dispatchers.Main) {
                                    isScanning = false
                                }
                            }
                        }
                    },
                    enabled = !isScanning
                )

                if (isScanning) {
                    ScanningIndicator("Analyzing URL domain heuristics...")
                }

                if (results.isEmpty() && !isScanning) {
                    EmptyStateCard(
                        title = "No URLs scanned yet",
                        subtitle = "Paste a link or share text from any app or browser to inspect."
                    )
                }
            }
        }

        if (results.isNotEmpty()) {
            items(results, key = { it.url }, contentType = { "url_anatomy" }) { item ->
                UrlAnatomyCard(item = item)
            }
        }
    }
}

private val SHORTENER_DOMAINS = setOf("bit.ly", "t.co", "goo.gl", "tinyurl.com", "ow.ly", "is.gd")
private val SUSPICIOUS_IP_REGEX = Regex("^[0-9.]+$")

private data class AnatomyData(
    val scheme: String,
    val host: String,
    val path: String,
    val isHttps: Boolean,
    val isShortener: Boolean,
    val isSuspiciousTld: Boolean,
    val hasApk: Boolean,
    val hasKycLogin: Boolean
)

@Composable
fun UrlAnatomyCard(item: LinkScanItem) {
    val parsedData = remember(item.url) {
        val uri = try { java.net.URI(item.url) } catch (_: Exception) { null }
        val s = uri?.scheme?.uppercase() ?: "HTTP"
        val h = uri?.host ?: item.url
        val p = uri?.path.orEmpty()
        val https = s == "HTTPS"
        val shortener = SHORTENER_DOMAINS.any { h.contains(it) }
        val suspicious = h.endsWith(".xyz") || h.endsWith(".top") || h.endsWith(".buzz") || h.matches(SUSPICIOUS_IP_REGEX)
        val apk = p.contains(".apk") || p.contains("app")
        val kyc = p.contains("kyc") || p.contains("login") || p.contains("update")
        AnatomyData(s, h, p, https, shortener, suspicious, apk, kyc)
    }

    val scheme = parsedData.scheme
    val host = parsedData.host
    val path = parsedData.path
    val isHttps = parsedData.isHttps
    val isShortener = parsedData.isShortener
    val isSuspiciousTld = parsedData.isSuspiciousTld
    val hasApk = parsedData.hasApk
    val hasKycLogin = parsedData.hasKycLogin

    val c = colorForScore(item.score)
    var showDangerousWarning by remember { mutableStateOf(false) }
    var isEvidenceExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, c.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // VerdictCard Layout with RiskRing
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    RiskRing(score = item.score)
                    Column {
                        Text(
                            text = if (item.score >= 80) "CRITICAL PHISHING LINK" else if (item.score >= 50) "SUSPICIOUS LINK DETECTED" else "SAFE LINK VERIFIED",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = c
                        )
                        Text(
                            text = plainLanguageReason(item.reasons.firstOrNull() ?: "Domain evaluation complete"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (item.offline) {
                    Surface(
                        color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "Offline Mode",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFD97706),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), thickness = 1.dp)

            // Color-Coded Anatomy Breakdown
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Color-Coded URL Anatomy Breakdown:", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Scheme
                    Surface(
                        color = (if (isHttps) Color(0xFF10B981) else Color(0xFFEF4444)).copy(alpha = 0.12f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(scheme, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (isHttps) Color(0xFF10B981) else Color(0xFFEF4444), modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    Text("://", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // Host
                    Surface(
                        color = (if (isShortener || isSuspiciousTld) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary).copy(alpha = 0.12f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(host, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (isShortener || isSuspiciousTld) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    if (path.isNotBlank()) {
                        Surface(
                            color = (if (hasApk || hasKycLogin) Color(0xFFEF4444) else MaterialTheme.colorScheme.secondary).copy(alpha = 0.12f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(path, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (hasApk || hasKycLogin) Color(0xFFEF4444) else MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                }
            }

            // Expandable Technical Evidence List
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isEvidenceExpanded = !isEvidenceExpanded }
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Technical Evidence & Signals", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Icon(
                            imageVector = if (isEvidenceExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = "Expand Technical Evidence",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    AnimatedVisibility(visible = isEvidenceExpanded) {
                        Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item.reasons.forEach { r ->
                                Text("• ${plainLanguageReason(r)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Raw URL: ${item.url}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Actions: Copy Link, Don't Open / Open, Mark Safe
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(item.url))
                        Toast.makeText(context, "Link copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Copy", fontSize = 11.sp)
                }

                Button(
                    onClick = {
                        if (item.score >= 50) {
                            showDangerousWarning = true
                        } else {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                            } catch (_: Exception) {}
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (item.score >= 50) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1.2f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(if (item.score >= 50) "Risky / Don't Open" else "Open Link", fontSize = 11.sp, color = Color.White)
                }

                OutlinedButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            try {
                                ThreatRepository.recordAnalysis(
                                    sanitizedTitle = item.url,
                                    modality = "URL",
                                    score = 0,
                                    severity = "SAFE (Override)",
                                    reasons = listOf("Verified Safe by User (Whitelisted)"),
                                    sourceType = "MANUAL",
                                    sender = "LinkGuard"
                                )
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, "Marked as safe in whitelist", Toast.LENGTH_SHORT).show()
                                }
                            } catch (_: Exception) {}
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Mark Safe", fontSize = 11.sp)
                }
            }
        }
    }

    if (showDangerousWarning) {
        AlertDialog(
            onDismissRequest = { showDangerousWarning = false },
            title = { Text("⚠️ High-Risk Link Warning") },
            text = { Text("This URL scored ${item.score}/100 and has been flagged for phishing or malware risks (${item.reasons.firstOrNull() ?: "Suspicious indicators"}). Opening this link may expose your credentials.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDangerousWarning = false
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                        } catch (_: Exception) {}
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) {
                    Text("Proceed Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDangerousWarning = false }) {
                    Text("Cancel & Stay Safe")
                }
            }
        )
    }
}

@Composable
fun SmsScreen(
    initialText: String = "",
    onConsumeInitialText: () -> Unit = {}
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var inputText by remember { mutableStateOf("") }
    var isScanning by remember { mutableStateOf(false) }
    var lastAnalysis by remember { mutableStateOf<ThreatAnalyzer.Analysis?>(null) }
    var extractedLinks by remember { mutableStateOf<List<LinkScanItem>>(emptyList()) }

    LaunchedEffect(initialText) {
        if (initialText.isNotBlank()) {
            inputText = initialText
            onConsumeInitialText()
        }
    }

    val sanitizedPreview = remember(inputText) {
        if (inputText.isBlank()) "" else PiiSanitizer.sanitize(inputText)
    }
    val telemetry = remember(inputText) {
        PiiSanitizer.detectTelemetryCounts(inputText)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "sms_input_card", contentType = "sms_input") {
            CalmCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("SMS & Payload Sandbox", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Row {
                        TextButton(onClick = {
                            clipboardManager.getText()?.text?.let { inputText = it.toString() }
                        }) {
                            Text("Paste", fontSize = 12.sp)
                        }
                        if (inputText.isNotEmpty()) {
                            TextButton(onClick = {
                                inputText = ""
                                lastAnalysis = null
                                extractedLinks = emptyList()
                            }) {
                                Text("Clear", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                Text("Try an example:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SuggestionChip(
                        onClick = { inputText = "URGENT: Your SBI KYC is blocked. Click http://bit.ly/kyc or share OTP 918273." },
                        label = { Text("KYC phishing", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                    )
                    SuggestionChip(
                        onClick = { inputText = "Your parcel is waiting at http://192.168.1.1/track. Download app to claim reward." },
                        label = { Text("Numeric domain", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                    )
                    SuggestionChip(
                        onClick = { inputText = "Your HDFC Bank netbanking OTP is 849201. Do not share with anyone." },
                        label = { Text("Safe bank", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Paste SMS message or text containing links...", fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    maxLines = 4
                )

                if (inputText.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val urls = telemetry["urls"] ?: 0
                        val phones = telemetry["phones"] ?: 0
                        val otps = telemetry["otps"] ?: 0
                        val urgency = telemetry["urgency"] ?: 0
                        TelemetryBadge("Links: $urls", urls > 0, MaterialTheme.colorScheme.primary)
                        TelemetryBadge("Phones: $phones", phones > 0, Color(0xFFF59E0B))
                        TelemetryBadge("OTP Cues: $otps", otps > 0, Color(0xFFEF4444))
                        TelemetryBadge("Urgency: $urgency", urgency > 0, Color(0xFFEF4444))
                    }
                }

                if (sanitizedPreview.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Sanitized Preview (What Leaves the Phone)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(text = sanitizedPreview, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                CalmButton(
                    text = if (isScanning) "Analyzing SMS Payload..." else "Scan SMS Payload",
                    onClick = {
                        if (inputText.isBlank() || isScanning) return@CalmButton
                        isScanning = true
                        val linksInText = PiiSanitizer.extractUrls(inputText)
                        scope.launch(Dispatchers.IO) {
                            try {
                                val res = ThreatAnalyzer.analyze("InAppScanner", sanitizedPreview)
                                val perLink = linksInText.map { link ->
                                    val lRes = ThreatAnalyzer.analyzeLink(link)
                                    LinkScanItem(link, lRes.score, lRes.severity, lRes.reasons, lRes.offline)
                                }
                                ThreatRepository.recordAnalysis(
                                    sanitizedTitle = sanitizedPreview,
                                    modality = if (linksInText.isNotEmpty() && inputText.trim() in linksInText) "URL" else "SMS",
                                    score = res.score,
                                    severity = res.severity,
                                    reasons = res.reasons,
                                    sourceType = "MANUAL",
                                    sender = "InAppScanner",
                                    triggerOverlay = true
                                )
                                withContext(Dispatchers.Main) {
                                    lastAnalysis = res
                                    extractedLinks = perLink
                                }
                            } catch (_: Exception) {
                            } finally {
                                withContext(Dispatchers.Main) {
                                    isScanning = false
                                }
                            }
                        }
                    },
                    enabled = !isScanning
                )

                lastAnalysis?.let { res ->
                    SmsResultCard(
                        analysis = res,
                        rawText = inputText,
                        onClear = {
                            lastAnalysis = null
                            extractedLinks = emptyList()
                            inputText = ""
                        }
                    )
                }
            }
        }

        if (extractedLinks.isNotEmpty()) {
            item(key = "extracted_links_header", contentType = "header") {
                Text("Extracted Links Breakdown (${extractedLinks.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            items(extractedLinks, key = { it.url }, contentType = { "url_anatomy" }) { item ->
                UrlAnatomyCard(item = item)
            }
        }
    }
}

@Composable
fun SmsResultCard(
    analysis: ThreatAnalyzer.Analysis,
    rawText: String,
    onClear: () -> Unit
) {
    val c = colorForScore(analysis.score)
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var isEvidenceExpanded by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, c.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    RiskRing(score = analysis.score)
                    Column {
                        Text(
                            text = if (analysis.score >= 80) "HIGH RISK PHISHING SMS" else if (analysis.score >= 50) "SUSPICIOUS MESSAGE" else "SAFE TRANSACTIONAL SMS",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = c
                        )
                        Text(
                            text = plainLanguageReason(analysis.reasons.firstOrNull() ?: "Message verified"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), thickness = 1.dp)

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isEvidenceExpanded = !isEvidenceExpanded }
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Technical & Telemetry Evidence", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Icon(
                            imageVector = if (isEvidenceExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = "Expand Technical Evidence",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    AnimatedVisibility(visible = isEvidenceExpanded) {
                        Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val telemetry = PiiSanitizer.detectTelemetryCounts(rawText)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val urls = telemetry["urls"] ?: 0
                                val phones = telemetry["phones"] ?: 0
                                val otps = telemetry["otps"] ?: 0
                                val urgency = telemetry["urgency"] ?: 0
                                TelemetryBadge("Links: $urls", urls > 0, MaterialTheme.colorScheme.primary)
                                TelemetryBadge("Phones: $phones", phones > 0, Color(0xFFF59E0B))
                                TelemetryBadge("OTP Cues: $otps", otps > 0, Color(0xFFEF4444))
                                TelemetryBadge("Urgency: $urgency", urgency > 0, Color(0xFFEF4444))
                            }
                            analysis.reasons.forEach { r ->
                                Text("• ${plainLanguageReason(r)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val report = "DeceptiGuard SMS Threat Report\nSeverity: ${analysis.severity} (${analysis.score}/100)\nReasons:\n${analysis.reasons.joinToString("\n") { "• $it" }}"
                        clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(report))
                        Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Copy Report", fontSize = 11.sp)
                }
                Button(
                    onClick = onClear,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Clear", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
fun SummaryTile(title: String, count: String, subtitle: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(count, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MaterialTheme.colorScheme.primary)
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun QuickActionCard(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
        modifier = modifier.clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
fun RecentActivityItem(event: ThreatEvent) {
    val c = colorForScore(event.score, event.isUserOverride)
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(c.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (event.modality) {
                        "SMS" -> Icons.Default.Message
                        "URL" -> Icons.Default.Link
                        "QR" -> Icons.Default.QrCode
                        "OCR" -> Icons.Default.TextFields
                        "CALL" -> Icons.Default.Phone
                        else -> Icons.Default.Security
                    },
                    contentDescription = event.modality,
                    tint = c,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                val displayTitle = remember(event.title) {
                    event.title.split("\u200B").firstOrNull().orEmpty().trim().removeSurrounding("\"")
                }
                Text(
                    text = displayTitle.take(50),
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Text("${event.sender} • ${event.modality}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CalmBadge(text = if (event.isUserOverride) "SAFE" else if (event.score < 0 || event.severity == "NOT_CHECKED") "NOT CHECKED" else event.severity, containerColor = c.copy(alpha = 0.12f), contentColor = c)
        }
    }
}
