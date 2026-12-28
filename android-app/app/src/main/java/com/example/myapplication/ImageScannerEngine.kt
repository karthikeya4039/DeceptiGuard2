package com.example.myapplication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.example.myapplication.domain.ImageScanResult
import com.example.myapplication.domain.QrPayloadInspection
import com.example.myapplication.domain.RiskBand
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import kotlin.coroutines.resume

object ImageScannerEngine {

    private const val TAG = "ImageScannerEngine"

    suspend fun scanBitmap(
        context: Context,
        bitmap: Bitmap,
        sourceHint: String = "ImageScanner"
    ): ImageScanResult = coroutineScope {
        val ocrDeferred = async(Dispatchers.IO) { runOcrWithFallback(bitmap) }
        val qrDeferred = async(Dispatchers.IO) { inspectBarcodesBitmapWithFallback(bitmap) }

        val ocrText = ocrDeferred.await()
        val qrFindings = qrDeferred.await()

        val heuristics = mutableListOf<String>()
        val reasons = mutableListOf<String>()
        var score = 0
        var offline = false

        val sanitized = if (ocrText.isNotBlank()) PiiSanitizer.sanitize(ocrText) else ""
        if (sanitized.isNotBlank()) {
            val analysis = ThreatAnalyzer.analyze(sourceHint, sanitized)
            score = maxOf(score, analysis.score)
            reasons.addAll(analysis.reasons)
            offline = offline || analysis.offline
        }

        for (qr in qrFindings) {
            score = maxOf(score, qr.score)
            reasons.addAll(qr.reasons)
        }

        val receiptSignals = detectHeuristicReceiptOrTextSignals(ocrText, bitmap.width, bitmap.height)
        if (receiptSignals.isNotEmpty()) {
            heuristics.addAll(receiptSignals)
            reasons.addAll(receiptSignals)
            score = (score + 12).coerceAtMost(100)
        }

        if (ocrText.isBlank() && qrFindings.isEmpty()) {
            reasons.add("No QR code or text found on screen")
        } else if (score == 0 && reasons.isEmpty()) {
            reasons.add("No suspicious text, QR payload, or heuristic scam indicators found")
        }

        val band = RiskBand.fromScore(score)
        ImageScanResult(
            ocrText = ocrText.trim(),
            sanitizedText = sanitized.trim(),
            qrFindings = qrFindings,
            heuristicSignals = heuristics.distinct(),
            score = score,
            severity = band.label,
            reasons = reasons.distinct(),
            offline = offline
        )
    }

    suspend fun scanQrOnly(context: Context, bitmap: Bitmap): ImageScanResult {
        val qrFindings = inspectBarcodesBitmapWithFallback(bitmap)
        val reasons = mutableListOf<String>()
        var score = 0
        for (qr in qrFindings) {
            score = maxOf(score, qr.score)
            reasons.addAll(qr.reasons)
        }
        if (qrFindings.isEmpty()) {
            reasons.add("No QR code found on screen")
        }
        val band = RiskBand.fromScore(score)
        return ImageScanResult(
            ocrText = "",
            sanitizedText = "",
            qrFindings = qrFindings,
            heuristicSignals = emptyList(),
            score = score,
            severity = band.label,
            reasons = reasons.distinct(),
            offline = false
        )
    }

    suspend fun scanOcrOnly(context: Context, bitmap: Bitmap): ImageScanResult {
        val ocrText = runOcrWithFallback(bitmap)
        val sanitized = if (ocrText.isNotBlank()) PiiSanitizer.sanitize(ocrText) else ""
        val reasons = mutableListOf<String>()
        var score = 0
        var offline = false
        if (sanitized.isNotBlank()) {
            val analysis = ThreatAnalyzer.analyze("ScreenOverlayOCR", sanitized)
            score = maxOf(score, analysis.score)
            reasons.addAll(analysis.reasons)
            offline = analysis.offline
        } else {
            reasons.add("No text found on screen")
        }
        val band = RiskBand.fromScore(score)
        return ImageScanResult(
            ocrText = ocrText.trim(),
            sanitizedText = sanitized.trim(),
            qrFindings = emptyList(),
            heuristicSignals = emptyList(),
            score = score,
            severity = band.label,
            reasons = reasons.distinct(),
            offline = offline
        )
    }

    suspend fun scanUri(context: Context, uri: Uri): ImageScanResult {
        val loadedBitmap = decodeDownsampledBitmapFromUri(context, uri, 1280)
            ?: return ImageScanResult(
                ocrText = "",
                sanitizedText = "",
                qrFindings = emptyList(),
                heuristicSignals = emptyList(),
                score = 0,
                severity = RiskBand.SAFE.label,
                reasons = listOf("Unable to decode image file"),
                offline = true
            )

        val exifSignals = inspectExifHeuristics(context, uri)
        val baseResult = scanBitmap(context, loadedBitmap, sourceHint = "SharedImage")
        if (exifSignals.isEmpty()) return baseResult

        val mergedScore = (baseResult.score + 8).coerceAtMost(100)
        val mergedReasons = (baseResult.reasons + exifSignals).distinct()
        return baseResult.copy(
            heuristicSignals = (baseResult.heuristicSignals + exifSignals).distinct(),
            score = mergedScore,
            severity = RiskBand.fromScore(mergedScore).label,
            reasons = mergedReasons
        )
    }

    fun decodeDownsampledBitmapFromUri(context: Context, uri: Uri, maxDimension: Int = 1280): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }

            var inSampleSize = 1
            val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (longestSide / inSampleSize > maxDimension) {
                inSampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize.coerceAtLeast(1)
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun nv21ToBitmap(nv21: ByteArray, width: Int, height: Int, rotationDegrees: Int): Bitmap? {
        return try {
            val yuv = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, width, height), 80, out)
            val bytes = out.toByteArray()
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (rotationDegrees == 0) {
                raw
            } else {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "nv21ToBitmap error: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun inspectQrContent(raw: String): QrPayloadInspection {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        val kind = when {
            lower.startsWith("upi://pay") -> "UPI QR"
            lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.") -> "URL QR"
            lower.startsWith("tel:") || lower.startsWith("smsto:") || lower.startsWith("sms:") -> "CONTACT/SMS QR"
            else -> "TEXT"
        }

        val analysis = ThreatAnalyzer.analyzeQr(trimmed)
        var score = analysis.score
        val reasons = analysis.reasons.toMutableList()

        when (kind) {
            "UPI QR" -> {
                val params = trimmed.substringAfter("?", "").split("&").mapNotNull { pair ->
                    val idx = pair.indexOf("=")
                    if (idx <= 0) null
                    else {
                        val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8").lowercase()
                        val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                        k to v
                    }
                }.toMap()

                val payeeVpa = params["pa"].orEmpty().trim()
                val payeeName = params["pn"].orEmpty().trim()
                val amount = params["am"].orEmpty().trim()
                val merchantCode = params["mc"].orEmpty().trim()

                if (payeeVpa.isBlank() || "@" !in payeeVpa) {
                    score = maxOf(score, 85)
                    reasons.add("Heuristic UPI QR warning: Missing or malformed payee UPI ID")
                } else if (payeeVpa.matches(Regex("^[0-9]{7,}@.*"))) {
                    score = maxOf(score, 65)
                    reasons.add("Heuristic UPI QR warning: Numeric-heavy UPI handle ($payeeVpa)")
                }

                val amtVal = amount.toDoubleOrNull()
                if (amtVal != null && amtVal >= 5000.0 && merchantCode.isBlank()) {
                    score = maxOf(score, 72)
                    reasons.add("Heuristic UPI QR warning: High payment amount (₹$amount) without merchant code")
                } else if (amtVal != null && amtVal > 0.0) {
                    reasons.add("UPI QR specifies amount ₹$amount for ${payeeName.ifBlank { payeeVpa }}")
                }

                if (payeeName.isBlank()) {
                    score = maxOf(score, 55)
                    reasons.add("Heuristic UPI QR warning: Missing payee display name")
                }
            }
            "URL QR" -> {
                val normalizedUrl = if (lower.startsWith("www.")) "https://$trimmed" else trimmed
                try {
                    val host = URI(normalizedUrl).host?.lowercase().orEmpty()
                    if (host.startsWith("xn--")) {
                        score = maxOf(score, 85)
                        reasons.add("Heuristic QR URL warning: Punycode internationalized domain ($host)")
                    }
                } catch (_: Exception) {}
            }
            "CONTACT/SMS QR" -> {
                score = maxOf(score, 55)
                reasons.add("Heuristic QR warning: Direct dial or pre-filled SMS QR payload")
            }
        }

        return QrPayloadInspection(
            rawValue = trimmed,
            kind = kind,
            score = score.coerceIn(0, 100),
            severity = RiskBand.fromScore(score).label,
            reasons = reasons.distinct()
        )
    }

    private fun detectHeuristicReceiptOrTextSignals(ocrText: String, width: Int, height: Int): List<String> {
        val signals = mutableListOf<String>()
        val lower = ocrText.lowercase()
        val hasPaymentWords = listOf("invoice", "receipt", "paid", "txn", "transaction", "total", "balance", "upi", "bank")
            .any { it in lower }
        val hasScamWords = listOf("urgent", "verify", "suspended", "refund", "cashback", "otp", "pin", "kyc", "lottery")
            .any { it in lower }

        if (hasPaymentWords && hasScamWords) {
            signals.add("Heuristic receipt/alert check: Payment wording mixed with urgency or credential terms")
        }
        if (width > 0 && height > 0 && maxOf(width, height) < 320 && ocrText.isNotBlank()) {
            signals.add("Heuristic image check: Low-resolution image (${width}x${height})")
        }
        return signals
    }

    private fun inspectExifHeuristics(context: Context, uri: Uri): List<String> {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val software = exif.getAttribute(ExifInterface.TAG_SOFTWARE).orEmpty().lowercase()
                val editors = listOf("photoshop", "gimp", "canva", "picsart", "pixellab", "snapseed")
                if (editors.any { it in software }) {
                    listOf("Heuristic EXIF check: Image metadata mentions editing software")
                } else {
                    emptyList()
                }
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun runOcrWithFallback(bitmap: Bitmap): String {
        val primary = runOcr(bitmap)
        if (primary.isNotBlank()) return primary

        val scaled = scaleToMaxDimension(bitmap, 1280)
        return try {
            runOcr(scaled)
        } finally {
            if (scaled !== bitmap) {
                try { scaled.recycle() } catch (_: Exception) {}
            }
        }
    }

    private suspend fun runOcr(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { cont ->
            try {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (cont.isActive) cont.resume(result.text.orEmpty())
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "OCR failure: ${e.javaClass.simpleName}")
                        if (cont.isActive) cont.resume("")
                    }
            } catch (e: Exception) {
                Log.e(TAG, "OCR exception: ${e.javaClass.simpleName}")
                if (cont.isActive) cont.resume("")
            }
        }
    }

    private suspend fun inspectBarcodesBitmapWithFallback(bitmap: Bitmap): List<QrPayloadInspection> {
        // Fast pass 1: original bitmap
        val direct = detectQrOnce(bitmap)
        if (direct.isNotEmpty()) return direct

        // Fast pass 2: normalized ~1080px width bitmap for high-DPI screens
        val normalized = scaleToMaxDimension(bitmap, 1080)
        return try {
            detectQrOnce(normalized)
        } finally {
            if (normalized !== bitmap) {
                try { normalized.recycle() } catch (_: Exception) {}
            }
        }
    }

    private suspend fun detectQrOnce(bitmap: Bitmap): List<QrPayloadInspection> = withContext(Dispatchers.IO) {
        if (bitmap.width <= 0 || bitmap.height <= 0) return@withContext emptyList()
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        val scanner = BarcodeScanning.getClient(options)

        val rawValues = suspendCancellableCoroutine<List<String>> { cont ->
            try {
                scanner.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { barcodes ->
                        val values = barcodes.orEmpty().mapNotNull { it.rawValue?.trim() }.filter { it.isNotEmpty() }
                        Log.d(TAG, "BarcodeScanning found ${values.size} code(s)")
                        if (cont.isActive) cont.resume(values)
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "BarcodeScanning failure: ${e.javaClass.simpleName}")
                        if (cont.isActive) cont.resume(emptyList())
                    }
            } catch (e: Exception) {
                Log.e(TAG, "BarcodeScanning exception: ${e.javaClass.simpleName}")
                if (cont.isActive) cont.resume(emptyList())
            }
        }

        rawValues.distinct().map { inspectQrContent(it) }
    }

    private fun scaleToMaxDimension(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = maxOf(w, h)
        if (longest <= maxDim || w <= 0 || h <= 0) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
}