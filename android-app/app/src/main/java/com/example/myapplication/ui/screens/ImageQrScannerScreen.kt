package com.example.myapplication.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.myapplication.FloatingScannerService
import com.example.myapplication.ImageScannerEngine
import com.example.myapplication.ThreatRepository
import com.example.myapplication.domain.ImageScanResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun ImageQrScannerScreen(
    sharedImageUri: Uri? = null,
    onConsumeSharedImageUri: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("floating_scanner_prefs", Context.MODE_PRIVATE) }

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var capturedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var liveCameraEnabled by remember { mutableStateOf(false) }
    var isTorchOn by remember { mutableStateOf(false) }
    var isScanning by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<ImageScanResult?>(null) }
    var isOcrTextExpanded by remember { mutableStateOf(false) }

    // Bubble Options State
    var bubbleSize by remember { mutableStateOf("STANDARD") }
    var autoHideVerdict by remember { mutableStateOf(true) }
    var hapticsEnabled by remember { mutableStateOf(true) }
    var edgeDockingEnabled by remember { mutableStateOf(true) }
    var hasCameraPermission by remember { mutableStateOf(false) }
    var showHowItWorks by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val list = withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences("floating_scanner_prefs", Context.MODE_PRIVATE)
            val bs = prefs.getString(FloatingScannerService.KEY_BUBBLE_SIZE, "STANDARD") ?: "STANDARD"
            val ah = prefs.getBoolean(FloatingScannerService.KEY_AUTO_HIDE, true)
            val ha = prefs.getBoolean(FloatingScannerService.KEY_HAPTICS, true)
            val ed = prefs.getBoolean(FloatingScannerService.KEY_EDGE_DOCKING, true)
            val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            val seen = prefs.getBoolean("key_lens_manual_seen", false)
            listOf(bs, ah, ha, ed, cameraGranted, seen)
        }
        bubbleSize = list[0] as String
        autoHideVerdict = list[1] as Boolean
        hapticsEnabled = list[2] as Boolean
        edgeDockingEnabled = list[3] as Boolean
        hasCameraPermission = list[4] as Boolean
        showHowItWorks = !(list[5] as Boolean)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (granted) {
            liveCameraEnabled = true
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            capturedBitmap = null
            liveCameraEnabled = false
            isScanning = true
            scope.launch(Dispatchers.IO) {
                val downsampledBmp = ImageScannerEngine.decodeDownsampledBitmapFromUri(context, uri, 1280)
                if (downsampledBmp != null) {
                    val res = ImageScannerEngine.scanBitmap(context, downsampledBmp, "PickedImage")
                    withContext(Dispatchers.Main) {
                        capturedBitmap = downsampledBmp
                        lastResult = res
                        isScanning = false
                    }
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = res.sanitizedText.ifBlank {
                            res.qrFindings.firstOrNull()?.rawValue ?: "Image / QR Scan"
                        },
                        modality = if (res.qrFindings.isNotEmpty() && res.ocrText.isBlank()) "QR" else "OCR",
                        score = res.score,
                        severity = res.severity,
                        reasons = res.reasons,
                        sourceType = "MANUAL",
                        sender = "ImageQrScanner",
                        triggerOverlay = true
                    )
                } else {
                    withContext(Dispatchers.Main) {
                        isScanning = false
                    }
                }
            }
        }
    }

    LaunchedEffect(sharedImageUri) {
        if (sharedImageUri != null) {
            selectedUri = sharedImageUri
            capturedBitmap = null
            liveCameraEnabled = false
            onConsumeSharedImageUri()
            isScanning = true
            scope.launch(Dispatchers.IO) {
                val downsampledBmp = ImageScannerEngine.decodeDownsampledBitmapFromUri(context, sharedImageUri, 1280)
                if (downsampledBmp != null) {
                    val res = ImageScannerEngine.scanBitmap(context, downsampledBmp, "SharedImage")
                    withContext(Dispatchers.Main) {
                        capturedBitmap = downsampledBmp
                        lastResult = res
                        isScanning = false
                    }
                    ThreatRepository.recordAnalysis(
                        sanitizedTitle = res.sanitizedText.ifBlank {
                            res.qrFindings.firstOrNull()?.rawValue ?: "Shared Image Scan"
                        },
                        modality = if (res.qrFindings.isNotEmpty() && res.ocrText.isBlank()) "QR" else "OCR",
                        score = res.score,
                        severity = res.severity,
                        reasons = res.reasons,
                        sourceType = "MANUAL",
                        sender = "SharedImage",
                        triggerOverlay = true
                    )
                } else {
                    withContext(Dispatchers.Main) {
                        isScanning = false
                    }
                }
            }
        }
    }

    val heroGradient = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0xFF0A192F), Color(0xFF12305A))
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Lens Control Center Hero Card
        item(key = "control_hero", contentType = "control_hero") {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(heroGradient)
                        .padding(20.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "AI Screen Lens Control Center",
                                        color = Color.White,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = "Real-time floating scanner overlay for instant screen inspection.",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                                TextButton(
                                    onClick = { showHowItWorks = !showHowItWorks },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text("How it works (?)", fontSize = 11.sp, color = Color(0xFF60A5FA), fontWeight = FontWeight.Bold)
                                }
                            }

                            // Hero Illustration
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF3B82F6).copy(alpha = 0.25f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CenterFocusStrong,
                                    contentDescription = null,
                                    tint = Color(0xFF60A5FA),
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }

                        // 2. Large On/Off Control
                        val isServiceRunning by FloatingScannerService.isRunningFlow.collectAsState()
                        Button(
                            onClick = {
                                try {
                                    if (isServiceRunning) {
                                        val intent = Intent(context, FloatingScannerService::class.java)
                                        context.stopService(intent)
                                        Toast.makeText(context, "Floating Lens Overlay Stopped", Toast.LENGTH_SHORT).show()
                                    } else {
                                        if (Settings.canDrawOverlays(context)) {
                                            val intent = Intent(context, FloatingScannerService::class.java).apply {
                                                action = FloatingScannerService.ACTION_SHOW_OVERLAY
                                            }
                                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                                ContextCompat.startForegroundService(context, intent)
                                            } else {
                                                context.startService(intent)
                                            }
                                            Toast.makeText(context, "Floating Lens Overlay Started", Toast.LENGTH_SHORT).show()
                                        } else {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                            context.startActivity(intent)
                                            Toast.makeText(context, "Please grant 'Display over other apps' permission", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Error toggling overlay: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isServiceRunning) Color(0xFFEF4444) else Color(0xFF3B82F6), contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isServiceRunning) Icons.Default.StopCircle else Icons.Default.PlayCircle,
                                    contentDescription = null,
                                    tint = Color.White
                                )
                                Text(
                                    text = if (isServiceRunning) "Stop Floating Lens Overlay" else "Start Floating Overlay Scanner",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // First-Install / Non-Permanent Manual Guide Banner
        if (showHowItWorks) {
            item(key = "how_it_works_guide", contentType = "how_it_works") {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("How Floating Lens Works", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                            IconButton(onClick = {
                                showHowItWorks = false
                                scope.launch(Dispatchers.IO) {
                                    prefs.edit().putBoolean("key_lens_manual_seen", true).apply()
                                }
                            }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Close guide", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        HowItWorksStepItem("1", "Enable Floating Lens bubble over any application.")
                        HowItWorksStepItem("2", "Tap floating bubble to trigger screen capture or scan mode (QR, Text, Full).")
                        HowItWorksStepItem("3", "Get instant on-device threat assessment, url anatomy breakdown, and alerts.")

                        Button(
                            onClick = {
                                showHowItWorks = false
                                scope.launch(Dispatchers.IO) {
                                    prefs.edit().putBoolean("key_lens_manual_seen", true).apply()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Got It / Dismiss Guide", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Try It Now Action
        item(key = "try_it_now", contentType = "try_it_now") {
            Button(
                onClick = {
                    if (Settings.canDrawOverlays(context)) {
                        val intent = Intent(context, FloatingScannerService::class.java).apply {
                            action = FloatingScannerService.ACTION_SHOW_OVERLAY
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            ContextCompat.startForegroundService(context, intent)
                        } else {
                            context.startService(intent)
                        }
                        Toast.makeText(context, "Floating Lens Bubble Activated!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Grant 'Display over other apps' permission first", Toast.LENGTH_SHORT).show()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = AppShieldAccent, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Bolt, contentDescription = null, tint = Color.White)
                    Text("Try Floating Lens Now", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        // 7. Image OCR & QR / UPI Drop-Zone (Gallery & Live Camera)
        item(key = "drop_zone", contentType = "drop_zone") {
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
                    Text(
                        text = "Image OCR & QR / UPI Drop-Zone",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Drop a screenshot or payment QR image, or open live camera targeting reticle.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AppNavyDark, contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("Gallery", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (liveCameraEnabled) {
                                    liveCameraEnabled = false
                                } else if (hasCameraPermission) {
                                    liveCameraEnabled = true
                                } else {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(
                                    text = if (liveCameraEnabled) "Close Camera" else "Live Camera",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (liveCameraEnabled && hasCameraPermission) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(12.dp))
                        ) {
                            LiveCameraAnalyzerBox(
                                isTorchOn = isTorchOn,
                                onFrameAnalyzed = { bmp, res ->
                                    capturedBitmap = bmp
                                    lastResult = res
                                }
                            )

                            ViewfinderOverlay(
                                isTorchOn = isTorchOn,
                                onToggleTorch = { isTorchOn = !isTorchOn },
                                onCloseCamera = { liveCameraEnabled = false }
                            )
                        }
                    }

                    capturedBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Analyzed frame",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }

                    if (isScanning) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                color = AppShieldAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Text("Scanning image OCR & QR codes...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Result Section / Bottom Sheet Payload
        lastResult?.let { res ->
            item(key = "scan_results", contentType = "scan_results") {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RiskGaugeCard(
                            score = res.score,
                            severity = res.severity,
                            reasons = res.reasons,
                            offline = res.offline
                        )

                        if (res.qrFindings.isNotEmpty()) {
                            Text(
                                text = "Detected QR & Barcode Payloads (${res.qrFindings.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val clipboardManager = LocalClipboardManager.current
                            res.qrFindings.forEach { qr ->
                                val c = colorForScore(qr.score)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, c.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                                SuggestionChip(
                                                    onClick = {},
                                                    label = { Text(qr.kind, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                                )
                                                Text(
                                                    text = qr.rawValue,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1
                                                )
                                            }
                                            Button(
                                                onClick = {
                                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(qr.rawValue))
                                                    Toast.makeText(context, "QR Payload copied & checked!", Toast.LENGTH_SHORT).show()
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = AppShieldAccent, contentColor = Color.White),
                                                shape = RoundedCornerShape(8.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text("Check", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        qr.reasons.forEach { r ->
                                            Text("• $r", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        if (res.sanitizedText.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { isOcrTextExpanded = !isOcrTextExpanded }
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Show Extracted OCR Text",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = AppShieldAccent
                                        )
                                        Icon(
                                            imageVector = if (isOcrTextExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Expand OCR Text",
                                            tint = AppShieldAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    AnimatedVisibility(visible = isOcrTextExpanded) {
                                        Text(
                                            text = res.sanitizedText,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } ?: item {
            if (!liveCameraEnabled && !isScanning) {
                EmptyStateCard(
                    title = "No image or QR scanned yet",
                    subtitle = "Pick a screenshot or QR image from Gallery, or open Live Camera viewfinder."
                )
            }
        }
    }
}

@Composable
private fun HowItWorksStepItem(step: String, detail: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(AppShieldAccent),
            contentAlignment = Alignment.Center
        ) {
            Text(step, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ViewfinderOverlay(
    isTorchOn: Boolean,
    onToggleTorch: () -> Unit,
    onCloseCamera: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ScanLine")
    val scanLineY by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ScanLineY"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val reticleWidth = size.width * 0.8f
            val reticleHeight = size.height * 0.65f

            // Dimmed overlay outside reticle
            drawRect(color = Color.Black.copy(alpha = 0.45f))
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val reticleWidth = widthPx * 0.8f
            val reticleHeight = heightPx * 0.65f
            val left = (widthPx - reticleWidth) / 2
            val top = (heightPx - reticleHeight) / 2

            // Animated Scan Line
            Canvas(modifier = Modifier.fillMaxSize()) {
                val currentLineY = top + (scanLineY * reticleHeight)
                drawLine(
                    color = Color(0xFF3B82F6),
                    start = androidx.compose.ui.geometry.Offset(left + 8.dp.toPx(), currentLineY),
                    end = androidx.compose.ui.geometry.Offset(left + reticleWidth - 8.dp.toPx(), currentLineY),
                    strokeWidth = 3.dp.toPx()
                )
            }

            // Controls on viewfinder top
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onToggleTorch,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                ) {
                    Icon(
                        imageVector = if (isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "Torch Toggle",
                        tint = if (isTorchOn) Color(0xFFF59E0B) else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onCloseCamera,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Camera",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveCameraAnalyzerBox(
    isTorchOn: Boolean,
    onFrameAnalyzed: (Bitmap, ImageScanResult) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val executor = remember { Executors.newSingleThreadExecutor() }
    val isAnalyzing = remember { AtomicBoolean(false) }
    val lastAnalyzedTime = remember { mutableStateOf(0L) }
    var cameraControlState by remember { mutableStateOf<CameraControl?>(null) }

    LaunchedEffect(isTorchOn) {
        cameraControlState?.enableTorch(isTorchOn)
    }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                try {
                    val cameraProvider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(1280, 720))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                        val currentTime = System.currentTimeMillis()
                        if (isAnalyzing.get() || (currentTime - lastAnalyzedTime.value < 400)) {
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        isAnalyzing.set(true)
                        lastAnalyzedTime.value = currentTime

                        scope.launch(Dispatchers.IO) {
                            try {
                                val bmp = imageProxy.toBitmap()
                                val result = ImageScannerEngine.scanBitmap(context, bmp, "LiveCamera")
                                if (result.qrFindings.isNotEmpty() || result.ocrText.isNotBlank()) {
                                    withContext(Dispatchers.Main) {
                                        onFrameAnalyzed(bmp, result)
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                isAnalyzing.set(false)
                                imageProxy.close()
                            }
                        }
                    }

                    cameraProvider.unbindAll()
                    val camera = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                    cameraControlState = camera.cameraControl
                } catch (_: Exception) {
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize()
    )
}
