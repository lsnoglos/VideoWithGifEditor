package com.antoniopennino.thecut.utils

import android.content.Context
import android.util.Log
import com.antonkarpenko.ffmpegkit.FFmpegKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AudioWaveformExtractor {
    private val extractionLock = Mutex()
    private val cache = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean = size > 12
    }

    /**
     * Extracts an audio waveform from a video or audio file using FFmpeg.
     * @param videoPath The absolute path to the media file.
     * @param targetSamples The number of data points (amplitudes) to generate (e.g. 500 for a detailed wave).
     * @return A FloatArray of normalized amplitudes (0.0 to 1.0), or null if extraction failed.
     */
    suspend fun extractWaveform(context: Context, videoPath: String, targetSamples: Int = 3000, startMs: Long = 0L, durationMs: Long? = null): FloatArray? = withContext(Dispatchers.IO) {
        extractionLock.withLock {
        val input = File(videoPath)
        val key = "$videoPath:${input.length()}:${input.lastModified()}:$targetSamples:$startMs:$durationMs"
        cache[key]?.let { return@withLock it }
        val pcmFile = File(context.cacheDir, "temp_waveform_${System.currentTimeMillis()}.pcm")
        
        try {
            // Extract audio as 16-bit PCM at a low sample rate (8000Hz is plenty for visualization)
            // -vn ignores video, -ac 1 means mono, -ar 8000 means 8000Hz, -f s16le means signed 16-bit little endian
            val seek = if (startMs > 0) "-ss ${startMs / 1000.0}" else ""
            val duration = durationMs?.takeIf { it > 0 }?.let { "-t ${it / 1000.0}" } ?: ""
            val command = "-y $seek -i \"$videoPath\" $duration -vn -ac 1 -ar 8000 -f s16le \"${pcmFile.absolutePath}\""
            
            val session = FFmpegKit.execute(command)
            if (!session.returnCode.isValueSuccess) {
                Log.e("AudioWaveformExtractor", "FFmpeg failed to extract PCM: ${session.failStackTrace}")
                return@withLock null
            }
            
            if (!pcmFile.exists() || pcmFile.length() == 0L) {
                return@withLock null
            }
            
            // Stream samples instead of loading a long recording into memory.
            val totalSamples = (pcmFile.length() / 2L)
            if (totalSamples <= 0L) return@withLock null
            val result = FloatArray(targetSamples)
            var maxGlobalAmp = 0f
            pcmFile.inputStream().buffered(32768).use { stream ->
                val buffer = ByteArray(32768)
                var sampleIndex = 0L
                var carry = -1
                while (true) {
                    val count = stream.read(buffer)
                    if (count <= 0) break
                    var i = 0
                    if (carry >= 0) {
                        val sample = (carry or (buffer[0].toInt() shl 8)).toShort().toInt()
                        val amp = kotlin.math.abs(sample.toFloat())
                        val bucket = ((sampleIndex * targetSamples) / totalSamples).toInt().coerceAtMost(targetSamples - 1)
                        result[bucket] = maxOf(result[bucket], amp)
                        maxGlobalAmp = maxOf(maxGlobalAmp, amp)
                        sampleIndex++
                        carry = -1
                        i = 1
                    }
                    while (i + 1 < count) {
                        val sample = ((buffer[i].toInt() and 0xff) or (buffer[i + 1].toInt() shl 8)).toShort().toInt()
                        val amp = kotlin.math.abs(sample.toFloat())
                        val bucket = ((sampleIndex * targetSamples) / totalSamples).toInt().coerceAtMost(targetSamples - 1)
                        result[bucket] = maxOf(result[bucket], amp)
                        maxGlobalAmp = maxOf(maxGlobalAmp, amp)
                        sampleIndex++
                        i += 2
                    }
                    if (i < count) carry = buffer[i].toInt() and 0xff
                }
            }

            // Normalize all values between 0.0 and 1.0 based on the highest peak
            if (maxGlobalAmp > 0) {
                for (i in 0 until targetSamples) {
                    result[i] = result[i] / maxGlobalAmp
                }
            }
            
            cache[key] = result
            return@withLock result
            
        } catch (e: Exception) {
            Log.e("AudioWaveformExtractor", "Error processing waveform", e)
            return@withLock null
        } finally {
            if (pcmFile.exists()) {
                pcmFile.delete()
            }
        }
        }
    }
}
