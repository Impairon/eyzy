package com.abo.avatarblackout

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast

private const val CONTROL_TAG = "Swizy"

    internal class ControlView(c: Context, private val host: ControlHost) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val icon get() = host.icon
        private var menu = false
        private var pressedMenuIndex = -1
        private var dragging = false
        private var menuOriginX = 0
        private var menuOriginY = 0
        private var touchStartX = 0f
        private var touchStartY = 0f
        private var controlStartX = 0
        private var controlStartY = 0
        private var pendingDragX = 0
        private var pendingDragY = 0
        private var dragFrameScheduled = false
        private var exportTreeLongPressTriggered = false
        private val exportTreeLongPress = Runnable {
            if (!menu && !dragging && isAttachedToWindow) {
                exportTreeLongPressTriggered = true
                val output = host.exportAccessibilityTree()
                val message = when {
                    output != null -> "Scan saved to Documents/swizy_scans"
                    host.lastExportWasUnsupported -> "Unsupported app"
                    else -> "Could not capture structure"
                }
                Toast.makeText(host.context, host.menuLabel(message), Toast.LENGTH_LONG).show()
            }
        }
        private val dragFrame = Runnable {
            dragFrameScheduled = false
            if (!dragging || menu || !isAttachedToWindow) return@Runnable
            val lp = layoutParams as? WindowManager.LayoutParams ?: return@Runnable
            lp.x = pendingDragX
            lp.y = pendingDragY
            runCatching { host.updateControlLayout(this, lp) }
                .onFailure { Log.w(CONTROL_TAG, "Could not update floating control position", it) }
        }
        private val fade = Runnable { dock() }

        /** Coalesce touch events to one WindowManager update per display frame. */
        private fun queueDragPosition(x: Int, y: Int) {
            pendingDragX = x
            pendingDragY = y
            if (!dragFrameScheduled) {
                dragFrameScheduled = true
                postOnAnimation(dragFrame)
            }
        }

        /** Apply the last finger position before ending or cancelling a drag. */
        private fun flushDragPosition() {
            removeCallbacks(dragFrame)
            dragFrameScheduled = false
            if (!dragging || menu || !isAttachedToWindow) return
            val lp = layoutParams as? WindowManager.LayoutParams ?: return
            lp.x = pendingDragX
            lp.y = pendingDragY
            runCatching { host.updateControlLayout(this, lp) }
                .onFailure { Log.w(CONTROL_TAG, "Could not finish floating control drag", it) }
        }

        init {
            alpha = idleAlpha()
            postDelayed(fade, 900)
        }

        fun refreshOpacity() {
            if (!menu) alpha = idleAlpha()
            invalidate()
        }

        private fun idleAlpha() = Prefs.controlOpacity(host.context) / 100f

        private fun wake() {
            removeCallbacks(fade)
            animate().cancel()
            translationX = 0f
            translationY = 0f
            animate().alpha(1f).setDuration(120).start()
            postDelayed(fade, 2200)
        }

        private fun dock() {
            if (menu || dragging || !isAttachedToWindow) return
            val lp = layoutParams as? WindowManager.LayoutParams ?: return

            // This overlay uses TOP|START gravity, so lp.x/lp.y are already the
            // screen-relative coordinates used by dragging and by the saved position.
            // Project onto each edge while preserving the other coordinate.
            val maxX = (resources.displayMetrics.widthPixels - lp.width).coerceAtLeast(0)
            val maxY = (resources.displayMetrics.heightPixels - lp.height).coerceAtLeast(0)
            val currentX = lp.x.coerceIn(0, maxX)
            val currentY = lp.y.coerceIn(0, maxY)
            val candidates = listOf(
                0 to currentY,
                maxX to currentY,
                currentX to 0,
                currentX to maxY
            )
            val target = candidates.minByOrNull { (x, y) ->
                val dx = (x - currentX).toDouble()
                val dy = (y - currentY).toDouble()
                dx * dx + dy * dy
            } ?: return
            val targetX = target.first
            val targetY = target.second
            val deltaX = targetX - lp.x
            val deltaY = targetY - lp.y

            // If already on an edge, don't animate or drift.
            if (deltaX == 0 && deltaY == 0) {
                alpha = idleAlpha()
                return
            }

            animate().cancel()
            animate()
                .translationX(deltaX.toFloat())
                .translationY(deltaY.toFloat())
                .alpha(idleAlpha())
                .setDuration(240)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction {
                    if (!isAttachedToWindow || menu || dragging) return@withEndAction
                    // Commit the animated offset to the actual overlay window position.
                    lp.x = targetX
                    lp.y = targetY
                    translationX = 0f
                    translationY = 0f
                    runCatching { host.updateControlLayout(this, lp) }
                    host.context.getSharedPreferences("avb", Context.MODE_PRIVATE).edit()
                        .putInt("control_x_${host.orientationKey()}", lp.x)
                        .putInt("control_y_${host.orientationKey()}", lp.y)
                        .apply()
                }
                .start()
        }

        override fun onDraw(canvas: Canvas) {
            val ballX = if (menu) (width - host.dp(29)).toFloat() else width / 2f
            val ballY = height / 2f
            if (menu) {
                val panelRight = (width - host.dp(58)).toFloat()
                val panelRect = RectF(0f, 0f, panelRight, height.toFloat())
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(29, 23, 43)
                canvas.drawRoundRect(panelRect, host.dp(16).toFloat(), host.dp(16).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = host.dp(1).toFloat()
                paint.color = Color.rgb(105, 79, 151)
                canvas.drawRoundRect(
                    RectF(host.dp(1).toFloat(), host.dp(1).toFloat(), panelRight - host.dp(1), height - host.dp(1).toFloat()),
                    host.dp(16).toFloat(), host.dp(16).toFloat(), paint
                )
                paint.style = Paint.Style.FILL

                // A branded first row: the same transparent mascot sits on a plum surface.
                paint.color = if (pressedMenuIndex == 0) Color.rgb(82, 58, 124)
                    else Color.rgb(62, 43, 94)
                canvas.drawRoundRect(
                    RectF(host.dp(7).toFloat(), host.dp(6).toFloat(), panelRight - host.dp(7), host.dp(52).toFloat()),
                    host.dp(12).toFloat(), host.dp(12).toFloat(), paint
                )
                val menuIcon = icon
                if (menuIcon != null) {
                    canvas.drawBitmap(
                        menuIcon, null,
                        RectF(host.dp(13).toFloat(), host.dp(12).toFloat(), host.dp(43).toFloat(), host.dp(42).toFloat()),
                        paint
                    )
                }
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.LEFT
                paint.typeface = android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.BOLD
                )
                paint.textSize = host.dp(13).toFloat()
                canvas.drawText(host.menuLabel("Add hidden area"), host.dp(51).toFloat(), host.dp(33).toFloat(), paint)

                val hasProfile = Prefs.hasProfileForPackage(host.context, host.activePackage)
                val rows = buildList {
                    add("Temporary reveal")
                    if (host.profileCreationId != null) {
                        add("Save profile")
                        add("Cancel profile")
                    } else {
                        add(if (hasProfile) "Edit profile" else "Add profile")
                    }
                    add("Remove last added area")
                    add("Remove all black boxes")
                    add(if (Prefs.manualHideVisible(host.context)) "Hide all black boxes" else "Show all black boxes")
                    add("Move black boxes")
                    add("Resize black boxes")
                    add("Close")
                }
                val rowTop = host.dp(58)
                val rowHeight = host.dp(44)
                rows.forEachIndexed { index, label ->
                    val top = rowTop + index * rowHeight
                    val bottom = top + rowHeight - host.dp(2)
                    if (pressedMenuIndex == index + 1) {
                        paint.color = Color.rgb(68, 49, 101)
                        canvas.drawRoundRect(
                            RectF(host.dp(7).toFloat(), top.toFloat(), panelRight - host.dp(7), bottom.toFloat()),
                            host.dp(9).toFloat(), host.dp(9).toFloat(), paint
                        )
                    }
                    paint.color = if (index == rows.lastIndex) Color.rgb(213, 190, 255)
                        else Color.rgb(238, 233, 247)
                    paint.textSize = host.dp(12).toFloat()
                    paint.typeface = android.graphics.Typeface.create(
                        "sans-serif", android.graphics.Typeface.NORMAL
                    )
                    canvas.drawText(host.menuLabel(label), host.dp(16).toFloat(), (top + host.dp(27)).toFloat(), paint)
                    if (index < rows.lastIndex) {
                        paint.color = Color.argb(55, 190, 170, 225)
                        canvas.drawLine(
                            host.dp(14).toFloat(), bottom.toFloat(),
                            panelRight - host.dp(14), bottom.toFloat(), paint
                        )
                    }
                }
            }

            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(139, 92, 246)
            canvas.drawCircle(ballX, ballY, host.dp(27).toFloat(), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = host.dp(2).toFloat()
            paint.color = Color.rgb(205, 183, 255)
            canvas.drawCircle(ballX, ballY, host.dp(27).toFloat(), paint)
            paint.style = Paint.Style.FILL
            val ballIcon = icon
            if (ballIcon != null) {
                canvas.drawBitmap(
                    ballIcon, null,
                    RectF(ballX - host.dp(16), ballY - host.dp(16), ballX + host.dp(16), ballY + host.dp(16)),
                    paint
                )
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && menu) {
                if (host.temporaryRevealActive) host.endTemporaryReveal()
                pressedMenuIndex = -1
                collapseMenu()
                wake()
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (menu && event.x < width - host.dp(58)) {
                        pressedMenuIndex = ((event.y - host.dp(58)) / host.dp(44)).toInt() + 1
                        if (event.y < host.dp(58)) pressedMenuIndex = 0
                        if (event.y in host.dp(58).toFloat()..host.dp(102).toFloat()) {
                            host.beginTemporaryReveal()
                        }
                        invalidate()
                    }
                    wake()
                    animate().cancel()
                    translationX = 0f
                    translationY = 0f
                    alpha = 1f
                    removeCallbacks(fade)
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    val start = layoutParams as WindowManager.LayoutParams
                    controlStartX = start.x
                    controlStartY = start.y
                    removeCallbacks(dragFrame)
                    dragFrameScheduled = false
                    pendingDragX = start.x
                    pendingDragY = start.y
                    dragging = false
                    exportTreeLongPressTriggered = false
                    removeCallbacks(exportTreeLongPress)
                    if (!menu) postDelayed(exportTreeLongPress, 700)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (exportTreeLongPressTriggered && !menu) return true
                    if (!menu) {
                        val totalDx = event.rawX - touchStartX
                        val totalDy = event.rawY - touchStartY
                        if (kotlin.math.hypot(totalDx.toDouble(), totalDy.toDouble()) > host.dp(4)) {
                            removeCallbacks(exportTreeLongPress)
                            if (!dragging) host.showCloseTarget()
                            dragging = true
                        }
                        if (dragging) {
                            val targetX = (controlStartX + totalDx).toInt().coerceIn(
                                0, (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                            )
                            val targetY = (controlStartY + totalDy).toInt().coerceIn(
                                0, (resources.displayMetrics.heightPixels - height).coerceAtLeast(0)
                            )
                            queueDragPosition(targetX, targetY)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(exportTreeLongPress)
                    if (exportTreeLongPressTriggered) {
                        exportTreeLongPressTriggered = false
                        return true
                    }
                    if (dragging && !menu) {
                        pendingDragX = (controlStartX + event.rawX - touchStartX).toInt().coerceIn(
                            0, (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                        )
                        pendingDragY = (controlStartY + event.rawY - touchStartY).toInt().coerceIn(
                            0, (resources.displayMetrics.heightPixels - height).coerceAtLeast(0)
                        )
                        flushDragPosition()
                        val lp = layoutParams as WindowManager.LayoutParams
                        dragging = false
                        host.hideCloseTarget()
                        if (host.isOverCloseTarget(event.rawY)) {
                            host.closeManualSession()
                            return true
                        }
                        host.context.getSharedPreferences("avb", Context.MODE_PRIVATE).edit()
                            .putInt("control_x_${host.orientationKey()}", lp.x)
                            .putInt("control_y_${host.orientationKey()}", lp.y)
                            .apply()
                        // A manual release is a true stop: keep the exact dropped position.
                        // The delayed idle action may dock the ball later when it needs to hide.
                        animate().cancel()
                        translationX = 0f
                        translationY = 0f
                        postDelayed(fade, 2200)
                    } else if (!menu) {
                        if (host.doScan()) {
                            Toast.makeText(
                                host.context,
                                host.menuLabel("Scan completed"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        menu = true
                        val lp = layoutParams as WindowManager.LayoutParams
                        menuOriginX = lp.x
                        menuOriginY = lp.y
                        lp.width = host.dp(250)
                        lp.height = host.dp(58 + (if (host.profileCreationId != null) 9 else 8) * 44)
                        lp.x = (lp.x - host.dp(192)).coerceAtLeast(0)
                        lp.y = (menuOriginY - (lp.height - host.dp(58)) / 2).coerceIn(
                            0, (resources.displayMetrics.heightPixels - lp.height).coerceAtLeast(0)
                        )
                        translationX = 0f
                        lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        host.updateControlLayout(this, lp)
                        isFocusableInTouchMode = true
                        requestFocus()
                        invalidate()
                    } else {
                        if (host.temporaryRevealActive) {
                            host.endTemporaryReveal()
                            pressedMenuIndex = -1
                            collapseMenu()
                            wake()
                            return true
                        }
                        if (event.x >= width - host.dp(58)) {
                            collapseMenu()
                            wake()
                            return true
                        }
                        val y = event.y
                        pressedMenuIndex = -1
                        when {
                            y < host.dp(58) -> host.beginManualHideSelection()
                            y < host.dp(102) -> Unit
                            y < host.dp(146) -> {
                                if (host.profileCreationId != null) host.saveProfileCreation()
                                else host.beginProfileCreation()
                            }
                            host.profileCreationId != null && y < host.dp(190) -> host.cancelProfileCreation().also { host.doScan() }
                            y < host.dp(if (host.profileCreationId != null) 234 else 190) -> host.removeLastManualArea()
                            y < host.dp(if (host.profileCreationId != null) 278 else 234) -> host.removeAllManualAreas()
                            y < host.dp(if (host.profileCreationId != null) 322 else 278) -> host.toggleManualAreas()
                            y < host.dp(if (host.profileCreationId != null) 366 else 322) -> host.beginManualAreaMove()
                            y < host.dp(if (host.profileCreationId != null) 410 else 366) -> host.beginManualAreaResize()
                            else -> host.closeManualSession()
                        }
                        if (host.isCurrentControl(this) && host.manualSessionActive) {
                            collapseMenu()
                        }
                        if (host.isCurrentControl(this)) wake()
                    }

                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(exportTreeLongPress)
                    exportTreeLongPressTriggered = false
                    if (host.temporaryRevealActive) host.endTemporaryReveal()
                    pressedMenuIndex = -1
                    if (dragging) {
                        flushDragPosition()
                        host.hideCloseTarget()
                    }
                    dragging = false
                    invalidate()
                    if (host.isCurrentControl(this)) postDelayed(fade, 900)
                    return true
                }
            }
            return true
        }

        private fun collapseMenu() {
            menu = false
            val lp = layoutParams as WindowManager.LayoutParams
            lp.width = host.dp(58)
            lp.height = host.dp(58)
            lp.x = menuOriginX.coerceIn(0, (resources.displayMetrics.widthPixels - host.dp(58)).coerceAtLeast(0))
            lp.y = menuOriginY.coerceIn(0, (resources.displayMetrics.heightPixels - host.dp(58)).coerceAtLeast(0))
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            translationX = 0f
            host.updateControlLayout(this, lp)
            clearFocus()
            invalidate()
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(exportTreeLongPress)
            removeCallbacks(dragFrame)
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (menu && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    collapseMenu()
                    wake()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        private fun purple() = Color.rgb(139, 92, 246)
    }
