package com.abo.avatarblackout

import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout

    internal class SwipeFrameLayout(
        context: android.content.Context,
        private val onSwipe: (Int) -> Unit
    ) : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var tracking = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    tracking = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val swipeThreshold = 56f * resources.displayMetrics.density
                    if (!tracking && kotlin.math.abs(dx) > swipeThreshold &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f
                    ) {
                        tracking = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tracking = false
            }
            return tracking
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP && tracking) {
                // A physical left swipe advances; a right swipe goes back.
                onSwipe(if (event.x < downX) 1 else -1)
                tracking = false
            } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                tracking = false
            }
            return true
        }
    }
