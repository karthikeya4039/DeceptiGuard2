package com.example.myapplication

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

object AudioDecoder {

    private const val MAX_DURATION_US = 300_000_000L // 5 minutes in microseconds

    suspend fun decodeToPcm16kMono(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
            extractor = MediaExtractor().apply {
                setDataSource(pfd.fileDescriptor)
            }

            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) {
                pfd.close()
                return@withContext null
            }

            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs > MAX_DURATION_US) {
                android.util.Log.w("AudioDecoder", "Audio file exceeds 5 minute limit ($durationUs us)")
                pfd.close()
                return@withContext null
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            val outputStream = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var isSawInputEOS = false
            var isSawOutputEOS = false

            val kTimeoutUs = 5000L

            while (!isSawOutputEOS) {
                if (!isSawInputEOS) {
                    val inputBufIndex = decoder.dequeueInputBuffer(kTimeoutUs)
                    if (inputBufIndex >= 0) {
                        val inputBuf = decoder.getInputBuffer(inputBufIndex) ?: break
                        val sampleSize = extractor.readSampleData(inputBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inputBufIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isSawInputEOS = true
                        } else {
                            val presentationTimeUs = extractor.sampleTime
                            decoder.queueInputBuffer(inputBufIndex, 0, sampleSize, presentationTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outputBufIndex = decoder.dequeueOutputBuffer(bufferInfo, kTimeoutUs)
                if (outputBufIndex >= 0) {
                    val outputBuf = decoder.getOutputBuffer(outputBufIndex)
                    if (outputBuf != null && bufferInfo.size > 0) {
                        val chunk = ByteArray(bufferInfo.size)
                        outputBuf.position(bufferInfo.offset)
                        outputBuf.get(chunk)
                        outputStream.write(chunk)
                    }
                    decoder.releaseOutputBuffer(outputBufIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isSawOutputEOS = true
                    }
                }
            }

            pfd.close()
            val rawPcm = outputStream.toByteArray()
            if (rawPcm.isEmpty()) return@withContext null

            resampleTo16kMono(rawPcm, sampleRate, channelCount)
        } catch (e: Throwable) {
            android.util.Log.e("AudioDecoder", "Audio decoding exception: ${e.javaClass.simpleName}")
            null
        } finally {
            try { decoder?.stop(); decoder?.release() } catch (_: Throwable) {}
            try { extractor?.release() } catch (_: Throwable) {}
        }
    }

    private fun resampleTo16kMono(pcm: ByteArray, sourceSampleRate: Int, sourceChannels: Int): ByteArray {
        val numShorts = pcm.size / 2
        val monoShorts = IntArray(numShorts / sourceChannels)
        var monoIdx = 0
        var i = 0
        while (i < numShorts) {
            var sum = 0
            for (ch in 0 until sourceChannels) {
                if (i + ch < numShorts) {
                    val b1 = pcm[(i + ch) * 2].toInt() and 0xFF
                    val b2 = pcm[(i + ch) * 2 + 1].toInt()
                    sum += (b2 shl 8) or b1
                }
            }
            monoShorts[monoIdx++] = sum / sourceChannels
            i += sourceChannels
        }

        val targetSampleRate = 16000
        if (sourceSampleRate == targetSampleRate) {
            val out = ByteArray(monoShorts.size * 2)
            for (idx in monoShorts.indices) {
                val s = monoShorts[idx].coerceIn(-32768, 32767)
                out[idx * 2] = (s and 0xFF).toByte()
                out[idx * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return out
        }

        val ratio = sourceSampleRate.toDouble() / targetSampleRate
        val outputLen = (monoShorts.size / ratio).toInt()
        val out = ByteArray(outputLen * 2)
        for (outIdx in 0 until outputLen) {
            val start = (outIdx * ratio).toInt().coerceAtMost(monoShorts.size - 1)
            val end = ((outIdx + 1) * ratio).toInt().coerceIn(start + 1, monoShorts.size)
            var sum = 0
            for (j in start until end) sum += monoShorts[j]
            val s = (sum / (end - start)).coerceIn(-32768, 32767)
            out[outIdx * 2] = (s and 0xFF).toByte()
            out[outIdx * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }
}
