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

class MainActivity : FragmentActivity() {
    // The app requests approximate location only; GPS_PROVIDER requires fine permission.
    internal val locationProviders = listOf(LocationManager.NETWORK_PROVIDER)
    // Swizy's violet identity: deep plum surfaces keep the accent vivid without glare.
    internal val purple = Color.rgb(139, 92, 246) // #8B5CF6
    private val backgroundColor = Color.rgb(17, 14, 27) // #110E1B
    internal val panel = Color.rgb(27, 23, 42) // #1B172A
    internal val panelRaised = Color.rgb(39, 33, 58) // #27213A
    internal val border = Color.rgb(65, 55, 91) // #41375B
    internal val secondary = Color.rgb(190, 181, 211) // soft lavender
    internal lateinit var content: LinearLayout
    internal lateinit var menu: LinearLayout
    internal lateinit var pageTitle: TextView
    private lateinit var root: FrameLayout
    private lateinit var mainScrollView: ScrollView
    private var savedScrollY = 0
    private lateinit var navigationBar: LinearLayout
    private val navigationItems = mutableListOf<Pair<Int, TextView>>()
    internal var currentPage = 0
    private var pageBeforeSettings = 0
    private var settingsButton: ImageButton? = null
    internal var prayerRequestInFlight = false
    internal val prayerRepository by lazy { PrayerRepository() }
    internal var prayerRequestId = 0L
    internal var monthlyPrayerRequestId = 0L
    internal var monthlyPrayerRequestKey: String? = null
    internal var prayerCountdownRunnable: Runnable? = null
    internal var activeLocationListener: LocationListener? = null
    internal var travelLocationListener: LocationListener? = null
    internal var pendingTravelCoordinates: Pair<Double, Double>? = null
    private var unlockedThisSession = false
    private var lockPromptActive = false
    private var deviceCredentialLauncherActive = false
    private var lockOverlay: LinearLayout? = null
    private var lockMessage: TextView? = null
    private val appLockDelayMs = 60_000L
    private val lockRequestCode = 4401
    internal var sensorManager: SensorManager? = null
    internal var rotationSensor: Sensor? = null
    internal var compassAzimuth = 0f
    internal var compassTilt = 0f
    internal var compassInitialized = false
    private var lastHeadingTimestampNanos = 0L
    internal var compassAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
    internal var measuredMagneticFieldUt: Float? = null
    internal var expectedMagneticFieldUt: Float? = null
    internal var magneticDisturbanceSamples = 0
    internal var magneticClearSamples = 0
    internal var magneticFieldDisturbed = false
    internal var compassView: CompassView? = null
    internal var compassRefreshNote: TextView? = null
    private var displayRotation = Surface.ROTATION_0
    internal var accelSensor: Sensor? = null
    internal var magSensor: Sensor? = null
    internal val prayerLabels = linkedMapOf(
        "Fajr" to "Fajr",
        "Sunrise" to "Sunrise",
        "Dhuhr" to "Dhuhr",
        "Asr" to "Asr",
        "Maghrib" to "Maghrib",
        "Isha" to "Isha"
    )

    override fun attachBaseContext(newBase: Context) {
        val savedLanguage = newBase.getSharedPreferences("avb", Context.MODE_PRIVATE)
            .getString("app_language", "ar") ?: "ar"
        val platformLanguage = if (Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val locales = newBase.getSystemService(LocaleManager::class.java).applicationLocales
                if (!locales.isEmpty) locales[0].language else null
            }.getOrNull()
        } else null
        val language = platformLanguage?.takeIf { it.isNotBlank() } ?: savedLanguage
        val locale = Locale.forLanguageTag(language)
        Locale.setDefault(locale)
        val configuration = Configuration(newBase.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        super.attachBaseContext(newBase.createConfigurationContext(configuration))
    }

    internal fun currentAppLanguage(): String {
        if (Build.VERSION.SDK_INT >= 33) {
            val locales = getSystemService(LocaleManager::class.java).applicationLocales
            if (!locales.isEmpty) return locales[0].language
        }
        return getSharedPreferences("avb", MODE_PRIVATE).getString("app_language", "ar") ?: "ar"
    }

    private fun changeAppLanguage(language: String) {
        if (language == currentAppLanguage()) return
        getSharedPreferences("avb", MODE_PRIVATE).edit()
            .putString("app_language", language).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags(language)
        } else {
            recreate()
        }
    }

    internal fun translate(value: String): String =
        UiText.translate(value, currentAppLanguage(), this)

    internal fun localizeTree(view: View, language: String = currentAppLanguage()) {
        if (view is TextView && view.tag != USER_CONTENT_TAG) {
            view.text = UiText.translate(view.text.toString(), language, this)
            if (view is EditText) {
                view.hint = UiText.translate(view.hint?.toString().orEmpty(), language, this)
            }
            if (language == "ar" && Build.VERSION.SDK_INT >= 26) {
                val bold = view.typeface?.isBold == true
                // Android's system sans family covers Arabic without external font assets.
                view.typeface = Typeface.create(
                    "sans-serif",
                    if (bold) Typeface.BOLD else Typeface.NORMAL
                )
            }
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                localizeTree(view.getChildAt(index), language)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        currentPage = savedInstanceState?.getInt(STATE_PAGE, 0)?.coerceIn(0, 4) ?: 0
        savedScrollY = savedInstanceState?.getInt(STATE_SCROLL_Y, 0)?.coerceAtLeast(0) ?: 0
        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        showShell()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (menu.visibility == View.VISIBLE) {
                    toggleMenu()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        savedScrollY = if (::mainScrollView.isInitialized) mainScrollView.scrollY else savedScrollY
        outState.putInt(STATE_PAGE, currentPage)
        outState.putInt(STATE_SCROLL_Y, savedScrollY)
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::content.isInitialized || !::mainScrollView.isInitialized) return
        val scrollY = mainScrollView.scrollY
        root.layoutDirection = if (currentAppLanguage() == "ar") {
            View.LAYOUT_DIRECTION_RTL
        } else {
            View.LAYOUT_DIRECTION_LTR
        }
        openPage(currentPage, preserveScroll = true, restoreScrollY = scrollY)
    }

    override fun onDestroy() {
        prayerRequestId++
        monthlyPrayerRequestId++
        prayerCountdownRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        prayerCountdownRunnable = null
        prayerRequestInFlight = false
        activeLocationListener?.let { listener ->
            runCatching {
                (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
            }
        }
        activeLocationListener = null
        stopTravelLocationUpdates()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) {
            openPage(currentPage, preserveScroll = true, restoreScrollY = savedScrollY)
        } else {
            registerSensors()
        }
        if (Prefs.travelMode(this) && Prefs.useGps(this)) startTravelLocationUpdates()
        enforceAppLock()
    }

    override fun onStop() {
        if (Prefs.appLockEnabled(this)) Prefs.setAppLockBackgroundedAt(this, System.currentTimeMillis())
        super.onStop()
    }

    @Deprecated("Deprecated in Android")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == lockRequestCode) {
            deviceCredentialLauncherActive = false
            if (resultCode == RESULT_OK) unlockApp()
            else showLockMessage(translate("Authentication required to open Swizy."))
            return
        }

        if (requestCode != EXPORT_REQUEST && requestCode != IMPORT_REQUEST) return
        if (resultCode != RESULT_OK || data?.data == null) return

        runCatching {
            if (requestCode == EXPORT_REQUEST) {
                contentResolver.openOutputStream(data.data!!)?.use { stream ->
                    OutputStreamWriter(stream).use { it.write(Prefs.exportData(this)) }
                }
                Toast.makeText(this, translate("Layouts exported"), Toast.LENGTH_SHORT).show()
            } else {
                val json = contentResolver.openInputStream(data.data!!)?.use {
                    InputStreamReader(it).use { reader -> reader.readText() }
                } ?: return
                Prefs.importData(this, json)
                AvatarService.instance?.refresh()
                showSettings()
                Toast.makeText(this, translate("Layouts imported"), Toast.LENGTH_SHORT).show()
            }
        }.onFailure {
            Toast.makeText(this, translate("Backup failed: ${it.message}"), Toast.LENGTH_LONG).show()
        }
    }

    override fun onPause() {
        if (::mainScrollView.isInitialized) savedScrollY = mainScrollView.scrollY
        super.onPause()
        prayerCountdownRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        prayerCountdownRunnable = null
        stopTravelLocationUpdates()
        activeLocationListener?.let { listener ->
            runCatching {
                (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(listener)
            }
        }
        activeLocationListener = null
        AvatarService.instance?.endTemporaryReveal()
        unregisterSensors()
    }

    private fun enforceAppLock() {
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

    private fun showLockOverlay() {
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

    private fun showLockMessage(message: String) { if (lockOverlay == null) showLockOverlay(); lockMessage?.text = message }
    private fun removeLockOverlay() { lockOverlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; lockOverlay = null; lockMessage = null }
    private fun unlockApp() {
        unlockedThisSession = true
        lockPromptActive = false
        deviceCredentialLauncherActive = false
        Prefs.setAppLockBackgroundedAt(this, 0L)
        removeLockOverlay()
    }

    private fun isDeviceSecure(): Boolean = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    @Suppress("DEPRECATION") // Required only for the Android 10-and-older credential fallback.
    private fun launchDeviceCredential() {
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
        val intent = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager)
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

    private fun authenticateForApp() {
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

    private fun enableAppLock(enabled: Boolean): Boolean {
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
    private fun registerSensors() {
        if (sensorManager == null) {
            sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        }
        displayRotation = currentDisplayRotation()
        compassInitialized = false
        compassRefreshNote?.visibility = View.VISIBLE
        lastHeadingTimestampNanos = 0L
        compassAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE
        measuredMagneticFieldUt = null
        magneticDisturbanceSamples = 0
        magneticClearSamples = 0
        magneticFieldDisturbed = false

        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (rotationSensor != null) {
            sensorManager?.registerListener(
                sensorListener, rotationSensor, SensorManager.SENSOR_DELAY_GAME
            )
            // Monitor raw magnetic-field strength as an independent interference hint.
            // This is diagnostic only; the fused rotation-vector sensor still supplies heading.
            if (magSensor != null) {
                sensorManager?.registerListener(
                    magneticMonitorListener, magSensor, SensorManager.SENSOR_DELAY_NORMAL
                )
            }
        } else if (accelSensor != null && magSensor != null) {
            sensorManager?.registerListener(
                accelMagListener, accelSensor, SensorManager.SENSOR_DELAY_GAME
            )
            sensorManager?.registerListener(
                accelMagListener, magSensor, SensorManager.SENSOR_DELAY_GAME
            )
        }
        compassView?.setSensorState(false, compassAccuracy, magneticFieldDisturbed)
    }

    private fun currentDisplayRotation(): Int =
        if (Build.VERSION.SDK_INT >= 30) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }

    private fun unregisterSensors() {
        sensorManager?.unregisterListener(sensorListener)
        sensorManager?.unregisterListener(accelMagListener)
        sensorManager?.unregisterListener(magneticMonitorListener)
        compassInitialized = false
        lastHeadingTimestampNanos = 0L
        compassView?.setSensorState(false, compassAccuracy, magneticFieldDisturbed)
    }

    private fun updateMagneticField(values: FloatArray) {
        if (values.size < 3) return
        val x = values[0]
        val y = values[1]
        val z = values[2]
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return

        val measured = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat()
        if (!measured.isFinite() || measured <= 0f) return
        measuredMagneticFieldUt = measured

        val expected = expectedMagneticFieldUt
        if (expected != null) {
            // Require repeated out-of-range samples to avoid warnings flickering on noise.
            // The broad tolerance detects gross anomalies, not every directional distortion.
            val suspicious = kotlin.math.abs(measured - expected) > maxOf(12f, expected * 0.25f)
            if (suspicious) {
                magneticDisturbanceSamples++
                magneticClearSamples = 0
                if (magneticDisturbanceSamples >= 3) magneticFieldDisturbed = true
            } else {
                magneticClearSamples++
                magneticDisturbanceSamples = 0
                if (magneticClearSamples >= 5) magneticFieldDisturbed = false
            }
        }

        compassView?.setSensorState(
            compassInitialized, compassAccuracy, magneticFieldDisturbed
        )
    }

    private fun updateHeadingFromMatrix(R: FloatArray, timestampNanos: Long) {
        // Display remapping makes the heading refer to the displayed top edge.
        val rotation = currentDisplayRotation().also { displayRotation = it }
        val (xAxis, yAxis) = when (rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        val remapped = FloatArray(9)
        if (!SensorManager.remapCoordinateSystem(R, xAxis, yAxis, remapped)) return

        val orientation = FloatArray(3)
        SensorManager.getOrientation(remapped, orientation)

        // Android's rotation matrix supplies tilt-compensated magnetic azimuth.
        // Keep this magnetic heading paired with the magnetic Qibla target.
        val rawMagneticAzimuth = QiblaMath.normalize360(
            Math.toDegrees(orientation[0].toDouble()).toFloat()
        )
        val pitchDegrees = Math.toDegrees(orientation[1].toDouble()).toFloat()
        val now = if (timestampNanos > 0L) timestampNanos else SystemClock.elapsedRealtimeNanos()

        if (!compassInitialized) {
            compassAzimuth = rawMagneticAzimuth
            compassTilt = kotlin.math.abs(pitchDegrees)
            compassInitialized = true
        } else {
            val elapsedSeconds = ((now - lastHeadingTimestampNanos).coerceAtLeast(1L)) / 1_000_000_000f
            val alpha = (1f - Math.exp((-elapsedSeconds / 0.24f).toDouble()).toFloat())
                .coerceIn(0.04f, 0.42f)
            val delta = QiblaMath.normalizeSigned(rawMagneticAzimuth - compassAzimuth)
            val responsiveAlpha = if (kotlin.math.abs(delta) > 70f) maxOf(alpha, 0.34f) else alpha
            compassAzimuth = QiblaMath.smoothAngle(
                compassAzimuth, rawMagneticAzimuth, responsiveAlpha
            )
            compassTilt += (kotlin.math.abs(pitchDegrees) - compassTilt) * 0.18f
        }
        if (!compassTilt.isFinite()) compassTilt = kotlin.math.abs(pitchDegrees)
        lastHeadingTimestampNanos = now

        compassRefreshNote?.visibility = View.GONE
        compassView?.setHeading(
            compassAzimuth, compassTilt, compassAccuracy, magneticFieldDisturbed
        )
    }

    private val sensorListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            compassAccuracy = accuracy
            compassView?.setSensorState(
                compassInitialized, compassAccuracy, magneticFieldDisturbed
            )
        }
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR ||
                event.sensor.type == Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) {
                compassAccuracy = event.accuracy
                val matrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                updateHeadingFromMatrix(matrix, event.timestamp)
            }
        }
    }

    private val magneticMonitorListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            // Keep the rotation-vector accuracy as the main heading quality indicator.
        }
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                updateMagneticField(event.values)
            }
        }
    }

    private val accelMagListener = object : SensorEventListener {
        internal val gravity = FloatArray(3)
        private val geomagnetic = FloatArray(3)
        private var hasGravity = false
        private var hasGeomagnetic = false
        private var gravityTimestamp = 0L
        private var magneticTimestamp = 0L

        fun resetSamples() {
            hasGravity = false
            hasGeomagnetic = false
            gravityTimestamp = 0L
            magneticTimestamp = 0L
            gravity.fill(0f)
            geomagnetic.fill(0f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) {
                compassAccuracy = accuracy
                compassView?.setSensorState(
                    compassInitialized, compassAccuracy, magneticFieldDisturbed
                )
            }
        }
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    if (event.values.size < 3) return
                    val a = 0.82f
                    if (!hasGravity) {
                        System.arraycopy(event.values, 0, gravity, 0, 3)
                        hasGravity = true
                    } else {
                        for (i in 0..2) gravity[i] = a * gravity[i] + (1f - a) * event.values[i]
                    }
                    gravityTimestamp = event.timestamp
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    if (event.values.size < 3) return
                    compassAccuracy = event.accuracy
                    System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                    hasGeomagnetic = true
                    magneticTimestamp = event.timestamp
                    updateMagneticField(event.values)
                }
            }

            if (!hasGravity || !hasGeomagnetic) return
            val now = maxOf(gravityTimestamp, magneticTimestamp)
            if (now - minOf(gravityTimestamp, magneticTimestamp) > 1_000_000_000L) return

            val matrix = FloatArray(9)
            if (SensorManager.getRotationMatrix(matrix, null, gravity, geomagnetic)) {
                updateHeadingFromMatrix(matrix, now)
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (menu.visibility == View.VISIBLE && event.actionMasked == MotionEvent.ACTION_DOWN) {
            val location = IntArray(2)
            menu.getLocationOnScreen(location)
            val inside = event.rawX >= location[0] &&
                event.rawX < location[0] + menu.width &&
                event.rawY >= location[1] &&
                event.rawY < location[1] + menu.height
            if (!inside) {
                toggleMenu()
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun showShell() {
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

    private fun addNavigationItem(label: String, page: Int) {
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

    internal fun refreshNavigation() {
        if (!::navigationBar.isInitialized) return
        navigationItems.forEach { (page, item) ->
            val selected = currentPage == page || (currentPage == 3 && page == 2)
            item.setTextColor(if (selected) Color.WHITE else secondary)
            item.background = if (selected) rounded(purple, 12) else rounded(Color.TRANSPARENT, 12)
        }
        if (::pageTitle.isInitialized) pageTitle.text = translate(pageTitle.text.toString())
    }

    internal fun openPage(
        page: Int,
        preserveScroll: Boolean = false,
        restoreScrollY: Int? = null
    ) {
        prayerCountdownRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        prayerCountdownRunnable = null
        val targetPage = page.mod(5)
        val targetScrollY = when {
            restoreScrollY != null -> restoreScrollY.coerceAtLeast(0)
            preserveScroll && ::mainScrollView.isInitialized -> mainScrollView.scrollY
            targetPage == currentPage && ::mainScrollView.isInitialized -> mainScrollView.scrollY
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
            accelMagListener.resetSamples()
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
        localizeTree(content)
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
        if (::mainScrollView.isInitialized) {
            mainScrollView.post { mainScrollView.scrollTo(0, targetScrollY) }
        }
    }

    private fun navigate(step: Int) {
        // Settings is intentionally excluded from swipe navigation; open it only via the gear.
        val swipePages = 4
        openPage((currentPage + step).mod(swipePages))
    }

    private fun toggleMenu() {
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

    private fun showSettings() {
        pageTitle.text = "Settings"
        content.removeAllViews()
        val languageCard = card("Language") {
            addText(it, "Choose the language used by Swizy.")
            val language = styledSpinner()
            language.adapter = optionAdapter(arrayOf("العربية", "English"))
            language.setSelection(if (currentAppLanguage() == "ar") 0 else 1)
            language.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val selected = if (position == 0) "ar" else "en"
                    if (selected != currentAppLanguage()) changeAppLanguage(selected)
                }
            }
            it.addView(language, LinearLayout.LayoutParams(-1, dp(52)))
        }
        content.addView(languageCard)
        val appLockCard = card("App lock") { cardContent ->
            addText(cardContent, "Protect Swizy when you open it. It locks again after 60 seconds in the background.")
            val appLock = Switch(this).apply {
                text = translate("Lock app with fingerprint")
                textSize = 16f
                setTextColor(Color.WHITE)
                isChecked = Prefs.appLockEnabled(this@MainActivity)
                setOnCheckedChangeListener { button, checked ->
                    if (!enableAppLock(checked)) {
                        button.setOnCheckedChangeListener(null)
                        button.isChecked = false
                        button.setOnCheckedChangeListener { _, next -> enableAppLock(next) }
                    }
                }
            }
            cardContent.addView(appLock)
        }
        content.addView(appLockCard)
        // Keep the existing controls intact while presenting them in a calmer visual hierarchy.
        content.addView(collapsibleSection("swizy", defaultOpen = true) { section ->
            addText(section, "Control how swizy masks profile pictures.")
            addText(section, "swizy mask mode")
            val mode = styledSpinner()
            mode.adapter = optionAdapter(
                arrayOf("Simple line", "Dynamic circle", "Do nothing (manual only)")
            )
            mode.setSelection(Prefs.maskMode(this).ordinal)
            mode.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, position: Int, id: Long
                ) {
                    val selected = Prefs.MaskMode.entries[position]
                    if (selected != Prefs.maskMode(this@MainActivity)) {
                        Prefs.setMaskMode(this@MainActivity, selected)
                        AvatarService.instance?.refreshAppearance(rescan = true)
                    }
                }
            })
            section.addView(mode, LinearLayout.LayoutParams(-1, dp(52)))
            addText(section, "Mask color")
            val color = styledSpinner()
            color.adapter = optionAdapter(
                arrayOf("Black (privacy safe)", "Purple", "White")
            )
            color.setSelection(Prefs.boxColor(this).ordinal)
            color.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, position: Int, id: Long
                ) {
                    val selected = Prefs.BoxColor.entries[position]
                    if (selected != Prefs.boxColor(this@MainActivity)) {
                        Prefs.setBoxColor(this@MainActivity, selected)
                        AvatarService.instance?.refreshAppearance()
                    }
                }
            })
            section.addView(color, LinearLayout.LayoutParams(-1, dp(52)))
            addSlider(section, "Mask opacity (black boxes)", 25, 100, Prefs.boxOpacity(this)) {
                Prefs.setBoxOpacity(this, it)
                AvatarService.instance?.refreshAppearance()
            }
            addSlider(section, "Paw opacity when idle", 35, 100, Prefs.controlOpacity(this)) {
                Prefs.setControlOpacity(this, it)
                AvatarService.instance?.refreshAppearance()
            }
            addSlider(section, "Line thickness", 4, 64, Prefs.lineThicknessDp(this)) {
                Prefs.setLineThicknessDp(this, it)
                AvatarService.instance?.refreshAppearance(rescan = true)
            }
            addSlider(section, "Dynamic circle size", 24, 96, Prefs.circleSizeDp(this)) {
                Prefs.setCircleSizeDp(this, it)
                AvatarService.instance?.refreshAppearance(rescan = true)
            }
            val indicator = Switch(this).apply {
                text = "Show privacy indicator while masking"
                textSize = 16f
                setTextColor(Color.WHITE)
                isChecked = Prefs.privacyIndicator(this@MainActivity)
                setOnCheckedChangeListener { _, checked ->
                    Prefs.setPrivacyIndicator(this@MainActivity, checked)
                    AvatarService.instance?.refreshAppearance()
                }
            }
            section.addView(indicator)
            val performance = Switch(this).apply {
                text = "Battery saver mode"
                textSize = 16f
                setTextColor(Color.WHITE)
                isChecked = Prefs.performanceMode(this@MainActivity)
                setOnCheckedChangeListener { _, checked ->
                    Prefs.setPerformanceMode(this@MainActivity, checked)
                    AvatarService.instance?.refresh()
                }
            }
            section.addView(performance)
            addText(section, "Quick Settings action")
            val tileAction = styledSpinner()
            tileAction.adapter = optionAdapter(
                arrayOf("Start app", "Start app and summon the paw")
            )
            tileAction.setSelection(Prefs.tileAction(this).ordinal)
            tileAction.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, position: Int, id: Long
                ) {
                    val selected = Prefs.TileAction.entries[position]
                    Prefs.setTileAction(this@MainActivity, selected)
                    if (selected == Prefs.TileAction.START_APP) {
                        AvatarService.instance?.dismissManualHideControl()
                    }
                }
            })
            section.addView(tileAction, LinearLayout.LayoutParams(-1, dp(52)))
        })
        content.addView(collapsibleSection("Sibha", defaultOpen = false) { section ->
            addText(section, "Settings for the prayer counter.")
            val peep = EditText(this).apply {
                hint = "Peep every N counts (0 disables)"
                setText(Prefs.sibhaPeepEvery(this@MainActivity).takeIf { it > 0 }?.toString() ?: "")
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setTextColor(Color.WHITE)
                setHintTextColor(secondary)
            }
            section.addView(peep)
            val save = actionButton("Save Sibha reminder")
            save.setOnClickListener {
                Prefs.setSibhaPeepEvery(this@MainActivity, peep.text.toString().toIntOrNull() ?: 0)
                Toast.makeText(this, translate("Sibha reminder saved"), Toast.LENGTH_SHORT).show()
            }
            section.addView(save)
        })
        content.addView(collapsibleSection("Prayers", defaultOpen = false) { section ->
            addText(section, "Prayer time calculation and announcement settings.")
            addText(section, "Prayer calculation method")
            addText(section, "Egyptian General Authority: Egypt-focused timings. Muslim World League: widely used internationally. Umm Al-Qura: Saudi convention. Karachi: commonly used in South Asia. ISNA: commonly used in North America. They differ mainly in the solar angles used for Fajr and Isha; follow your local mosque if it uses a specific method.")
            addText(section, "Choose the method used by your local community when known. Egypt's General Authority is a sensible default in Egypt.")
            val method = styledSpinner()
            val methodNames = arrayOf(
                "Egyptian General Authority",
                "Muslim World League",
                "Umm Al-Qura",
                "Karachi",
                "ISNA"
            )
            val methodValues = intArrayOf(5, 3, 4, 1, 2)
            method.adapter = optionAdapter(methodNames)
            method.setSelection(methodValues.indexOf(Prefs.prayerMethod(this)).coerceAtLeast(0))
            method.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: AdapterView<*>?, view: View?, position: Int, id: Long
                ) {
                    if (Prefs.prayerMethod(this@MainActivity) != methodValues[position]) {
                        // A response calculated with the previous method must not overwrite this one.
                        prayerRequestId++
                        prayerRequestInFlight = false
                        Prefs.setPrayerMethod(this@MainActivity, methodValues[position])
                        val lat = Prefs.latitude(this@MainActivity).toDoubleOrNull()
                        val lon = Prefs.longitude(this@MainActivity).toDoubleOrNull()
                        if (lat != null && lon != null) fetchPrayerTimesFor(lat, lon)
                    }
                }
            })
            section.addView(method, LinearLayout.LayoutParams(-1, dp(52)))
            addText(section, "Asr calculation rule")
            addText(section, "Standard (Shafi'i) uses a shadow factor of 1. Hanafi uses a shadow factor of 2, so Asr is generally later.")
            val asrSchool = styledSpinner()
            asrSchool.adapter = optionAdapter(arrayOf("Standard (Shafi'i)", "Hanafi"))
            asrSchool.setSelection(Prefs.asrSchool(this))
            asrSchool.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (Prefs.asrSchool(this@MainActivity) != position) {
                        prayerRequestId++
                        prayerRequestInFlight = false
                        Prefs.setAsrSchool(this@MainActivity, position)
                        val lat = Prefs.latitude(this@MainActivity).toDoubleOrNull()
                        val lon = Prefs.longitude(this@MainActivity).toDoubleOrNull()
                        if (lat != null && lon != null) fetchPrayerTimesFor(lat, lon)
                    }
                }
            }
            section.addView(asrSchool, LinearLayout.LayoutParams(-1, dp(52)))
            val format = Switch(this).apply {
                text = "Use 24-hour prayer times"
                textSize = 16f
                setTextColor(Color.WHITE)
                isChecked = Prefs.prayer24Hour(this@MainActivity)
                setOnCheckedChangeListener { _, checked ->
                    Prefs.setPrayer24Hour(this@MainActivity, checked)
                }
            }
            section.addView(format)
            val headsetTime = Switch(this).apply {
                text = "Speak the time on long-press headset button"
                textSize = 16f
                setTextColor(Color.WHITE)
                isChecked = Prefs.headsetTime(this@MainActivity)
                setOnCheckedChangeListener { _, checked ->
                    Prefs.setHeadsetTime(this@MainActivity, checked)
                    AvatarService.instance?.refresh()
                }
            }
            section.addView(headsetTime)
            val voiceInfo = actionButton("How to change voice")
            voiceInfo.setOnClickListener {
                showVoiceInstructions()
            }
            section.addView(voiceInfo)
            val testTime = actionButton("Say the time now")
            testTime.setOnClickListener {
                val service = AvatarService.instance
                if (service != null) service.announceCurrentTime()
                else Toast.makeText(this, translate("Turn on the swizy accessibility service first"), Toast.LENGTH_SHORT).show()
            }
            section.addView(testTime)
        })
        content.addView(collapsibleSection("Profiles & backup", defaultOpen = false) { section ->
            addText(section, "Manual boxes are saved separately for each app profile and screen orientation.")
            addText(
                section,
                "Create profiles from the paw menu: choose Add profile in the target app, draw your boxes, then choose Save profile. swizy will apply that profile automatically whenever the app is open."
            )
            val profiles = Prefs.profiles(this)
            profiles.forEach { profile ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(this@MainActivity).apply {
                    text = "${profile.name}\n${profile.packageName}"
                    textSize = 14f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, dp(58), 1f))
                val remove = actionButton("Remove")
                remove.setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(translate("Remove profile?"))
                        .setMessage(profile.name)
                        .setPositiveButton(translate("Remove")) { _, _ ->
                            Prefs.deleteProfile(this@MainActivity, profile.id)
                            AvatarService.instance?.refresh()
                            showSettings()
                        }
                        .setNegativeButton(translate("Cancel"), null)
                        .show()
                }
                row.addView(remove, LinearLayout.LayoutParams(dp(110), dp(52)))
                section.addView(row)
            }
            val export = actionButton("Export layouts")
            export.setOnClickListener { exportBackup() }
            section.addView(export)
            val import = actionButton("Import layouts")
            import.setOnClickListener { importBackup() }
            section.addView(import)
        })
        if (((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)) {
            content.addView(collapsibleSection("Diagnostics", defaultOpen = false) { section ->
                addText(
                    section,
                    "Capture the current app's accessibility layout for debugging. Personal text, names, message contents, and descriptions are excluded."
                )
                val capture = actionButton("Capture privacy-safe accessibility tree")
                capture.setOnClickListener {
                    val service = AvatarService.instance
                    val file = service?.exportAccessibilityTree()
                    val message = when {
                        service == null -> "Enable Lowery's accessibility service first."
                        file == null -> "No active accessibility window was available. Open a supported app and try again."
                        else -> "Saved: ${file.absolutePath}"
                    }
                    Toast.makeText(this, translate(message), Toast.LENGTH_LONG).show()
                }
                section.addView(capture)
            })
        }
        localizeTree(content)
        refreshNavigation()
    }

    private fun collapsibleSection(
        title: String,
        defaultOpen: Boolean,
        body: (LinearLayout) -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), border)
            }
            elevation = dp(1).toFloat()
        }
        val arrow = TextView(this).apply {
            text = if (defaultOpen) "▼" else "▶"
            textSize = 14f
            setTextColor(purple)
            setPadding(0, 0, dp(8), 0)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        header.addView(arrow)
        header.addView(TextView(this).apply {
            text = translate(title)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        box.addView(header)
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (defaultOpen) View.VISIBLE else View.GONE
        }
        body(section)
        box.addView(section)
        header.setOnClickListener {
            val isOpen = section.visibility == View.VISIBLE
            section.visibility = if (isOpen) View.GONE else View.VISIBLE
            arrow.text = if (isOpen) "▶" else "▼"
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(0, 0, 0, dp(12))
            addView(box, LinearLayout.LayoutParams(-1, -2))
        }
        return wrapper
    }

    private fun showVoiceInstructions() {
        AlertDialog.Builder(this)
            .setTitle(translate("Change the announcement voice"))
            .setMessage(translate(
                "1. Go to Settings and search for Text to speech\n" +
                "2. Choose a language you like\n" +
                "3. For voices, go to the favorite engine and click the settings or gear tab on the side and choose Install voice data\n" +
                "4. Choose the language and voice\n" +
                "5. Reboot the phone & enjoy"
            ))
            .setPositiveButton(translate("Open Android Settings")) { _, _ ->
                openTextToSpeechSettings()
            }
            .setNegativeButton(translate("Close"), null)
            .show()
    }

    private fun openTextToSpeechSettings() {
        try {
            startActivity(Intent("android.settings.TTS_SETTINGS"))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    this,
                    translate("Open Android Settings, then search for Text-to-speech output."),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun exportBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "swizy-layouts.json")
        }
        startActivityForResult(intent, EXPORT_REQUEST)
    }

    private fun importBackup() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "application/json"
                addCategory(Intent.CATEGORY_OPENABLE)
            },
            IMPORT_REQUEST
        )
    }

    internal fun vibrateSibhaCompletion() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val effect = VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE)
                getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(effect)
            } else if (Build.VERSION.SDK_INT >= 26) {
                val effect = VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE)
                getSystemService(Vibrator::class.java).vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java).vibrate(140)
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun peepIfNeeded(count: Int, vibrate: Boolean = true) {
        val every = Prefs.sibhaPeepEvery(this)
        if (every <= 0 || count % every != 0) return
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            Handler(Looper.getMainLooper()).postDelayed(
                { runCatching { tone.release() } }, 300
            )
        }
        if (vibrate) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    val effect = VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
                    getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(effect)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    val effect = VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
                    getSystemService(Vibrator::class.java).vibrate(effect)
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Vibrator::class.java).vibrate(60)
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_REQUEST && hasLocationPermission()) {
            if (currentPage == 2) showPrayers()
            if (Prefs.travelMode(this) && Prefs.useGps(this)) {
                maybeRefreshForTravel(force = true)
                startTravelLocationUpdates()
            }
        }
    }

    internal fun card(title: String, body: (LinearLayout) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), border)
            }
            elevation = dp(1).toFloat()
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(4))
        })
        body(box)
        val wrapper = LinearLayout(this).apply {
            setPadding(0, 0, 0, dp(12))
            addView(box, LinearLayout.LayoutParams(-1, -2))
        }
        return wrapper
    }

    internal fun addText(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply {
            this.text = translate(text)
            textSize = 14f
            setTextColor(secondary)
            setPadding(0, dp(8), 0, dp(8))
            setLineSpacing(dp(2).toFloat(), 1f)
        })
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        onChanged: (Int) -> Unit
    ) {
        val value = TextView(this).apply {
            textSize = 14f
            setTextColor(secondary)
        }
        fun renderValue(number: Int) {
            value.text = "${translate(label)}: ${number}${if (label.contains("opacity", true)) "%" else " dp"}"
        }
        val slider = SeekBar(this).apply {
            this.max = max - min
            progress = initial.coerceIn(min, max) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val selected = min + progress
                    renderValue(selected)
                    if (fromUser) onChanged(selected)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        renderValue(initial.coerceIn(min, max))
        parent.addView(value)
        parent.addView(slider, LinearLayout.LayoutParams(-1, dp(42)))
    }

    internal fun actionButton(text: String) = Button(this).apply {
        this.text = translate(text)
        isAllCaps = false
        minHeight = dp(48)
        setPadding(dp(14), 0, dp(14), 0)
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.rgb(183, 156, 255))
            colors = intArrayOf(purple, Color.rgb(105, 65, 205))
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
            setMargins(0, dp(5), 0, dp(5))
        }
    }

    private fun styledSpinner() = Spinner(this).apply {
        background = outlined(panelRaised, border, 12)
        setPopupBackgroundDrawable(outlined(panel, border, 12))
        setPadding(dp(12), 0, dp(12), 0)
    }

    private fun optionAdapter(values: Array<String>) =
        object : ArrayAdapter<String>(this, 0, values) {
            internal fun row(position: Int) = TextView(this@MainActivity).apply {
                text = translate(values[position])
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                minHeight = dp(48)
                background = rounded(panelRaised, 10)
            }

            override fun getView(
                position: Int,
                convertView: View?,
                parent: android.view.ViewGroup
            ): View = row(position)

            override fun getDropDownView(
                position: Int,
                convertView: View?,
                parent: android.view.ViewGroup
            ): View = row(position)
        }

    internal fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    internal fun rounded(color: Int, radiusDp: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun outlined(color: Int, strokeColor: Int, radiusDp: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), strokeColor)
        }

    companion object {
        @Volatile var instance: MainActivity? = null
        internal const val LOCATION_REQUEST = 1001
        private const val EXPORT_REQUEST = 1002
        private const val IMPORT_REQUEST = 1003
        private const val STATE_PAGE = "swizy_current_page"
        private const val STATE_SCROLL_Y = "swizy_scroll_y"
        private const val USER_CONTENT_TAG = "swizy_user_content"
    }
}
