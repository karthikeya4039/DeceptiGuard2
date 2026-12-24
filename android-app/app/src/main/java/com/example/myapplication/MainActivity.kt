package com.example.myapplication

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.myapplication.domain.ThreatEvent
import com.example.myapplication.ui.screens.*
import com.example.myapplication.ui.theme.DeceptiGuardTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CoroutineScope(Dispatchers.IO).launch {
            ThreatRepository.init(applicationContext)
            withContext(Dispatchers.Main) {
                updateBackgroundShieldNotification(applicationContext)
            }
        }
        setContent {
            val context = LocalContext.current
            val sp = remember { context.getSharedPreferences("deceptiguard_prefs", Context.MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(sp.getString("theme_mode", "SYSTEM") ?: "SYSTEM") }

            DeceptiGuardTheme(themeMode = themeMode) {
                DeceptiGuardApp(
                    initialIntent = intent,
                    currentTheme = themeMode,
                    onThemeChange = { newTheme ->
                        themeMode = newTheme
                        CoroutineScope(Dispatchers.IO).launch {
                            sp.edit().putString("theme_mode", newTheme).apply()
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        CoroutineScope(Dispatchers.IO).launch {
            ThreatRepository.init(applicationContext)
            withContext(Dispatchers.Main) {
                updateBackgroundShieldNotification(applicationContext)
            }
        }
    }
}

@Composable
fun DeceptiGuardApp(
    initialIntent: Intent? = null,
    currentTheme: String = "SYSTEM",
    onThemeChange: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Home, 1: Scan, 2: Lens, 3: Activity, 4: Settings
    var scanSubTab by remember { mutableIntStateOf(0) } // 0: SMS, 1: URL, 2: Call

    var pendingSharedUrl by remember { mutableStateOf("") }
    var pendingSharedSms by remember { mutableStateOf("") }
    var pendingSharedImageUri by remember { mutableStateOf<Uri?>(null) }
    var pendingSharedAudioUri by remember { mutableStateOf<Uri?>(null) }
    var showOnboarding by remember { mutableStateOf(!ThreatRepository.onboardingCompleted) }
    var selectedEventDetail by remember { mutableStateOf<ThreatEvent?>(null) }
    var showWhitelistConfirm by remember { mutableStateOf<ThreatEvent?>(null) }

    var permissionsGranted by remember { mutableStateOf(true) }
    var batteryOptimizationIgnored by remember { mutableStateOf(true) }

    val masterOn = ThreatRepository.masterProtectionOn
    val smsOn = ThreatRepository.smsShieldOn
    val totalIntercepted = ThreatRepository.totalSmsIntercepted

    LaunchedEffect(masterOn, smsOn, totalIntercepted, permissionsGranted) {
        updateBackgroundShieldNotification(context)
    }

    val activeAlert = ThreatRepository.activeAlert
    LaunchedEffect(activeAlert) {
        if (activeAlert != null) {
            android.util.Log.d("DG_SMS_TRACE", "[MainActivity] 5. Observed ThreatRepository.activeAlert: id=${activeAlert.id}, title=${activeAlert.title}, score=${activeAlert.score}")
            selectedEventDetail = activeAlert
            ThreatRepository.activeAlert = null
        }
    }

    val latestEvent = ThreatRepository.auditLogs.firstOrNull()
    var lastSeenEventId by remember { mutableIntStateOf(latestEvent?.id ?: -1) }

    LaunchedEffect(latestEvent?.id) {
        val ev = latestEvent
        if (ev != null && ev.id != lastSeenEventId) {
            lastSeenEventId = ev.id
            android.util.Log.d("DG_SMS_TRACE", "[MainActivity] 6. Observed latestEvent in auditLogs: id=${ev.id}, score=${ev.score}")
            if (ev.score >= 50 && !ev.isUserOverride) {
                selectedEventDetail = ev
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            val pGranted = checkPermissionsGranted(context)
            val bIgnored = checkBatteryOptimizationIgnored(context)
            ThreatRepository.completeOnboarding(context)
            withContext(Dispatchers.Main) {
                permissionsGranted = pGranted
                batteryOptimizationIgnored = bIgnored
                showOnboarding = false
                updateBackgroundShieldNotification(context)
            }
        }
    }

    LaunchedEffect(initialIntent) {
        val (pGranted, bIgnored) = withContext(Dispatchers.IO) {
            ThreatRepository.init(context)
            Pair(checkPermissionsGranted(context), checkBatteryOptimizationIgnored(context))
        }
        permissionsGranted = pGranted
        batteryOptimizationIgnored = bIgnored
        updateBackgroundShieldNotification(context)

        val act = initialIntent ?: (context as? ComponentActivity)?.intent
        val openTab = act?.getIntExtra("OPEN_TAB", -1) ?: -1
        when (openTab) {
            0 -> selectedTab = 0
            1 -> { selectedTab = 1; scanSubTab = 0 } // Link
            2 -> { selectedTab = 1; scanSubTab = 1 } // SMS
            3 -> { selectedTab = 1; scanSubTab = 2 } // Image/QR
            4 -> { selectedTab = 1; scanSubTab = 3 } // Call
            5 -> { selectedTab = 3 } // Activity
            6 -> { selectedTab = 4 } // Settings
        }

        val openEventId = act?.getIntExtra("OPEN_EVENT_ID", -1) ?: -1
        if (openEventId != -1) {
            ThreatRepository.auditLogs.firstOrNull { it.id == openEventId }?.let {
                selectedEventDetail = it
                selectedTab = 3
            }
        }

        if (act?.action == Intent.ACTION_SEND) {
            when {
                act.type?.startsWith("image/") == true -> {
                    val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        act.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        act.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                    }
                    if (uri != null) {
                        pendingSharedImageUri = uri
                        selectedTab = 2 // Lens
                    }
                }
                act.type?.startsWith("audio/") == true -> {
                    val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        act.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        act.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                    }
                    if (uri != null) {
                        pendingSharedAudioUri = uri
                        selectedTab = 1
                        scanSubTab = 3 // Call Guard subtab
                    }
                }
                act.type == "text/plain" -> {
                    val shared = act.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
                    if (shared.isNotEmpty()) {
                        val urls = withContext(Dispatchers.Default) { PiiSanitizer.extractUrls(shared) }
                        if (urls.isNotEmpty() && shared.length <= urls.first().length + 24) {
                            pendingSharedUrl = urls.first()
                            selectedTab = 1
                            scanSubTab = 1 // URL
                        } else {
                            pendingSharedSms = shared
                            selectedTab = 1
                            scanSubTab = 0 // SMS
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            if (selectedTab != 0) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth().statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when (selectedTab) {
                                    1 -> Icons.Default.Search
                                    2 -> Icons.Default.CenterFocusStrong
                                    3 -> Icons.Default.History
                                    else -> Icons.Default.Settings
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = when (selectedTab) {
                                    1 -> "Security Scan Hub"
                                    2 -> "AI Screen Lens"
                                    3 -> "Threat Activity"
                                    else -> "Shield Settings"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.clickable { selectedTab = 4 }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (ThreatRepository.masterProtectionOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                )
                                Text(
                                    text = if (ThreatRepository.masterProtectionOn) "Protected" else "Paused",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                val items = remember {
                    listOf(
                        Triple(0, "Home", Icons.Default.Shield),
                        Triple(1, "Scan", Icons.Default.Search),
                        Triple(2, "Lens", Icons.Default.CenterFocusStrong),
                        Triple(3, "Activity", Icons.Default.History),
                        Triple(4, "Settings", Icons.Default.Settings)
                    )
                }
                items.forEach { (idx, label, icon) ->
                    val isSelected = selectedTab == idx
                    val isLens = idx == 2
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { selectedTab = idx },
                        icon = {
                            if (isLens) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        label = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = if (isLens) Color.Transparent else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        )
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> DashboardScreen(
                    permissionsGranted = permissionsGranted,
                    batteryOptimizationIgnored = batteryOptimizationIgnored,
                    onRequestPermissions = { requestRequiredPermissions(permissionLauncher) },
                    onRequestBatteryOptimization = { requestIgnoreBatteryOptimization(context) },
                    onNavigateTab = { selectedTab = it },
                    onOpenScannerTab = { subIndex ->
                        selectedTab = 1
                        scanSubTab = subIndex
                    }
                )
                1 -> ScanHubScreen(
                    initialSubTab = scanSubTab,
                    pendingSharedSms = pendingSharedSms,
                    onConsumePendingSms = { pendingSharedSms = "" },
                    pendingSharedUrl = pendingSharedUrl,
                    onConsumePendingUrl = { pendingSharedUrl = "" },
                    pendingSharedAudioUri = pendingSharedAudioUri,
                    onConsumePendingAudioUri = { pendingSharedAudioUri = null }
                )
                2 -> ImageQrScannerScreen(
                    sharedImageUri = pendingSharedImageUri,
                    onConsumeSharedImageUri = { pendingSharedImageUri = null }
                )
                3 -> HistoryScreen(
                    onSelectEvent = { selectedEventDetail = it }
                )
                else -> SettingsScreen(
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = { requestRequiredPermissions(permissionLauncher) },
                    onOpenOnboarding = { showOnboarding = true },
                    currentTheme = currentTheme,
                    onThemeChange = onThemeChange
                )
            }
        }
    }

    if (showOnboarding) {
        OnboardingDialog(
            onGrantAndContinue = {
                showOnboarding = false
                requestRequiredPermissions(permissionLauncher)
            },
            onDismiss = {
                coroutineScope.launch(Dispatchers.IO) {
                    ThreatRepository.completeOnboarding(context)
                }
                showOnboarding = false
            }
        )
    }

    selectedEventDetail?.let { alert ->
        ThreatDetailSheet(
            event = alert,
            onDismiss = { selectedEventDetail = null },
            onQuarantine = { ev ->
                coroutineScope.launch(Dispatchers.IO) {
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = ev.title,
                        modality = ev.modality,
                        score = maxOf(ev.score, 90),
                        severity = "CRITICAL",
                        reasons = ev.reasons + "Quarantined by user",
                        sourceType = ev.sourceType,
                        sender = ev.sender,
                        triggerOverlay = false
                    )
                }
                selectedEventDetail = null
            },
            onReportFalsePositive = { ev -> showWhitelistConfirm = ev }
        )
    }

    showWhitelistConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { showWhitelistConfirm = null },
            title = { Text("Report False Positive", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Text(
                    "Trust sender (${target.sender}) and mark this message/link as safe in future scans?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch(Dispatchers.IO) {
                            ThreatRepository.reportFalsePositive(target)
                        }
                        selectedEventDetail = null
                        showWhitelistConfirm = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Trust & Whitelist", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWhitelistConfirm = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

fun updateBackgroundShieldNotification(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
    }

    val sp = context.getSharedPreferences("deceptiguard_prefs", Context.MODE_PRIVATE)
    val masterOn = sp.getBoolean("master_protection_on", true) && ThreatRepository.masterProtectionOn
    val smsOn = sp.getBoolean("sms_shield_on", true) && ThreatRepository.smsShieldOn
    val totalIntercepted = maxOf(sp.getInt("total_sms_intercepted", 0), ThreatRepository.totalSmsIntercepted)

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            "deceptiguard_shield_channel",
            "DeceptiGuard Background Shield",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Ongoing status notification for real-time background protection"
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    if (masterOn && smsOn) {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, "deceptiguard_shield_channel")
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("DeceptiGuard Protection Active")
            .setContentText("Real-time SMS & threat shield running in background • Intercepted: $totalIntercepted")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(1001, notification)
    } else {
        manager.cancel(1001)
    }
}

fun checkPermissionsGranted(context: Context): Boolean {
    val perms = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        perms.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    return perms.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

fun checkBatteryOptimizationIgnored(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
}

fun requestIgnoreBatteryOptimization(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
        }
    }
}

fun requestRequiredPermissions(launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>) {
    val perms = mutableListOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        perms.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    launcher.launch(perms.toTypedArray())
}

fun triggerSimulatedSmsBroadcast(context: Context) {
    val intent = Intent("com.example.myapplication.TEST_SMS_RECEIVED").apply {
        setPackage(context.packageName)
        putExtra("sender", "VK-SBIALERT")
        putExtra(
            "message",
            "URGENT: Your SBI KYC is expired! Update immediately at http://bit.ly/sbi-kyc or account will be suspended. Share OTP 482910."
        )
    }
    context.sendBroadcast(intent)
}
