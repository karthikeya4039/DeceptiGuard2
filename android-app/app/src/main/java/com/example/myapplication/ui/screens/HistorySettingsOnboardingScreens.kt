package com.example.myapplication.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.FloatingScannerService
import com.example.myapplication.ThreatRepository
import com.example.myapplication.domain.ThreatEvent
import com.example.myapplication.triggerSimulatedSmsBroadcast
import com.example.myapplication.ui.components.CalmBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun groupEventsByDay(events: List<ThreatEvent>): Map<String, List<ThreatEvent>> {
    return events.groupBy { event ->
        val rawTime = event.time
        when {
            rawTime.contains("Today", ignoreCase = true) ||
            rawTime.contains("Just now", ignoreCase = true) ||
            rawTime.contains(":") ||
            rawTime.isBlank() -> "Today"
            rawTime.contains("Yesterday", ignoreCase = true) -> "Yesterday"
            else -> "Today"
        }
    }
}

fun formatConciseTitle(fullTitle: String): String {
    val clean = fullTitle.split("\u200B").firstOrNull().orEmpty().trim().removeSurrounding("\"")
    return if (clean.length > 36) clean.take(33) + "..." else clean
}

@OptIn(FlowPreview::class)
@Composable
fun HistoryScreen(
    onSelectEvent: (ThreatEvent) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var recentlyDeletedEvent by remember { mutableStateOf<ThreatEvent?>(null) }

    LaunchedEffect(Unit) {
        snapshotFlow { searchQuery }
            .debounce(150L)
            .collectLatest { q ->
                debouncedQuery = q
            }
    }

    val eventsFlowState by ThreatRepository.eventsFlow.collectAsState()
    val allEvents = if (eventsFlowState.isNotEmpty()) eventsFlowState else ThreatRepository.auditLogs

    val filteredEventsState = produceState<List<ThreatEvent>>(initialValue = emptyList(), allEvents, debouncedQuery, selectedFilter) {
        value = withContext(Dispatchers.Default) {
            val query = debouncedQuery.trim()
            val filtered = allEvents.filter { event ->
                val matchesSearch = query.isBlank() ||
                    event.title.contains(query, ignoreCase = true) ||
                    event.sender.contains(query, ignoreCase = true) ||
                    event.modality.contains(query, ignoreCase = true) ||
                    event.reasons.any { it.contains(query, ignoreCase = true) }

                val matchesFilter = when (selectedFilter) {
                    "THREATS" -> event.score >= 50 && !event.isUserOverride
                    "SAFE" -> event.score < 50 || event.isUserOverride
                    "SMS" -> event.modality.equals("SMS", true) || event.modality.equals("OCR", true) || event.sourceType.equals("AUTO", true)
                    "LINK" -> event.modality.equals("URL", true) || event.modality.equals("QR", true) || event.reasons.any { it.contains("url", true) || it.contains("link", true) || it.contains("domain", true) }
                    "IMAGE" -> event.modality.equals("IMAGE", true) || event.modality.equals("OCR", true)
                    "CALL" -> event.modality.equals("CALL", true) || event.modality.equals("VOICE", true)
                    else -> true
                }

                matchesSearch && matchesFilter
            }
            filtered
        }
    }
    val filteredEvents = filteredEventsState.value

    val groupedEventsState = produceState<Map<String, List<ThreatEvent>>>(initialValue = emptyMap(), filteredEvents) {
        value = withContext(Dispatchers.Default) {
            val grouped = groupEventsByDay(filteredEvents)
            grouped
        }
    }
    val groupedEvents = groupedEventsState.value

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header Row with Overflow Menu for Clear History
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Threat History & Logs",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )

                Box {
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More Options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Clear history", color = AppHighRiskRed, fontWeight = FontWeight.Bold) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AppHighRiskRed) },
                            onClick = {
                                showOverflowMenu = false
                                showClearConfirm = true
                            }
                        )
                    }
                }
            }

            // 1. 7-Day Mini Bar Chart
            MiniBarChart7Days(events = allEvents)

            // 2. Inline Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search threats, links, senders...", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            )

            // 3. Single Scrollable Filter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "ALL" to "All",
                    "THREATS" to "Threats",
                    "SAFE" to "Safe",
                    "SMS" to "SMS",
                    "LINK" to "Link",
                    "IMAGE" to "Image",
                    "CALL" to "Call"
                ).forEach { (key, label) ->
                    FilterChip(
                        selected = selectedFilter == key,
                        onClick = { selectedFilter = key },
                        label = { Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                    )
                }
            }

            // Empty State if no entries
            if (filteredEvents.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyStateCard(
                        title = "No threat history entries",
                        subtitle = "Intercepted SMS, inspected links, and image scans will appear here."
                    )
                }
            } else {
                // 4. Group by Day List Items with Swipe to Dismiss
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    groupedEvents.forEach { (dayLabel, eventsInDay) ->
                        item(key = "header_$dayLabel", contentType = "header") {
                            Text(
                                text = dayLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }

                        items(eventsInDay, key = { it.id }, contentType = { "event_item" }) { event ->
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        recentlyDeletedEvent = event
                                        scope.launch {
                                            val result = snackbarHostState.showSnackbar(
                                                message = "Event deleted",
                                                actionLabel = "Undo",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                recentlyDeletedEvent?.let { deleted ->
                                                    ThreatRepository.recordAnalysis(
                                                        sanitizedTitle = deleted.title,
                                                        modality = deleted.modality,
                                                        score = deleted.score,
                                                        severity = deleted.severity,
                                                        reasons = deleted.reasons,
                                                        sourceType = deleted.sourceType,
                                                        sender = deleted.sender
                                                    )
                                                }
                                            }
                                        }
                                        true
                                    } else if (value == SwipeToDismissBoxValue.StartToEnd) {
                                        ThreatRepository.reportFalsePositive(event)
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = "Marked as safe",
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                            )

                            SwipeToDismissBox(
                                state = dismissState,
                                backgroundContent = {
                                    val color = when (dismissState.dismissDirection) {
                                        SwipeToDismissBoxValue.StartToEnd -> AppSafeGreen
                                        SwipeToDismissBoxValue.EndToStart -> AppHighRiskRed
                                        else -> Color.Transparent
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(color)
                                            .padding(horizontal = 20.dp),
                                        contentAlignment = if (dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                                    ) {
                                        if (dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Icon(Icons.Default.Check, contentDescription = "Mark Safe", tint = Color.White)
                                                Text("Mark Safe", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        } else if (dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text("Delete", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.White)
                                            }
                                        }
                                    }
                                }
                            ) {
                                HistoryListItemCard(
                                    event = event,
                                    onClick = { onSelectEvent(event) }
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear Threat History?", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = { Text("Are you sure you want to permanently delete all threat logs? This action cannot be undone.", fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            ThreatRepository.clearLogs()
                        }
                        showClearConfirm = false
                        Toast.makeText(context, "Threat history cleared", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppHighRiskRed)
                ) {
                    Text("Clear History", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun MiniBarChart7Days(events: List<ThreatEvent>) {
    val dayLabels = remember { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun") }
    val currentDayIndex = remember { (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7 }

    val counts = remember(events, currentDayIndex) {
        val list = IntArray(7) { 0 }
        list[currentDayIndex] = events.size
        list
    }
    val maxCount = remember(counts) { maxOf(counts.maxOrNull() ?: 1, 5) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "7-Day Activity Trends",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${events.size} total events",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                dayLabels.forEachIndexed { index, label ->
                    val isToday = index == currentDayIndex
                    val count = counts[index]
                    val barRatio = if (maxCount > 0) count.toFloat() / maxCount else 0f
                    val barHeight = maxOf((barRatio * 38).dp, 4.dp)

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (count > 0) {
                            Text(
                                text = "$count",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(16.dp)
                                .height(barHeight)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(
                                    if (isToday) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primaryContainer
                                )
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = label,
                            fontSize = 10.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryListItemCard(
    event: ThreatEvent,
    onClick: () -> Unit
) {
    val badgeColor = colorForScore(event.score, event.isUserOverride)
    val conciseTitle = remember(event.title) { formatConciseTitle(event.title) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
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
                    .background(badgeColor.copy(alpha = 0.12f)),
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
                    tint = badgeColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = conciseTitle,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    if (event.occurrenceCount > 1) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "${event.occurrenceCount}x",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "${event.sender} • ${event.modality}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            CalmBadge(
                text = if (event.isUserOverride) "SAFE" else if (event.score < 0 || event.severity == "NOT_CHECKED") "NOT CHECKED" else event.severity,
                containerColor = badgeColor.copy(alpha = 0.12f),
                contentColor = badgeColor
            )
        }
    }
}

@Composable
fun SettingsScreen(
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenOnboarding: () -> Unit,
    currentTheme: String = "SYSTEM",
    onThemeChange: (String) -> Unit = {},
    onNavigateTab: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var versionTapCount by remember { mutableIntStateOf(0) }
    var isDeveloperUnlocked by remember { mutableStateOf(false) }

    // Lens preferences state
    val lensPrefs = remember { context.getSharedPreferences("floating_scanner_prefs", Context.MODE_PRIVATE) }
    var bubbleSize by remember { mutableStateOf("STANDARD") }
    var autoHideVerdict by remember { mutableStateOf(true) }
    var hapticsEnabled by remember { mutableStateOf(true) }
    var edgeDockingEnabled by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val bs = lensPrefs.getString(FloatingScannerService.KEY_BUBBLE_SIZE, "STANDARD") ?: "STANDARD"
            val ah = lensPrefs.getBoolean(FloatingScannerService.KEY_AUTO_HIDE, true)
            val ha = lensPrefs.getBoolean(FloatingScannerService.KEY_HAPTICS, true)
            val ed = lensPrefs.getBoolean(FloatingScannerService.KEY_EDGE_DOCKING, true)
            withContext(Dispatchers.Main) {
                bubbleSize = bs
                autoHideVerdict = ah
                hapticsEnabled = ha
                edgeDockingEnabled = ed
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Grouped Section: Protection Controls
        item(key = "protection_controls", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.Shield, title = "Protection Controls") {
                ToggleRow(
                    title = "Master Protection",
                    subtitle = "Enable real-time shield service & receivers",
                    checked = ThreatRepository.masterProtectionOn,
                    onCheckedChange = { scope.launch(Dispatchers.IO) { ThreatRepository.setMasterProtection(context, it) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "SMS Shield",
                    subtitle = "Score incoming SMS on your device",
                    checked = ThreatRepository.smsShieldOn,
                    onCheckedChange = { scope.launch(Dispatchers.IO) { ThreatRepository.setSmsShield(context, it) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleRow(
                    title = "Link Guard",
                    subtitle = "Inspect URLs in messages, clipboard, and share intents",
                    checked = ThreatRepository.linkGuardOn,
                    onCheckedChange = { scope.launch(Dispatchers.IO) { ThreatRepository.setLinkGuard(it) } }
                )
            }
        }

        // 2. Grouped Section: Permissions Checklist (Moved from Scan Screen)
        item(key = "permissions_checklist", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.Lock, title = "Permissions & Access Checklist") {
                val hasOverlayPermission = Settings.canDrawOverlays(context)

                PermissionCheckRow(
                    title = "SMS & Alert Access",
                    detail = if (permissionsGranted) "Granted for background threat detection" else "Grant SMS and alert access for protection",
                    isGranted = permissionsGranted,
                    onFix = onRequestPermissions
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PermissionCheckRow(
                    title = "Display Over Other Apps",
                    detail = "Allows floating shield bubble to hover over screen",
                    isGranted = hasOverlayPermission,
                    onFix = {
                        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        context.startActivity(intent)
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val hasNotificationListener = com.example.myapplication.RcsNotificationListenerService.checkNotificationAccessGranted(context)

                PermissionCheckRow(
                    title = "RCS & Chat Notification Access",
                    detail = if (hasNotificationListener) "Active for RCS & messaging chat protection" else "Grant notification listener access for RCS & chat alerts",
                    isGranted = hasNotificationListener,
                    onFix = {
                        com.example.myapplication.RcsNotificationListenerService.openNotificationListenerSettings(context)
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PermissionCheckRow(
                    title = "Notifications & Consent",
                    detail = "Foreground status & on-demand screen capture consent",
                    isGranted = true,
                    onFix = {}
                )
            }
        }

        // 3. Grouped Section: Floating Lens Options (Moved from Scan Screen)
        item(key = "lens_options", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.CenterFocusStrong, title = "Floating Lens Controls & Options") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bubble Size", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Text("Adjust lens overlay diameter on screen", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(
                        onClick = { onNavigateTab(2) },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Open Lens", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("COMPACT" to "Compact", "STANDARD" to "Standard", "LARGE" to "Large").forEach { (key, label) ->
                        FilterChip(
                            selected = bubbleSize == key,
                            onClick = {
                                bubbleSize = key
                                scope.launch(Dispatchers.IO) {
                                    lensPrefs.edit().putString(FloatingScannerService.KEY_BUBBLE_SIZE, key).apply()
                                }
                            },
                            label = { Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                ToggleRow(
                    title = "Auto-Hide Safe Verdicts",
                    subtitle = "Automatically dismiss safe verdict cards after 6s",
                    checked = autoHideVerdict,
                    onCheckedChange = {
                        autoHideVerdict = it
                        scope.launch(Dispatchers.IO) {
                            lensPrefs.edit().putBoolean(FloatingScannerService.KEY_AUTO_HIDE, it).apply()
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                ToggleRow(
                    title = "Haptic Tick & Vibration",
                    subtitle = "Tactile feedback on bubble drag and threat alerts",
                    checked = hapticsEnabled,
                    onCheckedChange = {
                        hapticsEnabled = it
                        scope.launch(Dispatchers.IO) {
                            lensPrefs.edit().putBoolean(FloatingScannerService.KEY_HAPTICS, it).apply()
                        }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                ToggleRow(
                    title = "Edge Docking",
                    subtitle = "Dock bubble smoothly to screen edge after 3s idle",
                    checked = edgeDockingEnabled,
                    onCheckedChange = {
                        edgeDockingEnabled = it
                        scope.launch(Dispatchers.IO) {
                            lensPrefs.edit().putBoolean(FloatingScannerService.KEY_EDGE_DOCKING, it).apply()
                        }
                    }
                )
            }
        }

        // 4. Grouped Section: Appearance & Theme
        item(key = "appearance_theme", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.Palette, title = "Appearance & Theme") {
                Text("Theme Selector", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (key, label) ->
                        FilterChip(
                            selected = currentTheme == key,
                            onClick = { onThemeChange(key) },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 5. Grouped Section: Privacy & On-Device Redaction
        item(key = "privacy_info", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.Security, title = "Privacy & On-Device Redaction") {
                Text(
                    text = "Your Data Stays Here:",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Phone numbers, OTPs, PAN/Aadhaar IDs, and UPI IDs are redacted before analysis. All analysis runs on your device and message content is not sent to any server.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenOnboarding,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Re-open Permission Guide", fontSize = 12.sp)
                }
            }
        }

        // 7. Grouped Section: Developer Tools (Unlocked by tapping version 5 times)
        item(key = "developer_tools", contentType = "settings_group") {
            GroupCard(icon = Icons.Default.BugReport, title = "Developer & Testing Tools") {
                Text(
                    text = "Simulate security threats and test real-time SMS protection receivers.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        triggerSimulatedSmsBroadcast(context)
                        Toast.makeText(context, "Simulated SMS threat broadcast sent!", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Simulate SMS Threat Broadcast", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionCheckRow(
    title: String,
    detail: String,
    isGranted: Boolean,
    onFix: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isGranted) {
            CalmBadge(text = "OK", containerColor = AppSafeGreen.copy(alpha = 0.12f), contentColor = AppSafeGreen)
        } else {
            Button(
                onClick = onFix,
                colors = ButtonDefaults.buttonColors(containerColor = AppSuspiciousAmber),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("Fix", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GroupCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = AppShieldAccent, modifier = Modifier.size(18.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AppSafeGreen)
        )
    }
}

// 3-Step Onboarding Pager Dialog
@Composable
fun OnboardingPager(
    onGrantAndContinue: () -> Unit,
    onDismiss: () -> Unit
) {
    var step by remember { mutableIntStateOf(1) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Step $step of 3", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppShieldAccent)
                    TextButton(onClick = onDismiss) {
                        Text("Skip", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                when (step) {
                    1 -> {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(AppShieldAccent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Shield, contentDescription = null, tint = AppShieldAccent, modifier = Modifier.size(36.dp))
                        }
                        Text("Protect SMS & Inbox", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            text = "Protect your inbox against scam SMS messages with real-time on-device heuristics.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = { step = 2 },
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Next: Link Inspection", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    2 -> {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(AppSafeGreen.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null, tint = AppSafeGreen, modifier = Modifier.size(36.dp))
                        }
                        Text("Inspect Links & Payment QRs", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            text = "Inspect suspicious links, payment QR codes, and screenshots for fraud before clicking.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = { step = 3 },
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Next: Floating Lens", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF59E0B).copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CenterFocusStrong, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(36.dp))
                        }
                        Text("Floating Screen Lens", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            text = "Enable the floating shield bubble to inspect content over any application.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = onGrantAndContinue,
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Finish & Grant Permissions", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OnboardingDialog(
    onGrantAndContinue: () -> Unit,
    onDismiss: () -> Unit
) {
    OnboardingPager(onGrantAndContinue = onGrantAndContinue, onDismiss = onDismiss)
}

@Composable
fun ThreatDetailSheet(
    event: ThreatEvent,
    onDismiss: () -> Unit,
    onQuarantine: (ThreatEvent) -> Unit,
    onReportFalsePositive: (ThreatEvent) -> Unit
) {
    val accent = colorForScore(event.score, event.isUserOverride)
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (event.isUserOverride) "SAFE (Override)" else "${event.severity} (${event.score}/100)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = accent
                    )
                    Text("${event.modality} • Seen ${event.occurrenceCount}x", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                val displayTitle = remember(event.title) {
                    event.title.split("\u200B").firstOrNull().orEmpty().trim().removeSurrounding("\"")
                }
                Text(displayTitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)

                Text("Why was this flagged?", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                event.reasons.distinct().forEach { r ->
                    Text("• ${plainLanguageReason(r)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Close", fontWeight = FontWeight.SemiBold)
                }

                if (!event.isUserOverride) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { onQuarantine(event) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Quarantine", fontSize = 12.sp, color = AppHighRiskRed)
                        }
                        OutlinedButton(
                            onClick = { onReportFalsePositive(event) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("False Positive", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}
