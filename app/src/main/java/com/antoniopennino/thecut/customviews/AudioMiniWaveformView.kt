package com.antoniopennino.thecut.customviews

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Waveform and cursor for the selected source interval. */
class AudioMiniWaveformView(context: Context) : View(context) {
    var amplitudes: FloatArray = floatArrayOf()
    var sourceDurationMs = 0L
    var waveformStartMs = 0L
    var waveformDurationMs = 0L
    var sourceStartMs = 0L
    var sourceEndMs = 0L
    var cursorMs = 0L
    var onCursorChanged: ((Long) -> Unit)? = null
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 140, 158); strokeWidth = 2f }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(102, 64, 220); strokeWidth = 4f }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 14f * resources.displayMetrics.scaledDensity }
    init { setBackgroundColor(Color.rgb(238, 244, 250)); contentDescription = "Forma de onda: toca para mover el cursor" }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val duration = (sourceEndMs - sourceStartMs).coerceAtLeast(1L)
        if (amplitudes.isEmpty() || sourceDurationMs <= 0) {
            canvas.drawText("Cargando forma de onda…", 12f, height / 2f, placeholder)
        } else {
            val columns = (width / 3).coerceAtLeast(1)
            for (x in 0 until columns) {
                val fraction = x.toFloat() / columns
                val ms = sourceStartMs + (duration * fraction).toLong()
                val waveDuration = waveformDurationMs.takeIf { it > 0 } ?: sourceDurationMs
                val index = (((ms - waveformStartMs).toDouble() / waveDuration) * amplitudes.size).toInt().coerceIn(0, amplitudes.lastIndex)
                val h = amplitudes[index].coerceIn(0f, 1f) * height * 0.44f
                canvas.drawLine(x * 3f, height / 2f - h, x * 3f, height / 2f + h, wave)
            }
        }
        val px = ((cursorMs - sourceStartMs).toFloat() / duration).coerceIn(0f, 1f) * width
        canvas.drawLine(px, 0f, px, height.toFloat(), marker)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            val fraction = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
            cursorMs = sourceStartMs + ((sourceEndMs - sourceStartMs) * fraction).toLong()
            onCursorChanged?.invoke(cursorMs)
            invalidate()
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
            return true
        }
        return false
    }
}