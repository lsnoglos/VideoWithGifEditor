package com.antoniopennino.thecut

import android.graphics.Bitmap
import com.antonkarpenko.ffmpegkit.FFmpegKit
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** One worker owns the sample files. Keep only three display buffers, even on long clips. */
internal class ColorSample(cache: File) : java.io.Closeable {
    private val dir = File(cache,"grade_${java.util.UUID.randomUUID()}").apply { mkdirs() }
    private val source = File(dir,"input.y4m")
    private val output = File(dir,"display.rgba")
    private var width = 0
    private var height = 0
    private var stride = 0
    private var display = emptyList<Bitmap>()
    private var next = 0
    private lateinit var bytes: ByteBuffer
    var frames = 1
        private set

    private fun ff(vararg args: String) {
        val flags = arrayOf("-y","-loglevel","error","-nostats","-filter_threads","1","-threads","1")
        val session = FFmpegKit.executeWithArguments(arrayOf(*flags, *args))
        check(session.returnCode?.isValueSuccess == true)
    }

    fun prepare(path: String, photo: Boolean, start: Long, length: Long) {
        val seek = if (photo) emptyArray<String>() else arrayOf("-ss",(start/1000.0).toString(),"-t",(length/1000.0).toString())
        val scale = "scale='min(384,iw)':'min(384,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2,setsar=1,format=yuv420p"
        fun extract(still: Boolean) {
            val filter = if (still) scale else "fps=10:round=up,$scale"
            ff(*seek,"-i",path,"-an","-sn","-vf",filter,"-frames:v",if (still) "1" else "30",
                "-f","yuv4mpegpipe",source.path)
        }
        extract(photo)
        RandomAccessFile(source,"r").use { input ->
            val fields = input.readLine().split(" ")
            width = fields.first { it.startsWith("W") }.drop(1).toInt()
            height = fields.first { it.startsWith("H") }.drop(1).toInt()
            require(width in 2..384 && height in 2..384)
            val remaining = input.length()-input.filePointer
            // FFmpeg's 4:2:0 stream prefixes each picture with "FRAME\n".
            frames = (remaining/(6+width*height*3/2)).toInt().coerceAtMost(30)
        }
        if (frames==0 && !photo) {
            extract(true)
            frames=1
        }
        require(frames>0)
        stride=width*height*4
        bytes=ByteBuffer.allocateDirect(stride)
        display=List(3) { Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888) }
    }

    private var cached: String? = null
    fun draw(filter: String, frame: Int, loop: Boolean): Bitmap {
        val index=frame.coerceIn(0,frames-1)
        if (cached!=filter) {
            cached=null
            val seek=if (!loop && index>0) arrayOf("-ss",(index/10.0).toString()) else emptyArray<String>()
            ff(*seek,"-i",source.path,"-vf",filter.ifEmpty { "null" },
                "-frames:v",if (loop) frames.toString() else "1",
                "-threads","1","-pix_fmt","rgba","-f","rawvideo",output.path)
            if (output.length()>=frames.toLong()*stride) cached=filter
        }
        RandomAccessFile(output,"r").use { input ->
            if (cached==filter) input.seek(index.toLong()*stride)
            bytes.clear()
            while (bytes.hasRemaining()) check(input.channel.read(bytes)>0)
            bytes.flip()
        }
        val bitmap=display[next]
        next=(next+1)%display.size
        bitmap.copyPixelsFromBuffer(bytes)
        return bitmap
    }

    override fun close() { dir.deleteRecursively() }
}
