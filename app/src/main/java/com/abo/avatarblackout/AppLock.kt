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

internal fun MainActivity.enforceAppLock() {
    if (!Prefs.appLockEnabled(this)) {
        unlockedThisSession = true
        Prefs.setAppLockBackgroundedAt(this, 0L)
        removeLockOverlay()
        return
    }
    if (deviceCredentialLauncherActive || lockPromptActive) return
    val backgroundedAt = Prefs.appLockBackgroundedAt(this)
    val expired = backgroundedAt > 0L && System.currentTimeMillis() - backgroundedAt >= appLockDelayMs
    if (!unlockedThisSession || expired) {
        unlockedThisSession = false
        showLockOverlay()
        authenticateForApp()
    } else Prefs.setAppLockBackgroundedAt(this, 0L)
}

internal fun MainActivity.showLockOverlay() {
    if (lockOverlay != null || !::root.isInitialized) return
    val overlay = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(32), dp(32), dp(32))
        setBackgroundColor(backgroundColor)
        isClickable = true
        isFocusable = true
    }
    val logo = ImageView(this).apply { setImageResource(R.drawable.swizy_logo); scaleType = ImageView.ScaleType.FIT_CENTER }
    overlay.addView(logo, LinearLayout.LayoutParams(dp(72), dp(72)).apply { gravity = Gravity.CENTER; bottomMargin = dp(20) })
    val title = TextView(this).apply { text = translate("Swizy is locked"); textSize = 23f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setTextColor(Color.WHITE) }
    overlay.addView(title, LinearLayout.LayoutParams(-1, -2))
    val message = TextView(this).apply { text = translate("Authenticate to continue."); textSize = 14f; gravity = Gravity.CENTER; setTextColor(secondary); setPadding(0, dp(10), 0, dp(22)) }
    lockMessage = message
    overlay.addView(message, LinearLayout.LayoutParams(-1, -2))
    val retry = actionButton(translate("Unlock with fingerprint")).apply { setOnClickListener { authenticateForApp() } }
    overlay.addView(retry, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })
    val credential = actionButton(translate("Use device PIN or password")).apply { setOnClickListener { launchDeviceCredential() } }
    overlay.addView(credential, LinearLayout.LayoutParams(-1, dp(50)))
    root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    lockOverlay = overlay
}

internal fun MainActivity.showLockMessage(message: String) { if (lockOverlay == null) showLockOverlay(); lockMessage?.text = message }
internal fun MainActivity.removeLockOverlay() { lockOverlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; lockOverlay = null; lockMessage = null }
internal fun MainActivity.unlockApp() {
    unlockedThisSession = true
    lockPromptActive = false
    deviceCredentialLauncherActive = false
    Prefs.setAppLockBackgroundedAt(this, 0L)
    removeLockOverlay()
}

internal fun MainActivity.isDeviceSecure(): Boolean = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

@Suppress("DEPRECATION") // Required only for the Android 10-and-older credential fallback.
internal fun MainActivity.launchDeviceCredential() {
    if (!Prefs.appLockEnabled(this) || unlockedThisSession || deviceCredentialLauncherActive || lockPromptActive) return
    if (!isDeviceSecure()) { showLockMessage(translate("Set a PIN, pattern, or password in Android Settings first.")); return }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Modern Android presents the system credential screen through BiometricPrompt.
        lockPromptActive = true
        deviceCredentialLauncherActive = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlockApp()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    lockPromptActive = false
                    deviceCredentialLauncherActive = false
                    showLockMessage(translate("Authentication required to open Swizy."))
                }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(translate("Unlock Swizy"))
            .setSubtitle(translate("Confirm it is you to continue"))
            .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
        return
    }

    // Android 10 and older have no DEVICE_CREDENTIAL-only BiometricPrompt flow.
    @Suppress("DEPRECATION")
    val intent = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
        .createConfirmDeviceCredentialIntent(
            translate("Unlock Swizy"),
            translate("Confirm it is you to continue")
        )
    if (intent == null) {
        showLockMessage(translate("Device screen-lock authentication is unavailable."))
        return
    }
    deviceCredentialLauncherActive = true
    startActivityForResult(intent, lockRequestCode)
}

internal fun MainActivity.authenticateForApp() {
    if (!Prefs.appLockEnabled(this) || unlockedThisSession || lockPromptActive) return
    lockPromptActive = true
    val authenticators = if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL else BiometricManager.Authenticators.BIOMETRIC_STRONG
    if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
        lockPromptActive = false
        showLockMessage(translate("Fingerprint is unavailable. Use your device screen lock."))
        if (isDeviceSecure()) launchDeviceCredential()
        return
    }
    val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlockApp() }
        override fun onAuthenticationFailed() { showLockMessage(translate("Fingerprint not recognized. Try again.")) }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            lockPromptActive = false
            if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) launchDeviceCredential()
            else showLockMessage(translate("Authentication required to open Swizy."))
        }
    })
    val info = BiometricPrompt.PromptInfo.Builder().setTitle(translate("Unlock Swizy")).setSubtitle(translate("Confirm it is you to continue"))
    if (Build.VERSION.SDK_INT >= 30) info.setAllowedAuthenticators(authenticators)
    else info.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setNegativeButtonText(translate("Use device PIN or password"))
    prompt.authenticate(info.build())
}

internal fun MainActivity.enableAppLock(enabled: Boolean): Boolean {
    if (enabled) {
        val auth = if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL else BiometricManager.Authenticators.BIOMETRIC_STRONG
        val biometricReady = BiometricManager.from(this).canAuthenticate(auth) == BiometricManager.BIOMETRIC_SUCCESS
        if (!biometricReady && !isDeviceSecure()) {
            AlertDialog.Builder(this).setTitle(translate("Set up device security first")).setMessage(translate("Add a fingerprint or a PIN, pattern, or password in Android Settings before enabling the app lock."))
                .setPositiveButton(translate("Open Settings")) { _, _ -> startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                .setNegativeButton(translate("Cancel"), null).show()
            return false
        }
    }
    Prefs.setAppLockEnabled(this, enabled)
    if (!enabled) { unlockedThisSession = true; Prefs.setAppLockBackgroundedAt(this, 0L); removeLockOverlay() }
    return true
}
