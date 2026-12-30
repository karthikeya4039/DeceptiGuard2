package com.example.myapplication

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream

object VoskTranscriber {
    @Volatile
    private var loadedModel: Model? = null

    suspend fun getOrLoadModel(context: Context): Model? = withContext(Dispatchers.IO) {
        loadedModel?.let { return@withContext it }
        try {
            val destDir = File(context.filesDir, "model-en-in")
            if (!File(destDir, "uuid").exists()) {
                destDir.mkdirs()
                copyAssetFolder(context, "model-en-in", destDir)
            }
            val model = Model(destDir.absolutePath)
            loadedModel = model
            model
        } catch (e: Throwable) {
            android.util.Log.e("VoskTranscriber", "Failed to load Vosk model: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun copyAssetFolder(context: Context, assetPath: String, destDir: File) {
        val assets = context.assets.list(assetPath) ?: return
        if (assets.isEmpty()) {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            destDir.mkdirs()
            for (asset in assets) {
                val subAsset = "$assetPath/$asset"
                val subDest = File(destDir, asset)
                copyAssetFolder(context, subAsset, subDest)
            }
        }
    }

    suspend fun transcribePcm(context: Context, pcmBytes: ByteArray): String? = withContext(Dispatchers.IO) {
        val model = getOrLoadModel(context) ?: return@withContext null
        var recognizer: Recognizer? = null
        try {
            recognizer = Recognizer(model, 16000.0f)
            val chunkSize = 4096
            var offset = 0
            val textParts = mutableListOf<String>()

            while (offset < pcmBytes.size) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val chunk = pcmBytes.copyOfRange(offset, offset + len)
                if (recognizer.acceptWaveForm(chunk, len)) {
                    val resText = extractText(recognizer.result)
                    if (resText.isNotBlank()) textParts.add(resText)
                }
                offset += len
            }
            val finalResText = extractText(recognizer.finalResult)
            if (finalResText.isNotBlank()) textParts.add(finalResText)

            val fullText = textParts.joinToString(" ").trim()
            if (fullText.isNotBlank()) fullText else null
        } catch (e: Throwable) {
            android.util.Log.e("VoskTranscriber", "Transcription exception: ${e.javaClass.simpleName}")
            null
        } finally {
            try { recognizer?.close() } catch (_: Throwable) {}
        }
    }

    private fun extractText(jsonStr: String): String {
        return try {
            JSONObject(jsonStr).optString("text", "").trim()
        } catch (_: Exception) {
            ""
        }
    }
}
