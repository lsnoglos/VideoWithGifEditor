package com.antoniopennino.thecut.customviews

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.antoniopennino.thecut.utils.performAppHapticFeedback

class TrackTrimView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var videoDurationMs: Long = 0L
    var maxDurationMs: Long = 0L
    var minTrimStartMs: Long = 0L
    var maxTrimEndMs: Long? = null
    var maxSelectionDurationMs: Long? = null
    var startTimeMs: Long = 0L
    var endTimeMs: Long = 0L
    var activeStartMs: Long = 0L
    var activeEndMs: Long = 0L

    enum class DragTarget { NONE, LEFT, RIGHT, CENTER }

    var onTrimChanged: ((Long, Long, DragTarget) -> Unit)? = null
    var onTrimAdjusting: ((Long, Long) -> Unit)? = null
    var onTrimAdjustingWithDelta: ((Long, Long, Long, Long) -> Unit)? = null
    var onDragStateChanged: ((Boolean) -> Unit)? = null
    var customMsPerPixel: Float? = null

    var trackColor: Int = Color.parseColor("#4285F4") // Default blue
    var trackLabel: String? = null
    var isSelectedTrack: Boolean = false
    var isMainVideoTrack: Boolean = false
    var isTrimEnabled: Boolean = true
    var trackIcon: android.graphics.drawable.Drawable? = null
    var trackThumbnail: android.graphics.Bitmap? = null
    var isAudioTrack: Boolean = false
    var onTrackClicked: (() -> Unit)? = null
    var onTrackPositionClicked: ((Long) -> Unit)? = null
    
    var beats: List<Long> = emptyList()
    var internalStartMs: Long = 0L
    var keyframes: List<Long> = emptyList()
    var audioAmplitudes: FloatArray? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9") // Soft Slate White
        textSize = 32f
        textAlign = Paint.Align.LEFT
        isFakeBoldText = true
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#141724") // Obsidian surface to mask inactive frames
        style = Paint.Style.FILL
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8006B6D4") // Translucent Cyber Cyan for waveform
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }
    private val beatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B") // Amber beat marker
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6366F1") // Electric Indigo selection border
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#818CF8") // Soft Indigo trim handle
        style = Paint.Style.FILL
    }
    
    private val rectF = RectF()
    private val thumbnailRectF = RectF()
    private val handleWidth = 24f

    private var dragTarget = DragTarget.NONE
    private var lastTouchX = 0f
    private var feedbackView: View? = null
    var onTrimCancelled: (() -> Unit)? = null

    private fun signalReady() {
        if (!context.getSharedPreferences("thecut_prefs", Context.MODE_PRIVATE)
                .getBoolean("haptic_feedback", true)) return
        val vibrated = runCatching {
            val motor = context.getSystemService(android.os.Vibrator::class.java)
            if (motor?.hasVibrator() != true) false else {
                motor.vibrate(android.os.VibrationEffect.createOneShot(45L, 190))
                true
            }
        }.getOrDefault(false)
        if (!vibrated) performAppHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    }

    private fun releaseFeedback() {
        feedbackView?.animate()?.scaleY(1f)?.setDuration(110L)?.start()
        feedbackView = null
        isDraggingHandle = false
    }
    
    private var handleScaleAnimator: android.animation.ValueAnimator? = null
    private var currentHandleScale = 1.0f

    private var isDraggingHandle = false
        set(value) {
            if (field != value) {
                field = value
                val targetScale = if (value) 1.6f else 1.0f
                handleScaleAnimator?.cancel()
                handleScaleAnimator = android.animation.ValueAnimator.ofFloat(currentHandleScale, targetScale).apply {
                    duration = 150
                    addUpdateListener {
                        currentHandleScale = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

    fun setRange(videoDurationMs: Long, startTimeMs: Long, endTimeMs: Long) {
        this.videoDurationMs = videoDurationMs
        this.startTimeMs = startTimeMs.coerceIn(0L, videoDurationMs)
        this.endTimeMs = endTimeMs.coerceIn(this.startTimeMs, videoDurationMs)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (videoDurationMs <= 0 || width <= 0) return

        val msPerPixel = customMsPerPixel ?: (videoDurationMs.toFloat() / width)
        val startX = startTimeMs / msPerPixel
        val endX = endTimeMs / msPerPixel

        rectF.set(startX, 0f, endX, height.toFloat())
        
        // Draw track fill
        if (isMainVideoTrack) {
            if (isSelectedTrack) {
                if (isTrimEnabled) {
                    // Dim bounds removed to prevent covering adjacent clips
                    
                    // Draw a thick border enclosing the active range when selected
                    borderPaint.color = Color.parseColor("#FF4081")
                    borderPaint.strokeWidth = 8f
                    canvas.drawRect(rectF, borderPaint)
                } else {
                    // Main track selection highlight without trimmer handles/ghosts
                    borderPaint.color = Color.parseColor("#FF2A6D") // Electric Pink selection
                    borderPaint.strokeWidth = 10f
                    // Inset the rect so the stroke doesn't get clipped by the parent FrameLayout
                    val inset = borderPaint.strokeWidth / 2f
                    val selRect = RectF(rectF.left + inset, rectF.top + inset, rectF.right - inset, rectF.bottom - inset)
                    canvas.drawRect(selRect, borderPaint)
                    
                    val overlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#33FF2A6D")
                        style = Paint.Style.FILL
                    }
                    canvas.drawRect(selRect, overlay)
                }
            }
        } else {
            trackPaint.color = trackColor
            trackPaint.alpha = 200
            canvas.drawRoundRect(rectF, 12f, 12f, trackPaint)
        }

        // Draw Audio Wave Background (On Audio Tracks or Subtle on Main Video)
        if (isAudioTrack || (isMainVideoTrack && audioAmplitudes != null)) {
            canvas.save()
            canvas.clipRect(rectF)
            val centerY = if (isAudioTrack) height / 2f else height * 0.72f
            val maxAmplitude = if (isAudioTrack) height * 0.38f else height * 0.22f

            if (audioAmplitudes != null && audioAmplitudes!!.isNotEmpty()) {
                val amps = audioAmplitudes!!
                var x = startX + handleWidth + 2f
                val waveSpacing = 5f // Dense pro waveform bars

                while (x < endX - handleWidth) {
                    val relativeTimeMs = ((x - startX) * msPerPixel).toLong()
                    val totalDuration = if (isAudioTrack) (endTimeMs - startTimeMs).coerceAtLeast(1L) else if (videoDurationMs > 0) videoDurationMs else 1L
                    val index = ((relativeTimeMs.toFloat() / totalDuration) * amps.size).toInt().coerceIn(0, amps.size - 1)

                    val ampValue = amps[index]
                    val amplitude = (maxAmplitude * ampValue).coerceAtLeast(2f)

                    // Dual tone: Bright Cyan for peaks, soft Indigo for body
                    if (ampValue > 0.6f) {
                        wavePaint.color = Color.parseColor("#06B6D4") // Cyber Cyan peak
                        wavePaint.strokeWidth = 3.5f
                    } else {
                        wavePaint.color = if (isAudioTrack) Color.parseColor("#806366F1") else Color.parseColor("#6606B6D4")
                        wavePaint.strokeWidth = 3f
                    }

                    canvas.drawLine(x, centerY - amplitude, x, centerY + amplitude, wavePaint)
                    x += waveSpacing
                }
            } else if (isAudioTrack) {
                // Procedural wave fallback
                var x = startX + handleWidth + 2f
                val waveSpacing = 8f
                var timeOffset = 0f
                while (x < endX - handleWidth) {
                    val amplitude = maxAmplitude * (0.25f + 0.75f * Math.abs(Math.sin((x + timeOffset) * 0.04).toFloat()))
                    wavePaint.color = Color.parseColor("#8006B6D4")
                    wavePaint.strokeWidth = 3f
                    canvas.drawLine(x, centerY - amplitude, x, centerY + amplitude, wavePaint)
                    x += waveSpacing
                    timeOffset += 1f
                }
            }
            canvas.restore()
        }

        // Draw Beat Markers
        if (beats.isNotEmpty()) {
            canvas.save()
            canvas.clipRect(rectF)
            val beatRadius = 4f
            val yPos = height - 12f
            for (beatTimeMs in beats) {
                val relativeToInternalStart = beatTimeMs - internalStartMs
                if (relativeToInternalStart >= 0) {
                    val beatX = startX + (relativeToInternalStart / msPerPixel)
                    if (beatX <= endX) {
                        canvas.drawCircle(beatX, yPos, beatRadius, beatPaint)
                    }
                }
            }
            canvas.restore()
        }

        // Draw Keyframe Markers
        if (keyframes.isNotEmpty()) {
            canvas.save()
            canvas.clipRect(rectF)
            val kfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFD700") // Gold color for keyframes
                style = Paint.Style.FILL
            }
            val size = 12f // size of the diamond
            val halfSize = size / 2f
            val yPos = height - 12f // Draw near the bottom like beat markers
            val diamondPath = android.graphics.Path()

            for (kfTimeMs in keyframes) {
                val kfX = startX + (kfTimeMs / msPerPixel)
                if (kfX >= startX && kfX <= endX) {
                    diamondPath.reset()
                    diamondPath.moveTo(kfX, yPos - halfSize)
                    diamondPath.lineTo(kfX + halfSize, yPos)
                    diamondPath.lineTo(kfX, yPos + halfSize)
                    diamondPath.lineTo(kfX - halfSize, yPos)
                    diamondPath.close()
                    canvas.drawPath(diamondPath, kfPaint)
                }
            }
            canvas.restore()
        }
        
        // Draw track border
        if (!isMainVideoTrack) {
            if (isSelectedTrack) {
                borderPaint.color = Color.parseColor("#FF4081") // Vibrant pink selection accent
                borderPaint.strokeWidth = 6f
                canvas.drawRoundRect(rectF, 12f, 12f, borderPaint)
                
                // Draw a subtle 10% opacity pink overlay inside the track
                val selectionOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#1AFF4081")
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(rectF, 12f, 12f, selectionOverlayPaint)
            } else {
                borderPaint.color = Color.parseColor("#33FFFFFF") // Subtle 20% opacity white outline
                borderPaint.strokeWidth = 2f
                canvas.drawRoundRect(rectF, 12f, 12f, borderPaint)
            }
        }

        // Draw Icon, Thumbnail, and Label if available
        var textStartX = startX + handleWidth + 16f
        val iconSize = 36
        val iconTop = (height - iconSize) / 2

        if (trackIcon != null) {
            trackIcon?.setBounds(textStartX.toInt(), iconTop, (textStartX + iconSize).toInt(), iconTop + iconSize)
            trackIcon?.setTint(Color.WHITE)
            trackIcon?.draw(canvas)
            textStartX += iconSize + 12f
        }

        if (trackThumbnail != null) {
            val thumbWidth = (iconSize * 1.5f)
            thumbnailRectF.set(textStartX, iconTop.toFloat(), textStartX + thumbWidth, iconTop.toFloat() + iconSize)
            canvas.drawBitmap(trackThumbnail!!, null, thumbnailRectF, trackPaint)
            textStartX += thumbWidth + 12f
        }

        if (trackLabel != null) {
            val padding = 16f
            val maxTextWidth = (endX - startX) - (textStartX - startX) - handleWidth - padding
            if (maxTextWidth > 20f) {
                val textPaintObj = android.text.TextPaint(textPaint)
                val textToDraw = android.text.TextUtils.ellipsize(
                    trackLabel,
                    textPaintObj,
                    maxTextWidth,
                    android.text.TextUtils.TruncateAt.END
                ).toString()
                
                val textY = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(textToDraw, textStartX, textY, textPaint)
            }
        }

        if (isTrimEnabled && (!isMainVideoTrack || isSelectedTrack || held)) {
            val currentHandleWidth = minOf((endX-startX)/3f, 12f * resources.displayMetrics.density * currentHandleScale)
            if (isMainVideoTrack) {
                handlePaint.color = Color.parseColor("#FF4081")
            } else {
                handlePaint.color = Color.WHITE
            }
            // Draw left handle
            canvas.drawRect(startX, 0f, startX + currentHandleWidth, height.toFloat(), handlePaint)
            // Draw right handle
            canvas.drawRect(endX - currentHandleWidth, 0f, endX, height.toFloat(), handlePaint)

            // Draw vertical grip lines on the handles
            val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#4D000000") // Subtle dark overlay for grips
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            // Left handle grip lines
            val leftMidX = startX + currentHandleWidth / 2f
            canvas.drawLine(leftMidX - 4f, height * 0.3f, leftMidX - 4f, height * 0.7f, gripPaint)
            canvas.drawLine(leftMidX + 4f, height * 0.3f, leftMidX + 4f, height * 0.7f, gripPaint)
            
            // Right handle grip lines
            val rightMidX = endX - currentHandleWidth / 2f
            canvas.drawLine(rightMidX - 4f, height * 0.3f, rightMidX - 4f, height * 0.7f, gripPaint)
            canvas.drawLine(rightMidX + 4f, height * 0.3f, rightMidX + 4f, height * 0.7f, gripPaint)
        }
    }

    var waitForHold = true
    var startReorder: ((Float) -> Unit)? = null
    var moveReorder: ((Float) -> Unit)? = null
    var finishReorder: ((Boolean) -> Unit)? = null
    private var held = false
    private var moved = false
    private var downY = 0f
    private var rawStart = 0f
    private var oldLeft = 0L
    private var oldRight = 0L
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    var edgeViewport: View? = null
    var followEdge: ((Int) -> Unit)? = null
    private val viewportXY = IntArray(2)
    private val edgeTick = object : Runnable {
        override fun run() {
            val viewport = edgeViewport ?: return
            val msPerPixel = customMsPerPixel ?: return
            if (!held || !moved || !isAttachedToWindow || msPerPixel <= 0f) return
            viewport.getLocationOnScreen(viewportXY)
            val x = lastTouchX - viewportXY[0]
            val density = resources.displayMetrics.density
            val band = 48f*density
            val direction = when (dragTarget) {
                DragTarget.LEFT -> -1
                DragTarget.RIGHT -> 1
                else -> return
            }
            val distance = if (direction < 0) x else viewport.width-x
            if (distance >= band) return
            val dx = direction * density * (1f + 8f*(1f-distance/band).coerceIn(0f,1f))
            val applied = applyDrag(dx,msPerPixel)
            if (applied == 0L) return
            followEdge?.invoke(Math.round(applied/msPerPixel))
            postDelayed(this, 20L)
        }
    }

    private fun applyDrag(dx: Float, msPerPixel: Float): Long {
        val dtMs = (dx * msPerPixel).toLong()
        if (dtMs == 0L) return 0L
        val beforeStart = startTimeMs
        val beforeEnd = endTimeMs

        when (dragTarget) {
            DragTarget.LEFT -> {
                val minStart = minTrimStartMs.coerceAtLeast(0L)
                var maxStart = endTimeMs - 100L
                if (maxSelectionDurationMs != null && endTimeMs - (startTimeMs + dtMs) > maxSelectionDurationMs!!) {
                    // If user drags left making the window larger than max, limit it
                    startTimeMs = endTimeMs - maxSelectionDurationMs!!
                } else {
                    startTimeMs = (startTimeMs + dtMs).coerceIn(minStart, maxStart.coerceAtLeast(minStart))
                }
            }
            DragTarget.RIGHT -> {
                val minEnd = startTimeMs + 100L
                val workspaceLimit = if (maxDurationMs > 0L) maxDurationMs else videoDurationMs
                val limit = minOf(workspaceLimit, maxTrimEndMs ?: workspaceLimit)
                if (maxSelectionDurationMs != null && (endTimeMs + dtMs) - startTimeMs > maxSelectionDurationMs!!) {
                    // If user drags right making the window larger than max, limit it
                    endTimeMs = startTimeMs + maxSelectionDurationMs!!
                } else {
                    endTimeMs = (endTimeMs + dtMs).coerceIn(minEnd, limit.coerceAtLeast(minEnd))
                }
            }
            DragTarget.CENTER -> {
                val duration = endTimeMs - startTimeMs
                val minCenterStart = 0L
                val limit = if (maxDurationMs > 0L) maxDurationMs else videoDurationMs
                val maxCenterStart = limit - duration
                startTimeMs = (startTimeMs + dtMs).coerceIn(minCenterStart, maxCenterStart.coerceAtLeast(minCenterStart))
                endTimeMs = startTimeMs + duration
            }
            DragTarget.NONE -> {}
        }

        if (beforeStart == startTimeMs && beforeEnd == endTimeMs) return 0L
        invalidate()
        onTrimAdjusting?.invoke(startTimeMs, endTimeMs)
        onTrimAdjustingWithDelta?.invoke(startTimeMs, endTimeMs, if (dragTarget == DragTarget.LEFT) dtMs else 0L, if (dragTarget == DragTarget.RIGHT) dtMs else 0L)
        return if (dragTarget == DragTarget.LEFT) startTimeMs-beforeStart else endTimeMs-beforeEnd
    }

    private val hold = Runnable {
        if (!isAttachedToWindow || moved || dragTarget == DragTarget.NONE) return@Runnable
        if (!isTrimEnabled && !isMainVideoTrack) return@Runnable
        held = true
        parent?.requestDisallowInterceptTouchEvent(true)
        onDragStateChanged?.invoke(true)
        signalReady()
        if (startReorder != null && dragTarget == DragTarget.CENTER) {
            startReorder?.invoke(rawStart)
        } else {
            isDraggingHandle = dragTarget != DragTarget.CENTER
            val target = if (isMainVideoTrack) (parent as? View ?: this) else this
            feedbackView = target
            target.animate().scaleY(1.13f).setDuration(100L).start()
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        removeCallbacks(edgeTick)
        releaseFeedback()
        if (held) onDragStateChanged?.invoke(false)
        held = false
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (videoDurationMs <= 0) return false

        val msPerPixel = customMsPerPixel ?: (videoDurationMs.toFloat() / width)
        val startX = startTimeMs / msPerPixel
        val endX = endTimeMs / msPerPixel

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.rawX
                val edge = minOf(26f * resources.displayMetrics.density, (endX-startX)/3f)
                val outside = 6f * resources.displayMetrics.density
                dragTarget = if (isTrimEnabled) {
                    when {
                        event.x in (startX-outside)..(startX+edge) -> DragTarget.LEFT
                        event.x in (endX-edge)..(endX+outside) -> DragTarget.RIGHT
                        event.x in startX..endX -> DragTarget.CENTER
                        else -> DragTarget.NONE
                    }
                } else {
                    if (event.x >= startX && event.x <= endX) DragTarget.CENTER else DragTarget.NONE
                }
                held = false
                moved = false
                downY = event.rawY
                rawStart = event.rawX
                oldLeft = startTimeMs
                oldRight = endTimeMs
                removeCallbacks(hold)
                if (dragTarget != DragTarget.NONE) {
                    if (waitForHold) postDelayed(hold, if (dragTarget == DragTarget.CENTER) 700L else 500L)
                    else {
                        held = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onDragStateChanged?.invoke(true)
                    }
                }
                return dragTarget != DragTarget.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && kotlin.math.hypot(event.rawX-rawStart,event.rawY-downY) > slop) {
                    moved = true
                    removeCallbacks(hold)
                }
                if (!held || !moved) return true
                if (startReorder != null && dragTarget == DragTarget.CENTER) {
                    moveReorder?.invoke(event.rawX)
                    return true
                }
                if (!isTrimEnabled) return true
                val dx = event.rawX - lastTouchX
                lastTouchX = event.rawX
                applyDrag(dx,msPerPixel)
                removeCallbacks(edgeTick)
                if (edgeViewport != null && dragTarget != DragTarget.CENTER) postOnAnimation(edgeTick)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                removeCallbacks(edgeTick)
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                val target = dragTarget
                val editing = held
                held = false
                dragTarget = DragTarget.NONE
                releaseFeedback()
                invalidate()
                if (editing) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onDragStateChanged?.invoke(false)
                    if (startReorder != null && target == DragTarget.CENTER) {
                        finishReorder?.invoke(cancel)
                    } else if (cancel) {
                        startTimeMs = oldLeft
                        endTimeMs = oldRight
                        onTrimCancelled?.invoke()
                        invalidate()
                    } else if (moved && (startTimeMs != oldLeft || endTimeMs != oldRight)) {
                        onTrimChanged?.invoke(startTimeMs, endTimeMs, target)
                    }
                } else if (!cancel && !moved && target != DragTarget.NONE) {
                    if (onTrackPositionClicked != null) {
                        onTrackPositionClicked?.invoke((event.x * msPerPixel).toLong().coerceIn(startTimeMs, endTimeMs))
                    } else onTrackClicked?.invoke()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
