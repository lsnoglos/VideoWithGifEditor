package com.antoniopennino.thecut

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.widget.*
import com.antoniopennino.thecut.models.ClipFrame
import kotlin.math.*

internal class ClipFraming(context: Context, private val still: Bitmap,
    private val aspect: Float, initial: ClipFrame?) : View(context) {
    private val densityPx = resources.displayMetrics.density
    private val box = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ratio = still.width.toFloat() / still.height / aspect
    private var frame = initial ?: ClipFrame()
    private var edge = 0
    private var x0 = 0f
    private var y0 = 0f
    private var span = 0f

    private fun preset(w: Float, h: Float) {
        frame = ClipFrame((1-w)/2, (1-h)/2, w, h)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val margin = 18*densityPx
        val w = min(width-2*margin, (height-2*margin)*aspect).coerceAtLeast(1f)
        val h = w/aspect
        box.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
        val r = RectF(box.left+w*frame.x,box.top+h*frame.y,
            box.left+w*(frame.x+frame.w),box.top+h*(frame.y+frame.h))
        canvas.save()
        canvas.clipRect(box)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(still,null,r,paint)
        canvas.restore()
        paint.color = Color.CYAN
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = densityPx
        canvas.drawRect(box,paint)
        paint.style = Paint.Style.FILL
        val cx = r.centerX().coerceIn(box.left,box.right)
        val cy = r.centerY().coerceIn(box.top,box.bottom)
        for (x in listOf(r.left,r.right)) canvas.drawCircle(x.coerceIn(box.left,box.right),cy,6*densityPx,paint)
        for (y in listOf(r.top,r.bottom)) canvas.drawCircle(cx,y.coerceIn(box.top,box.bottom),6*densityPx,paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = box.width()
        val h = box.height()
        if (w <= 0 || h <= 0) return false
        val x = (e.x-box.left)/w
        val y = (e.y-box.top)/h
        val f = frame
        fun distance() = hypot(e.getX(1)-e.x,e.getY(1)-e.y).coerceAtLeast(1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val cx = (f.x+f.w/2).coerceIn(0f,1f)
                val cy = (f.y+f.h/2).coerceIn(0f,1f)
                fun near(a: Float,b: Float) = hypot((x-a.coerceIn(0f,1f))*w,(y-b.coerceIn(0f,1f))*h)<22*densityPx
                edge = when {
                    near(f.x,cy) -> 1
                    near(f.x+f.w,cy) -> 2
                    near(cx,f.y) -> 3
                    near(cx,f.y+f.h) -> 4
                    else -> 0
                }
                span = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> span = distance()
            MotionEvent.ACTION_POINTER_UP -> { span = -1f }
            MotionEvent.ACTION_MOVE -> {
                if (span < 0) return true
                val dx = x-x0
                val dy = y-y0
                val next = if (e.pointerCount>1 && span>0) {
                    val k = distance()/span
                    span = distance()
                    ClipFrame(f.x+f.w*(1-k)/2,f.y+f.h*(1-k)/2,f.w*k,f.h*k)
                } else when(edge) {
                    1 -> f.copy(x=f.x+dx,w=f.w-dx)
                    2 -> f.copy(w=f.w+dx)
                    3 -> f.copy(y=f.y+dy,h=f.h-dy)
                    4 -> f.copy(h=f.h+dy)
                    else -> f.copy(x=f.x+dx,y=f.y+dy)
                }
                if (next.w in 0.08f..6f && next.h in 0.08f..6f &&
                    next.x < .96f && next.y < .96f && next.x+next.w > .04f && next.y+next.h > .04f) {
                    frame = next
                    invalidate()
                }
            }
        }
        x0=x
        y0=y
        return true
    }

    fun showEditor(save: (ClipFrame?) -> Unit) {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(this, -1, (resources.displayMetrics.heightPixels*.38f).toInt())
        val row = LinearLayout(context)
        fun option(label: String, action: () -> Unit) {
            row.addView(Button(context).apply {
                text = label
                isAllCaps = false
                setOnClickListener { action() }
            })
        }
        option("Completo") { preset(min(1f,ratio),min(1f,1/ratio)) }
        option("Rellenar") { preset(max(1f,ratio),max(1f,1/ratio)) }
        option("Ancho") { preset(1f,1/ratio) }
        option("Alto") { preset(ratio,1f) }
        option("Estirar") { preset(1f,1f) }
        column.addView(HorizontalScrollView(context).apply { addView(row) })
        column.addView(TextView(context).apply {
            text = "Arrastrá para mover, pellizcá para ampliar o tirá de los puntos para estirar."
            setPadding(24,8,24,8)
        })
        android.app.AlertDialog.Builder(context).setTitle("Encuadre").setView(column)
            .setNegativeButton("Cancelar",null).setNeutralButton("Restablecer") { _,_ -> save(null) }
            .setPositiveButton("Aplicar") { _,_ -> save(frame) }.show()
    }
}
