package com.example.myapplication

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.myapplication.domain.ImageScanResult
import com.example.myapplication.domain.RiskBand
import com.example.myapplication.ui.screens.RiskRing
import com.example.myapplication.ui.screens.plainLanguageReason
import com.example.myapplication.ui.theme.DeceptiGuardTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

class OverlayComposeHost : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    init {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun attachToComposeView(composeView: View) {
        composeView.setViewTreeLifecycleOwner(this)
        composeView.setViewTreeSavedStateRegistryOwner(this)
        composeView.setViewTreeViewModelStoreOwner(this)
    }

    fun destroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }
}

class FloatingScannerService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var removeTargetView: View? = null
    private var menuView: View? = null
    private var scanningScrimView: View? = null
    private var verdictView: View? = null

    private var overlayHost: OverlayComposeHost? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var projectionCallback: MediaProjection.Callback? = null

    private lateinit var prefs: SharedPreferences
    private var hasThreatDot: Boolean = false

    private val idleDockRunnable = Runnable {
        dockBubbleToEdge()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true

        createNotificationChannel()
        val notification = buildNotification()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "startForeground with DATA_SYNC failed: ${e.message}")
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (e2: Exception) {
                Log.e(TAG, "startForeground fallback failed: ${e2.message}", e2)
            }
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        val canDraw = Settings.canDrawOverlays(this)
        if (!canDraw) {
            Log.e(TAG, "Overlay permission not granted")
            serviceScope.launch(Dispatchers.Main) {
                Toast.makeText(applicationContext, "Enable 'Display over other apps' first", Toast.LENGTH_LONG).show()
            }
            stopSelfCleanly()
            return
        }

        overlayHost = OverlayComposeHost()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_SHOW_OVERLAY, Intent.ACTION_MAIN, null -> {
                serviceScope.launch(Dispatchers.Main) {
                    if (floatingView == null) {
                        createFloatingBubble()
                    } else {
                        floatingView?.visibility = View.VISIBLE
                        floatingView?.alpha = 0.9f
                    }
                }
            }
            ACTION_CAPTURE_SCREEN -> {
                captureScreenAndScan()
            }
            ACTION_STOP_OVERLAY -> {
                stopSelfCleanly()
            }
            else -> {
                serviceScope.launch(Dispatchers.Main) {
                    if (floatingView == null) {
                        createFloatingBubble()
                    } else {
                        floatingView?.visibility = View.VISIBLE
                        floatingView?.alpha = 0.9f
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DeceptiGuard Floating Lens",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle("DeceptiGuard Floating Lens")
        .setContentText("Tap shield bubble to scan screen for security threats")
        .setSmallIcon(android.R.drawable.ic_menu_search)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    private fun overlayLayoutParams(
        width: Int,
        height: Int,
        gravity: Int,
        x: Int = 0,
        y: Int = 0,
        focusable: Boolean = false
    ): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        return WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT).apply {
            this.gravity = gravity
            this.x = x
            this.y = y
        }
    }

    private fun resetIdleDockTimer() {
        handler.removeCallbacks(idleDockRunnable)
        if (menuView != null || verdictView != null || scanningScrimView != null) return
        if (prefs.getBoolean(KEY_EDGE_DOCKING, true)) {
            handler.postDelayed(idleDockRunnable, 3000L)
        }
    }

    private fun dockBubbleToEdge() {
        if (menuView != null || verdictView != null || scanningScrimView != null) return
        val view = floatingView ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val metrics = resources.displayMetrics
        val screenWidth = metrics.widthPixels

        val targetX = if (params.x + (params.width / 2) < screenWidth / 2) 0 else screenWidth - (params.width * 2 / 3)
        params.x = targetX
        try {
            windowManager?.updateViewLayout(view, params)
            view.animate().alpha(0.7f).setDuration(300).start()
        } catch (_: Exception) {}
    }

    private fun isPointOverRemoveTarget(rawX: Float, rawY: Float, bubbleX: Int = 0, bubbleY: Int = 0): Boolean {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(metrics)
        val realWidth = if (metrics.widthPixels > 0) metrics.widthPixels else resources.displayMetrics.widthPixels
        val realHeight = if (metrics.heightPixels > 0) metrics.heightPixels else resources.displayMetrics.heightPixels

        val horizontalMargin = (realWidth * 0.38f).coerceAtLeast(200f)
        val verticalThreshold = realHeight - 350

        val rawInTarget = rawY >= verticalThreshold &&
                rawX >= (realWidth / 2f - horizontalMargin) &&
                rawX <= (realWidth / 2f + horizontalMargin)

        val bubbleInTarget = bubbleY >= (realHeight - 450) &&
                bubbleX >= (realWidth / 2f - horizontalMargin).toInt() &&
                bubbleX <= (realWidth / 2f + horizontalMargin).toInt()

        return rawInTarget || bubbleInTarget
    }

    private fun performHapticTick(view: View) {
        if (!prefs.getBoolean(KEY_HAPTICS, true)) return
        try {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
            try {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            } catch (_: Exception) {}
        }
    }

    @Suppress("MissingPermission")
    private fun performStrongHaptic() {
        if (!prefs.getBoolean(KEY_HAPTICS, true)) return
        try {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(200)
                }
            }
        } catch (_: Exception) {}
    }

    private fun createFloatingBubble() {
        serviceScope.launch(Dispatchers.Main) {
            try {
                if (floatingView != null) {
                    floatingView?.visibility = View.VISIBLE
                    floatingView?.alpha = 0.9f
                    resetIdleDockTimer()
                    return@launch
                }

                val sizeDp = when (prefs.getString(KEY_BUBBLE_SIZE, "STANDARD")) {
                    "COMPACT" -> 48
                    "LARGE" -> 64
                    else -> 56
                }
                val sizePx = (sizeDp * resources.displayMetrics.density).toInt()

                val savedX = prefs.getInt(KEY_BUBBLE_X, 40)
                val savedY = prefs.getInt(KEY_BUBBLE_Y, 240)

                val params = overlayLayoutParams(
                    width = sizePx,
                    height = sizePx,
                    gravity = Gravity.TOP or Gravity.START,
                    x = savedX,
                    y = savedY,
                    focusable = false
                )

                val composeView = ComposeView(this@FloatingScannerService).apply {
                    overlayHost?.attachToComposeView(this)
                    setContent {
                        DeceptiGuardTheme {
                            val bubbleGradient = remember {
                                Brush.verticalGradient(
                                    colors = listOf(ComposeColor(0xFF0A192F), ComposeColor(0xFF1E3A8A))
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(sizeDp.dp)
                                    .clip(CircleShape)
                                    .background(bubbleGradient)
                                    .border(2.dp, ComposeColor(0xFF3B82F6), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = "Shield Lens",
                                    tint = ComposeColor(0xFF60A5FA),
                                    modifier = Modifier.size((sizeDp * 0.45f).dp)
                                )

                                if (hasThreatDot) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(ComposeColor(0xFFEF4444))
                                            .border(1.dp, ComposeColor.White, CircleShape)
                                            .align(Alignment.TopEnd)
                                    )
                                }
                            }
                        }
                    }

                    elevation = 16f
                    alpha = 0.9f

                    var initialX = 0
                    var initialY = 0
                    var initialTouchX = 0f
                    var initialTouchY = 0f
                    var isDragging = false
                    var downTime = 0L
                    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

                    @Suppress("ClickableViewAccessibility")
                    setOnTouchListener { v, event ->
                        when (event.action) {
                            MotionEvent.ACTION_DOWN -> {
                                initialX = params.x
                                initialY = params.y
                                initialTouchX = event.rawX
                                initialTouchY = event.rawY
                                isDragging = false
                                downTime = System.currentTimeMillis()
                                alpha = 1.0f
                                performHapticTick(v)
                                showRemoveTarget()
                                handler.removeCallbacks(idleDockRunnable)
                                true
                            }
                            MotionEvent.ACTION_MOVE -> {
                                val dx = (event.rawX - initialTouchX).toInt()
                                val dy = (event.rawY - initialTouchY).toInt()
                                if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                                    isDragging = true
                                }
                                if (isDragging) {
                                    params.x = initialX + dx
                                    params.y = initialY + dy
                                    try {
                                        windowManager?.updateViewLayout(floatingView, params)
                                    } catch (_: Exception) {}

                                    checkRemoveTargetHover(event.rawX, event.rawY, params.x, params.y)
                                }
                                true
                            }
                            MotionEvent.ACTION_UP -> {
                                alpha = 0.9f
                                val dx = kotlin.math.abs(event.rawX - initialTouchX)
                                val dy = kotlin.math.abs(event.rawY - initialTouchY)
                                val duration = System.currentTimeMillis() - downTime

                                val droppedOverRemove = isPointOverRemoveTarget(event.rawX, event.rawY, params.x, params.y)
                                hideRemoveTarget()

                                if (droppedOverRemove) {
                                    performStrongHaptic()
                                    stopSelfCleanly()
                                    return@setOnTouchListener true
                                }

                                if (isDragging && (dx > touchSlop || dy > touchSlop)) {
                                    prefs.edit().putInt(KEY_BUBBLE_X, params.x).putInt(KEY_BUBBLE_Y, params.y).apply()
                                    resetIdleDockTimer()
                                } else if (duration < 400L) {
                                    if (verdictView == null && scanningScrimView == null) {
                                        toggleMenuOverlay(params.x, params.y)
                                    }
                                }
                                true
                            }
                            else -> false
                        }
                    }
                }

                floatingView = composeView
                windowManager?.addView(floatingView, params)
                resetIdleDockTimer()
            } catch (e: Exception) {
                Log.e(TAG, "Failed in createFloatingBubble: ${e.message}", e)
                stopSelfCleanly()
            }
        }
    }

    private fun showRemoveTarget() {
        if (removeTargetView != null) return
        val sizePx = (72 * resources.displayMetrics.density).toInt()
        val params = overlayLayoutParams(
            width = sizePx,
            height = sizePx,
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            x = 0,
            y = 80,
            focusable = false
        )

        val composeView = ComposeView(this).apply {
            overlayHost?.attachToComposeView(this)
            setContent {
                DeceptiGuardTheme {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(ComposeColor(0xFFEF4444).copy(alpha = 0.85f))
                            .border(2.dp, ComposeColor.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Close, contentDescription = "Remove Lens", tint = ComposeColor.White, modifier = Modifier.size(28.dp))
                            Text("Remove", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ComposeColor.White)
                        }
                    }
                }
            }
        }
        removeTargetView = composeView
        try {
            windowManager?.addView(removeTargetView, params)
        } catch (_: Exception) {}
    }

    private fun checkRemoveTargetHover(rawX: Float, rawY: Float, bubbleX: Int = 0, bubbleY: Int = 0) {
        val view = removeTargetView ?: return
        val isHovering = isPointOverRemoveTarget(rawX, rawY, bubbleX, bubbleY)
        view.alpha = if (isHovering) 1.0f else 0.7f
    }

    private fun hideRemoveTarget() {
        val current = removeTargetView ?: return
        removeTargetView = null
        try {
            windowManager?.removeViewImmediate(current)
        } catch (_: Exception) {
            try { windowManager?.removeView(current) } catch (_: Exception) {}
        }
    }

    private fun toggleMenuOverlay(bubbleX: Int, bubbleY: Int) {
        serviceScope.launch(Dispatchers.Main) {
            if (verdictView != null || scanningScrimView != null) return@launch
            if (menuView != null) {
                removeMenu()
                return@launch
            }

            val showCoachTip = !prefs.getBoolean(KEY_COACH_TIP_DISMISSED, false)

            val params = overlayLayoutParams(
                width = WindowManager.LayoutParams.WRAP_CONTENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.TOP or Gravity.START,
                x = (bubbleX + 10).coerceAtLeast(16),
                y = (bubbleY + 60).coerceAtLeast(80),
                focusable = true
            )

            val composeView = ComposeView(this@FloatingScannerService).apply {
                overlayHost?.attachToComposeView(this)
                setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_OUTSIDE) {
                        removeMenu()
                        true
                    } else {
                        false
                    }
                }
                setContent {
                    DeceptiGuardTheme {
                        Surface(
                            color = ComposeColor(0xFF0F172A).copy(alpha = 0.95f),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, ComposeColor(0xFF334155)),
                            shadowElevation = 16.dp,
                            modifier = Modifier.padding(8.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(220.dp)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (showCoachTip) {
                                    Surface(
                                        color = ComposeColor(0xFF3B82F6).copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Tap to scan whatever is on your screen.",
                                                fontSize = 11.sp,
                                                color = ComposeColor(0xFF93C5FD),
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { prefs.edit().putBoolean(KEY_COACH_TIP_DISMISSED, true).apply() },
                                                modifier = Modifier.size(16.dp)
                                            ) {
                                                Icon(Icons.Default.Close, contentDescription = "Dismiss Tip", tint = ComposeColor.White)
                                            }
                                        }
                                    }
                                }

                                Text("DeceptiGuard Lens", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ComposeColor.White)

                                MenuChipItem(icon = Icons.Default.Fullscreen, label = "Scan Screen") {
                                    removeMenu()
                                    triggerScan("BOTH")
                                }
                                MenuChipItem(icon = Icons.Default.QrCode, label = "QR only") {
                                    removeMenu()
                                    triggerScan("QR")
                                }
                                MenuChipItem(icon = Icons.Default.TextFields, label = "Text only") {
                                    removeMenu()
                                    triggerScan("OCR")
                                }
                                MenuChipItem(icon = Icons.Default.ContentPaste, label = "Clipboard link") {
                                    removeMenu()
                                    inspectClipboardLink()
                                }
                                MenuChipItem(icon = Icons.Default.Close, label = "Close", isDestructive = true) {
                                    stopSelfCleanly()
                                }
                            }
                        }
                    }
                }
            }

            menuView = composeView
            try {
                windowManager?.addView(menuView, params)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to display menu: ${e.message}", e)
                menuView = null
            }
        }
    }

    @Composable
    private fun MenuChipItem(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
        isDestructive: Boolean = false,
        onClick: () -> Unit
    ) {
        Surface(
            color = if (isDestructive) ComposeColor(0xFFEF4444).copy(alpha = 0.15f) else ComposeColor(0xFF1E293B),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isDestructive) ComposeColor(0xFFEF4444) else ComposeColor(0xFF60A5FA),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDestructive) ComposeColor(0xFFEF4444) else ComposeColor.White
                )
            }
        }
    }

    private fun inspectClipboardLink() {
        val clipText = (getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
            ?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        val found = PiiSanitizer.extractUrls(clipText).firstOrNull() ?: clipText

        if (found.isBlank()) {
            Toast.makeText(applicationContext, "No link found in clipboard", Toast.LENGTH_SHORT).show()
            return
        }

        serviceScope.launch(Dispatchers.IO) {
            ThreatRepository.init(this@FloatingScannerService)
            val res = ThreatAnalyzer.analyzeLink(found)
            val scanResult = ImageScanResult(
                ocrText = found,
                sanitizedText = found,
                qrFindings = listOf(com.example.myapplication.domain.QrPayloadInspection(found, "URL", res.score, res.severity, res.reasons)),
                heuristicSignals = emptyList(),
                score = res.score,
                severity = res.severity,
                reasons = res.reasons,
                offline = res.offline
            )

            ThreatRepository.recordAnalysis(
                sanitizedTitle = found,
                modality = "URL",
                score = res.score,
                severity = res.severity,
                reasons = res.reasons,
                sourceType = "OVERLAY",
                sender = "ClipboardOverlay",
                triggerOverlay = true
            )

            withContext(Dispatchers.Main) {
                showVerdictOverlay(scanResult)
            }
        }
    }

    private fun triggerScan(mode: String) {
        if (isScanInProgress) return
        isScanInProgress = true
        sScanMode = mode

        showScanningScrim()

        sResultCode = 0
        sResultData = null
        ScreenCaptureActivity.startCaptureRequest(this, mode)
    }

    private fun showScanningScrim() {
        serviceScope.launch(Dispatchers.Main) {
            removeMenu()
            removeVerdictCard()

            val params = overlayLayoutParams(
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.MATCH_PARENT,
                gravity = Gravity.CENTER,
                focusable = false
            )

            val composeView = ComposeView(this@FloatingScannerService).apply {
                overlayHost?.attachToComposeView(this)
                setContent {
                    DeceptiGuardTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(ComposeColor.Black.copy(alpha = 0.5f))
                                .clickable {
                                    isScanInProgress = false
                                    removeScanningScrim()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CircularProgressIndicator(color = ComposeColor(0xFF3B82F6), strokeWidth = 3.dp)
                                Surface(
                                    color = ComposeColor(0xFF0F172A),
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, ComposeColor(0xFF334155))
                                ) {
                                    Text(
                                        text = "Analyzing on your device...",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ComposeColor.White,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                                Text("Tap anywhere to cancel", fontSize = 11.sp, color = ComposeColor(0xFF94A3B8))
                            }
                        }
                    }
                }
            }

            scanningScrimView = composeView
            try {
                windowManager?.addView(scanningScrimView, params)
            } catch (_: Exception) {
                scanningScrimView = null
            }
        }
    }

    private fun removeScanningScrim() {
        val current = scanningScrimView ?: return
        scanningScrimView = null
        try {
            windowManager?.removeViewImmediate(current)
        } catch (_: Exception) {
            try { windowManager?.removeView(current) } catch (_: Exception) {}
        }
    }

    private fun captureScreenAndScan() {
        val resultCode = sResultCode
        val resultData = sResultData
        sResultCode = 0
        sResultData = null

        if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
            isScanInProgress = false
            removeScanningScrim()
            serviceScope.launch(Dispatchers.Main) {
                Toast.makeText(applicationContext, "Screen capture consent required", Toast.LENGTH_SHORT).show()
            }
            return
        }

        serviceScope.launch(Dispatchers.IO) {
            var localReader: ImageReader? = null
            var localDisplay: VirtualDisplay? = null
            var localProjection: MediaProjection? = null
            var localCallback: MediaProjection.Callback? = null

            try {
                val (width, height, density) = getScreenMetrics()
                localReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                imageReader = localReader

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification(),
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Switching foreground service to MEDIA_PROJECTION failed: ${e.message}")
                    }
                }

                val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                localProjection = projectionManager.getMediaProjection(resultCode, resultData)
                if (localProjection == null) {
                    withContext(Dispatchers.Main) {
                        removeScanningScrim()
                        Toast.makeText(applicationContext, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                mediaProjection = localProjection

                localCallback = object : MediaProjection.Callback() {
                    override fun onStop() {
                        releaseCaptureResources(localDisplay, localReader, null, null)
                    }
                }
                projectionCallback = localCallback
                localProjection.registerCallback(localCallback, Handler(Looper.getMainLooper()))

                localDisplay = localProjection.createVirtualDisplay(
                    "DeceptiGuardLensCapture",
                    width,
                    height,
                    density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    localReader.surface,
                    null,
                    null
                )
                virtualDisplay = localDisplay

                withContext(Dispatchers.Main) {
                    floatingView?.visibility = View.INVISIBLE
                }
                delay(400)

                val image = localReader.acquireLatestImage()

                withContext(Dispatchers.Main) {
                    floatingView?.visibility = View.VISIBLE
                }

                if (image == null) {
                    withContext(Dispatchers.Main) {
                        removeScanningScrim()
                        Toast.makeText(applicationContext, "No screen frame captured", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val capturedBitmap = try {
                    imageToBitmap(image, width, height)
                } finally {
                    image.close()
                }

                releaseCaptureResources(localDisplay, localReader, localProjection, localCallback)
                localDisplay = null
                localReader = null
                localProjection = null
                localCallback = null
                virtualDisplay = null
                imageReader = null
                mediaProjection = null
                projectionCallback = null

                if (capturedBitmap == null || capturedBitmap.width <= 0 || capturedBitmap.height <= 0) {
                    withContext(Dispatchers.Main) {
                        removeScanningScrim()
                        Toast.makeText(applicationContext, "Invalid captured frame", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                ThreatRepository.init(this@FloatingScannerService)
                val scanResult = when (sScanMode) {
                    "QR" -> ImageScannerEngine.scanQrOnly(applicationContext, capturedBitmap)
                    "OCR" -> ImageScannerEngine.scanOcrOnly(applicationContext, capturedBitmap)
                    else -> ImageScannerEngine.scanBitmap(applicationContext, capturedBitmap, "ScreenOverlayCapture")
                }

                val nothingFound = when (sScanMode) {
                    "QR" -> scanResult.qrFindings.isEmpty()
                    "OCR" -> scanResult.ocrText.isBlank()
                    else -> scanResult.ocrText.isBlank() && scanResult.qrFindings.isEmpty()
                }

                if (nothingFound) {
                    withContext(Dispatchers.Main) {
                        removeScanningScrim()
                        Toast.makeText(applicationContext, "No QR code or text found on screen", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                ThreatRepository.recordAnalysis(
                    sanitizedTitle = scanResult.sanitizedText.ifBlank {
                        scanResult.qrFindings.firstOrNull()?.rawValue ?: "Screen Overlay Capture"
                    },
                    modality = if (scanResult.qrFindings.isNotEmpty()) "QR" else "OCR",
                    score = scanResult.score,
                    severity = scanResult.severity,
                    reasons = scanResult.reasons,
                    sourceType = "OVERLAY",
                    sender = "Screen Capture",
                    triggerOverlay = true
                )

                withContext(Dispatchers.Main) {
                    removeScanningScrim()
                    showVerdictOverlay(scanResult)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Screen scan error: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    removeScanningScrim()
                    floatingView?.visibility = View.VISIBLE
                    Toast.makeText(applicationContext, "Scan failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                releaseCaptureResources(localDisplay, localReader, localProjection, localCallback)
                if (virtualDisplay === localDisplay) virtualDisplay = null
                if (imageReader === localReader) imageReader = null
                if (mediaProjection === localProjection) mediaProjection = null
                if (projectionCallback === localCallback) projectionCallback = null
                isScanInProgress = false

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification(),
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    } catch (_: Exception) {}
                }
            }
        }
    }

    private fun getScreenMetrics(): Triple<Int, Int, Int> {
        val density = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager?.currentWindowMetrics?.bounds
            Triple(bounds?.width() ?: 1080, bounds?.height() ?: 1920, density)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager?.defaultDisplay?.getRealMetrics(metrics)
            Triple(
                if (metrics.widthPixels > 0) metrics.widthPixels else 1080,
                if (metrics.heightPixels > 0) metrics.heightPixels else 1920,
                density
            )
        }
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.apply { rewind() }
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

        if (rowStride == width * pixelStride) {
            output.copyPixelsFromBuffer(buffer)
            return output
        }

        val paddedWidth = (rowStride / pixelStride).coerceAtLeast(width)
        val temp = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        temp.copyPixelsFromBuffer(buffer)
        Canvas(output).drawBitmap(
            temp,
            Rect(0, 0, width, height),
            Rect(0, 0, width, height),
            null
        )
        temp.recycle()
        return output
    }

    private fun releaseCaptureResources(
        display: VirtualDisplay?,
        reader: ImageReader?,
        projection: MediaProjection?,
        callback: MediaProjection.Callback?
    ) {
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        if (projection != null && callback != null) {
            try { projection.unregisterCallback(callback) } catch (_: Exception) {}
        }
        try { projection?.stop() } catch (_: Exception) {}
    }

    private fun showVerdictOverlay(result: ImageScanResult) {
        serviceScope.launch(Dispatchers.Main) {
            removeMenu()
            removeVerdictCard()

            // Logic-adjacent danger check edit using RiskBand
            val band = RiskBand.fromScore(result.score)
            val isDangerous = band == RiskBand.CRITICAL || band == RiskBand.HIGH || band == RiskBand.MEDIUM

            if (isDangerous) {
                hasThreatDot = true
                performStrongHaptic()
            } else {
                hasThreatDot = false
            }

            val payload = result.qrFindings.firstOrNull()?.rawValue.orEmpty()
            val host = try { Uri.parse(payload).host ?: payload } catch (_: Exception) { payload }

            val params = overlayLayoutParams(
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                x = 0,
                y = 48,
                focusable = true
            )

            val composeView = ComposeView(this@FloatingScannerService).apply {
                overlayHost?.attachToComposeView(this)
                setContent {
                    DeceptiGuardTheme {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.5.dp, if (isDangerous) ComposeColor(0xFFEF4444) else ComposeColor(0xFF10B981)),
                                shadowElevation = 24.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    // Left accent bar in band color
                                    Box(
                                        modifier = Modifier
                                            .width(8.dp)
                                            .fillMaxHeight()
                                            .background(if (isDangerous) ComposeColor(0xFFEF4444) else ComposeColor(0xFF10B981))
                                    )

                                    Column(
                                        modifier = Modifier
                                            .padding(16.dp)
                                            .weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                RiskRing(score = result.score)
                                                Column {
                                                    Text(
                                                        text = if (isDangerous) "HIGH RISK THREAT DETECTED" else "SAFE CONTENT VERIFIED",
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp,
                                                        color = if (isDangerous) ComposeColor(0xFFEF4444) else ComposeColor(0xFF10B981)
                                                    )
                                                    Text(
                                                        text = plainLanguageReason(result.reasons.firstOrNull() ?: "Scan complete"),
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }

                                        if (payload.isNotBlank()) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Text("Payload:", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    Text(host, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { removeVerdictCard() },
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Dismiss", fontSize = 11.sp)
                                            }

                                            Button(
                                                onClick = {
                                                    removeVerdictCard()
                                                    val intent = Intent(this@FloatingScannerService, MainActivity::class.java).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        putExtra("OPEN_TAB", 5)
                                                    }
                                                    startActivity(intent)
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.weight(1.2f)
                                            ) {
                                                Text("Open Details", fontSize = 11.sp)
                                            }

                                            if (payload.startsWith("http://") || payload.startsWith("https://")) {
                                                Button(
                                                    onClick = {
                                                        if (isDangerous) {
                                                            Toast.makeText(applicationContext, "Blocked opening high-risk link", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            try {
                                                                startActivity(
                                                                    Intent(Intent.ACTION_VIEW, Uri.parse(payload)).apply {
                                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                    }
                                                                )
                                                            } catch (_: Exception) {}
                                                        }
                                                        removeVerdictCard()
                                                    },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = if (isDangerous) ComposeColor(0xFFEF4444) else ComposeColor(0xFF10B981)
                                                    ),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.weight(1.2f)
                                                ) {
                                                    Text(if (isDangerous) "Blocked" else "Open Link", fontSize = 11.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            verdictView = composeView
            try {
                windowManager?.addView(verdictView, params)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add verdict card: ${e.message}", e)
                verdictView = null
            }

            if (!isDangerous && prefs.getBoolean(KEY_AUTO_HIDE, true)) {
                serviceScope.launch {
                    delay(6000L)
                    withContext(Dispatchers.Main) {
                        removeVerdictCard()
                    }
                }
            }
        }
    }

    private fun removeMenu() {
        val current = menuView ?: return
        menuView = null
        try {
            windowManager?.removeViewImmediate(current)
        } catch (_: Exception) {
            try { windowManager?.removeView(current) } catch (_: Exception) {}
        }
    }

    private fun removeVerdictCard() {
        val current = verdictView ?: return
        verdictView = null
        try {
            windowManager?.removeViewImmediate(current)
        } catch (_: Exception) {
            try { windowManager?.removeView(current) } catch (_: Exception) {}
        }
    }

    private fun removeFloatingBubble() {
        val current = floatingView ?: return
        floatingView = null
        try {
            windowManager?.removeViewImmediate(current)
        } catch (_: Exception) {
            try { windowManager?.removeView(current) } catch (_: Exception) {}
        }
    }

    private fun stopSelfCleanly() {
        isRunning = false
        isScanInProgress = false
        sResultCode = 0
        sResultData = null
        handler.removeCallbacks(idleDockRunnable)
        releaseCaptureResources(virtualDisplay, imageReader, mediaProjection, projectionCallback)
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        projectionCallback = null
        removeMenu()
        removeScanningScrim()
        removeVerdictCard()
        hideRemoveTarget()
        removeFloatingBubble()
        overlayHost?.destroy()
        overlayHost = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        stopSelfCleanly()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FloatingScannerService"
        private const val CHANNEL_ID = "deceptiguard_overlay_channel"
        private const val NOTIFICATION_ID = 9999
        private const val PREFS_NAME = "floating_scanner_prefs"

        private const val KEY_BUBBLE_X = "prefs_bubble_x"
        private const val KEY_BUBBLE_Y = "prefs_bubble_y"
        private const val KEY_COACH_TIP_DISMISSED = "prefs_coach_tip_dismissed"
        const val KEY_BUBBLE_SIZE = "prefs_bubble_size"
        const val KEY_AUTO_HIDE = "prefs_auto_hide_verdict"
        const val KEY_HAPTICS = "prefs_haptics_enabled"
        const val KEY_EDGE_DOCKING = "prefs_edge_docking_enabled"

        const val ACTION_CAPTURE_SCREEN = "com.example.myapplication.ACTION_CAPTURE_SCREEN"
        const val ACTION_STOP_OVERLAY = "com.example.myapplication.ACTION_STOP_OVERLAY"
        const val ACTION_SHOW_OVERLAY = "com.example.myapplication.ACTION_SHOW_OVERLAY"

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        var isRunning: Boolean
            get() = _isRunningFlow.value
            set(value) { _isRunningFlow.value = value }

        var isScanInProgress: Boolean = false
        var sScanMode: String = "BOTH"
        private var sResultCode: Int = 0
        private var sResultData: Intent? = null

        fun handleScreenCaptureResult(context: Context, resultCode: Int, data: Intent, mode: String = "BOTH") {
            sResultCode = resultCode
            sResultData = data
            sScanMode = mode
            val intent = Intent(context, FloatingScannerService::class.java).apply {
                action = ACTION_CAPTURE_SCREEN
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                isScanInProgress = false
                Log.e(TAG, "Failed to start capture service: ${e.message}", e)
            }
        }
    }
}
