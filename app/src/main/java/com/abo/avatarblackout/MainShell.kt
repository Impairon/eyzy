package com.abo.avatarblackout

import android.app.Activity
import android.app.KeyguardManager
import android.app.LocaleManager
import android.app.AlertDialog
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.LocaleList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Surface
import android.view.View
import android.view.Gravity
import android.view.MotionEvent
import android.view.animation.TranslateAnimation
import android.widget.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.io.InputStreamReader
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import androidx.activity.OnBackPressedCallback
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

internal fun MainActivity.showShell() {
    // Keep the bottom navigation and horizontal page swipes working together.
    root = SwipeFrameLayout(this) { direction -> navigate(direction) }.apply {
        setBackgroundColor(backgroundColor)
        layoutDirection = if (currentAppLanguage() == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }
    val shell = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(backgroundColor)
    }

    val header = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(10))
    }
    val logo = ImageView(this).apply {
        setImageResource(R.drawable.swizy_logo)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Swizy"
    }
    header.addView(logo, LinearLayout.LayoutParams(dp(40), dp(40)))
    pageTitle = TextView(this).apply {
        text = translate("Swizy")
        textSize = 23f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        setPadding(dp(12), 0, dp(8), 0)
    }
    header.addView(pageTitle, LinearLayout.LayoutParams(0, dp(48), 1f))
    settingsButton = ImageButton(this).apply {
        setImageResource(android.R.drawable.ic_menu_preferences)
        imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        background = rounded(panelRaised, 12)
        contentDescription = translate("Settings")
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setOnClickListener {
            if (currentPage == 4) openPage(pageBeforeSettings)
            else {
                pageBeforeSettings = currentPage
                openPage(4)
            }
        }
    }
    header.addView(settingsButton, LinearLayout.LayoutParams(dp(44), dp(44)))
    shell.addView(header)

    mainScrollView = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
    }
    content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(20))
    }
    mainScrollView.addView(content)
    shell.addView(mainScrollView, LinearLayout.LayoutParams(-1, 0, 1f))

    navigationBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(10))
        background = GradientDrawable().apply {
            setColor(panel)
            setStroke(dp(1), border)
            cornerRadius = dp(18).toFloat()
        }
    }
    navigationItems.clear()
    addNavigationItem("Lowery", 0)
    addNavigationItem("Sibha", 1)
    addNavigationItem("Prayers", 2)
    val navHolder = LinearLayout(this).apply {
        setPadding(dp(12), dp(4), dp(12), dp(10))
        addView(navigationBar, LinearLayout.LayoutParams(-1, dp(58)))
    }
    shell.addView(navHolder)

    menu = LinearLayout(this).apply { visibility = View.GONE }
    root.addView(shell, FrameLayout.LayoutParams(-1, -1))
    setContentView(root)
    openPage(currentPage, preserveScroll = true, restoreScrollY = savedScrollY)
}

internal fun MainActivity.addNavigationItem(label: String, page: Int) {
    val item = TextView(this).apply {
        text = translate(label)
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { openPage(page) }
        contentDescription = translate(label)
    }
    navigationBar.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
    navigationItems.add(page to item)
}

internal fun MainActivity.refreshNavigation() {
    if (!isNavigationBarInitialized) return
    navigationItems.forEach { (page, item) ->
        val selected = currentPage == page || (currentPage == 3 && page == 2)
        item.setTextColor(if (selected) Color.WHITE else secondary)
        item.background = if (selected) rounded(purple, 12) else rounded(Color.TRANSPARENT, 12)
    }
    if (isPageTitleInitialized) pageTitle.text = translate(pageTitle.text.toString())
}

internal fun MainActivity.openPage(
    page: Int,
    preserveScroll: Boolean = false,
    restoreScrollY: Int? = null
) {
    prayerCountdownRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
    prayerCountdownRunnable = null
    val targetPage = page.mod(5)
    val targetScrollY = when {
        restoreScrollY != null -> restoreScrollY.coerceAtLeast(0)
        preserveScroll && isMainScrollViewInitialized -> mainScrollView.scrollY
        targetPage == currentPage && isMainScrollViewInitialized -> mainScrollView.scrollY
        else -> 0
    }
    if (currentPage == 3) compassView = null
    if (targetPage == 3) {
        compassInitialized = false
        displayRotation = if (Build.VERSION.SDK_INT >= 30) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }
    }
    currentPage = targetPage
    if (currentPage == 3) {
        // Re-register on every Qibla entry so Android restarts the sensor
        // stream and we wait for fresh readings instead of reusing stale state.
        unregisterSensors()
        resetCompassSamples()
        registerSensors()
    }
    menu.visibility = View.GONE
    when (currentPage) {
        0 -> showLowery()
        1 -> showSibha()
        2 -> showPrayers()
        3 -> showQibla()
        4 -> showSettings()
    }
    // Prayer's builder localizes its content itself because it is also called directly
    // after permission grants and background refreshes. Avoid walking its full view tree twice.
    if (currentPage != 2) localizeTree(content)
    // A short content cross-fade softens page changes without animating layout
    // or keeping the previous page alive in memory.
    content.animate().cancel()
    content.alpha = 0f
    content.animate()
        .alpha(1f)
        .setDuration(160L)
        .setInterpolator(android.view.animation.DecelerateInterpolator())
        .start()
    refreshNavigation()
    savedScrollY = targetScrollY
    if (isMainScrollViewInitialized) {
        mainScrollView.post { mainScrollView.scrollTo(0, targetScrollY) }
    }
}

internal fun MainActivity.navigate(step: Int) {
    // Settings is intentionally excluded from swipe navigation; open it only via the gear.
    val swipePages = 4
    openPage((currentPage + step).mod(swipePages))
}

internal fun MainActivity.toggleMenu() {
    if (menu.visibility == View.VISIBLE) {
        val out = TranslateAnimation(0f, -menu.width.toFloat(), 0f, 0f).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            fillAfter = true
        }

        out.setAnimationListener(object : android.view.animation.Animation.AnimationListener {
            override fun onAnimationStart(animation: android.view.animation.Animation?) = Unit
            override fun onAnimationRepeat(animation: android.view.animation.Animation?) = Unit
            override fun onAnimationEnd(animation: android.view.animation.Animation?) {
                menu.visibility = View.GONE
                menu.clearAnimation()
            }
        })
        menu.startAnimation(out)
    } else {
        menu.visibility = View.VISIBLE
        menu.translationX = -menu.width.toFloat()
        menu.animate().translationX(0f).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }
}
