package com.antoniopennino.thecut.customviews

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.HorizontalScrollView

/** Observe pinches before a track or either ruler consumes the touch stream. */
class TimelineScrollView(context: Context, attrs: AttributeSet) : HorizontalScrollView(context, attrs) {
    var zoom: ScaleGestureDetector? = null
    var pausePlayback: (() -> Unit)? = null
    private var pinching = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pinching = false
            pausePlayback?.invoke()
        }
        if (!pinching && event.pointerCount > 1) {
            pinching = true
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        zoom?.onTouchEvent(event)
        if (!pinching) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            pinching = false
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
