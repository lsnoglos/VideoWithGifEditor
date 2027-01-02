package com.antoniopennino.thecut

import android.graphics.*
import android.media.MediaMetadataRetriever
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.antoniopennino.thecut.models.ClipFrame
import com.antoniopennino.thecut.models.FramePoint
import kotlinx.coroutines.*
import java.nio.ByteOrder
import java.nio.ByteBuffer
import java.io.File

internal class People(val models: LocalModels, val path: String, val photo: Boolean,
                      val offset: Long, val duration: Long) {
    private val reader = MediaMetadataRetriever()
    private var detector: PoseLandmarker? = null
    private var first: Bitmap? = null
    private var width=0
    private var height=0
    private data class Body(val i: Int,val x: Float,val y: Float,val size: Float)
    private var subjects = listOf<Body>()
    private fun frame(ms: Long): Bitmap {
        first?.let { if (ms==0L || photo) return it }
        val us=(ms+offset)*1000
        val raw=if (Build.VERSION.SDK_INT>=27)
            reader.getScaledFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST,480,480)
        else reader.getFrameAtTime(us,MediaMetadataRetriever.OPTION_CLOSEST)
        val bmp=checkNotNull(raw)
        return if (bmp.config==Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888,false)
    }
    private fun detect(bmp: Bitmap, action: (List<Body>,(Int)->ByteArray)->Unit) {
        val image=BitmapImageBuilder(bmp).build()
        try {
            val result=checkNotNull(detector).detect(image)
            val masks=result.segmentationMasks().orElse(emptyList())
            try {
                val people=result.landmarks().mapIndexed { i,pts ->
                    val x=(pts[11].x()+pts[12].x())/2f
                    val y=(pts[11].y()+pts[12].y())/2f
                    Body(i,x,y,kotlin.math.abs(pts[11].x()-pts[12].x()))
                }
                action(people) { i ->
                    val m=masks[i]
                    val data=ByteBufferExtractor.extract(m).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    val mw=m.width
                    val mh=m.height
                    ByteArray(256*256) { j ->
                        val p=data.get((j/256*mh/256)*mw+(j%256*mw/256))
                        ((p-0.22f)*460f).toInt().coerceIn(0,255).toByte()
                    }
                }
            } finally { masks.forEach { it.close() } }
        } finally { image.close() }
    }
    fun open(): Pair<Bitmap,Int> {
        val bytes=models.pose.readBytes()
        val buffer=ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes); buffer.rewind()
        val options=PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buffer).build())
            .setNumPoses(4).setOutputSegmentationMasks(true).build()
        detector=PoseLandmarker.createFromOptions(models.host,options)
        if (photo) {
            val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeFile(path,opts)
            width=opts.outWidth; height=opts.outHeight
            opts.inJustDecodeBounds=false
            while(maxOf(width,height)/opts.inSampleSize.coerceAtLeast(1)>800) opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
            first=checkNotNull(BitmapFactory.decodeFile(path,opts))
        } else {
            reader.setDataSource(path)
            width=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            height=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            if ((reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0)%180!=0) {
                val w=width; width=height; height=w
            }
            first=frame(0)
        }
        val source=checkNotNull(first)
        detect(source) { people,_ -> subjects=people }
        val preview=source.copy(Bitmap.Config.ARGB_8888,true)
        val canvas=Canvas(preview)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign=Paint.Align.CENTER; textSize=25f }
        for (body in subjects) {
            val x=body.x*preview.width
            val y=body.y*preview.height
            paint.color=Color.rgb(77,54,200)
            canvas.drawCircle(x,y,20f,paint)
            paint.color=Color.WHITE
            canvas.drawText((body.i+1).toString(),x,y+9,paint)
        }
        return preview to subjects.size
    }
    fun close() { detector?.close(); reader.release() }

    suspend fun follow(person: Int, mask: File?, progress: (Int)->Unit): ClipFrame {
        var target=subjects[person]
        var x=target.x
        var y=target.y
        val points=mutableListOf<FramePoint>()
        val step=if(mask==null) maxOf(250L,duration/90L) else 100L
        val count=if(photo) 1 else ((duration+step-1)/step).toInt()
        var lastMask=ByteArray(65536)
        var lost=0
        val output=mask?.outputStream()?.buffered()
        try {
            repeat(count) { index ->
                currentCoroutineContext().ensureActive()
                val ms=index*step
                val bmp=frame(ms)
                detect(bmp) { people,read ->
                    fun score(b: Body)=kotlin.math.abs(b.x-target.x)+kotlin.math.abs(b.y-target.y)+kotlin.math.abs(b.size-target.size)
                    val pick=people.minByOrNull { score(it) }
                    if(pick!=null && score(pick)<0.32f) {
                        lost=0
                        target=pick
                        x+=(pick.x-x)*0.45f
                        y+=(pick.y-y)*0.45f
                        if (output!=null) lastMask=read(pick.i)
                    } else if (++lost>2 && output!=null) lastMask.fill(0)
                }
                if (bmp!==first) bmp.recycle()
                output?.write(lastMask)
                if(mask==null) {
                    val zoom=1.55f
                    points.add(FramePoint(ms,ClipFrame((0.5f-x*zoom).coerceIn(1f-zoom,0f),
                        (0.38f-y*zoom).coerceIn(1f-zoom,0f),zoom,zoom)))
                }
                progress((index+1)*100/count)
            }
        } finally { output?.close() }
        checkNotNull(first)
        return ClipFrame(points=points)
    }

    fun command(mask: File, output: File, caption: String?, title: File): String {
        val input=if(photo) "" else "-ss ${offset/1000.0} -t ${duration/1000.0}"
        val size="$width:$height"
        val maskChain="[1:v]scale=$size,format=gray[m];"
        val background=when {
            caption!=null -> {
                val bitmap=Bitmap.createBitmap(960,(960L*height/width).toInt().coerceIn(2,3000),Bitmap.Config.ARGB_8888)
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color=Color.WHITE; textAlign=Paint.Align.CENTER; typeface=Typeface.DEFAULT_BOLD; textSize=160f
                    textSize=minOf(160f,900f*160f/measureText(caption).coerceAtLeast(1f))
                    setShadowLayer(6f,0f,3f,Color.BLACK)
                }
                Canvas(bitmap).drawText(caption,480f,bitmap.height*0.43f,p)
                title.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
                "[0:v]split[base][fg];[2:v]scale=$size[title];[base][title]overlay[bg];[fg][m]alphamerge[person];[bg][person]overlay[out]"
            }
            photo -> "[0:v][m]alphamerge[out]"
            else -> "[0:v]split[base][fg];[base]drawbox=c=0x00FF00:t=fill[bg];[fg][m]alphamerge[person];[bg][person]overlay[out]"
        }
        val extra=if(caption==null) "" else "-i \"$title\""
        val opts=if(photo) "-frames:v 1 -update 1" else "-map 0:a:0? -c:a aac -b:a 192k -c:v libx264 -preset veryfast -crf 17 -pix_fmt yuv420p -t ${duration/1000.0}"
        return "-y -filter_complex_threads 2 $input -i \"$path\" -f rawvideo -pix_fmt gray -s 256x256 -framerate 10 -i \"$mask\" $extra -filter_complex \"$maskChain$background\" -map [out] $opts \"$output\""
    }
}