package com.antoniopennino.thecut

import android.net.Uri
import com.antoniopennino.thecut.models.SubtitleCue
import com.antoniopennino.thecut.services.WhisperEngine
import com.antonkarpenko.ffmpegkit.FFmpegKit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object LocalCaptions {
    data class Track(val uri: Uri, val offset: Long, val length: Long, val start: Long)
    private val lock = Mutex()
    val names = arrayOf("Frases · documental","Palabra · limón","Palabra · coral","Palabra · cielo","Progresivo · blanco","Progresivo · oro","Progresivo · menta","Progresivo · rosa")
    val colors = listOf("#FFFFFF","#D9FF37","#FF8275","#72DBFF","#FFFFFF","#FFC851","#6BFFCD","#FFA2D7")

    suspend fun run(models: LocalModels, tracks: List<Track>, style: Int,
                    resolve: suspend (Uri)->String?, progress: (Int)->Unit): List<SubtitleCue> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val file = models.speech
                val result = mutableListOf<SubtitleCue>()
                val total = tracks.sumOf { it.length }.coerceAtLeast(1L)
                var finished = 0L
                try {
                    check(if (file.exists()) WhisperEngine.initFromFile(file.path)
                          else WhisperEngine.initFromAsset(models.host.assets))
                    for (track in tracks) {
                        ensureActive()
                        val path = resolve(track.uri) ?: error("Medio inaccesible")
                        val pcm = File.createTempFile("speech_",".pcm",models.host.cacheDir)
                        try {
                            val cmd = "-y -ss ${track.offset/1000.0} -t ${track.length/1000.0} -i \"$path\" -vn -ac 1 -ar 16000 -f s16le \"${pcm.path}\""
                            if (FFmpegKit.execute(cmd).returnCode?.isValueSuccess == true) {
                                pcm.inputStream().buffered().use { input ->
                                    val bytes = ByteArray(28*32000)
                                    var pos = 0L
                                    while (true) {
                                        ensureActive()
                                        var count = 0
                                        while (count < bytes.size) {
                                            val read = input.read(bytes,count,bytes.size-count)
                                            if (read<=0) break
                                            count += read
                                        }
                                        if (count<32) break
                                        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                        val samples = FloatArray(count/2) { shorts.get(it)/32768f }
                                        val stop = minOf(track.length,pos+count/32L)
                                        val start = track.start+pos
                                        val limit = track.start+stop
                                        if (samples.any { kotlin.math.abs(it)>0.003f }) {
                                            for (segment in WhisperEngine.transcribe(samples,"es",3)) {
                                                val a = maxOf(start+segment.startMs,result.lastOrNull()?.endTimeMs ?: 0L)
                                                val b = minOf(limit,start+segment.endMs)
                                                if (b<=a || segment.text.isBlank()) continue
                                                if (style==0) {
                                                    result.add(SubtitleCue(a,b,segment.text))
                                                    continue
                                                }
                                                val words = segment.text.trim().split(Regex("\\s+"))
                                                val marks = segment.words.filter { it.text.firstOrNull()?.isWhitespace()==true && it.text.isNotBlank() }.map { start+it.startMs }
                                                val times = (if (marks.size == words.size) listOf(a)+marks.drop(1)+b else listOf(a)+marks+b)
                                                val aligned = times.size==words.size+1 && times.zipWithNext().all { it.second>it.first }
                                                var group = ""
                                                words.forEachIndexed { i,word ->
                                                    val from = if (aligned) times[i] else a+(b-a)*i/words.size
                                                    val to = if (aligned) times[i+1] else a+(b-a)*(i+1)/words.size
                                                    if (style<4 || i%4==0 || group.length+word.length>28) group=""
                                                    group = (group+" "+word).trim()
                                                    if (to>from) result.add(SubtitleCue(from,to,group))
                                                }
                                            }
                                        }
                                        pos=stop
                                        progress(((finished+pos)*100/total).toInt())
                                        if (pos>=track.length) break
                                    }
                                }
                            }
                        } finally { pcm.delete() }
                        finished += track.length
                    }
                    result.toList()
                } finally { WhisperEngine.release() }
            }
        }

    fun script(cues: List<SubtitleCue>, duration: Long): String = buildString {
        fun stamp(ms: Long) = java.lang.String.format(java.util.Locale.US,"%02d:%02d:%02d.%03d",ms/3600000,ms/60000%60,ms/1000%60,ms%1000)
        var end = 0L
        var start = 0L
        var line = ""
        fun flush() {
            if (line.isNotBlank()) appendLine("[${stamp(start)} – ${stamp(end)}] $line")
            line=""
        }
        fun pause(until: Long) {
            if (until-end>=650L) {
                flush()
                appendLine("[${stamp(end)} – ${stamp(until)}] [Pausa sin diálogo detectado]")
            }
        }
        for (cue in cues.sortedBy { it.startTimeMs }) {
            pause(cue.startTimeMs)
            if (line.isEmpty()) start=cue.startTimeMs
            if (line.isNotBlank() && cue.text.startsWith("$line ")) line=cue.text
            else {
                if (line.isNotBlank() && (line.contains(' ') || cue.text.contains(' ') || end-start>4500L)) {
                    flush()
                    start=cue.startTimeMs
                }
                line=(line+" "+cue.text).trim()
            }
            end=cue.endTimeMs
            if (line.lastOrNull() in listOf('.', '?','!')) flush()
        }
        flush()
        pause(duration)
    }
}