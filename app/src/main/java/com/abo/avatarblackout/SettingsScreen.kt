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

internal fun MainActivity.showSettings() {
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
            isChecked = Prefs.appLockEnabled(this@showSettings)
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
                if (selected != Prefs.maskMode(this@showSettings)) {
                    Prefs.setMaskMode(this@showSettings, selected)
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
                if (selected != Prefs.boxColor(this@showSettings)) {
                    Prefs.setBoxColor(this@showSettings, selected)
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
            isChecked = Prefs.privacyIndicator(this@showSettings)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setPrivacyIndicator(this@showSettings, checked)
                AvatarService.instance?.refreshAppearance()
            }
        }
        section.addView(indicator)
        val performance = Switch(this).apply {
            text = "Battery saver mode"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = Prefs.performanceMode(this@showSettings)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setPerformanceMode(this@showSettings, checked)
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
                Prefs.setTileAction(this@showSettings, selected)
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
            setText(Prefs.sibhaPeepEvery(this@showSettings).takeIf { it > 0 }?.toString() ?: "")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(secondary)
        }
        section.addView(peep)
        val save = actionButton("Save Sibha reminder")
        save.setOnClickListener {
            Prefs.setSibhaPeepEvery(this@showSettings, peep.text.toString().toIntOrNull() ?: 0)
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
                if (Prefs.prayerMethod(this@showSettings) != methodValues[position]) {
                    // A response calculated with the previous method must not overwrite this one.
                    prayerRequestId++
                    prayerRequestInFlight = false
                    Prefs.setPrayerMethod(this@showSettings, methodValues[position])
                    val lat = Prefs.latitude(this@showSettings).toDoubleOrNull()
                    val lon = Prefs.longitude(this@showSettings).toDoubleOrNull()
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
                if (Prefs.asrSchool(this@showSettings) != position) {
                    prayerRequestId++
                    prayerRequestInFlight = false
                    Prefs.setAsrSchool(this@showSettings, position)
                    val lat = Prefs.latitude(this@showSettings).toDoubleOrNull()
                    val lon = Prefs.longitude(this@showSettings).toDoubleOrNull()
                    if (lat != null && lon != null) fetchPrayerTimesFor(lat, lon)
                }
            }
        }
        section.addView(asrSchool, LinearLayout.LayoutParams(-1, dp(52)))
        val format = Switch(this).apply {
            text = "Use 24-hour prayer times"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = Prefs.prayer24Hour(this@showSettings)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setPrayer24Hour(this@showSettings, checked)
            }
        }
        section.addView(format)
        val headsetTime = Switch(this).apply {
            text = "Speak the time on long-press headset button"
            textSize = 16f
            setTextColor(Color.WHITE)
            isChecked = Prefs.headsetTime(this@showSettings)
            setOnCheckedChangeListener { _, checked ->
                Prefs.setHeadsetTime(this@showSettings, checked)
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
            row.addView(TextView(this@showSettings).apply {
                text = "${profile.name}\n${profile.packageName}"
                textSize = 14f
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, dp(58), 1f))
            val remove = actionButton("Remove")
            remove.setOnClickListener {
                AlertDialog.Builder(this@showSettings)
                    .setTitle(translate("Remove profile?"))
                    .setMessage(profile.name)
                    .setPositiveButton(translate("Remove")) { _, _ ->
                        Prefs.deleteProfile(this@showSettings, profile.id)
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
                    else -> "Scan saved to Documents/swizy_scans"
                }
                Toast.makeText(this, translate(message), Toast.LENGTH_LONG).show()
                if (file != null) {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, file)
                        putExtra(Intent.EXTRA_SUBJECT, "Swizy diagnostic scan")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        clipData = android.content.ClipData.newUri(contentResolver, "Swizy diagnostic scan", file)
                    }
                    startActivity(Intent.createChooser(share, translate("Share diagnostic scan")))
                }
            }
            section.addView(capture)
        })
    }
    localizeTree(content)
    refreshNavigation()
}


internal fun MainActivity.collapsibleSection(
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


internal fun MainActivity.showVoiceInstructions() {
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


internal fun MainActivity.openTextToSpeechSettings() {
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


internal fun MainActivity.exportBackup() {
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_TITLE, "swizy-layouts.json")
    }
    startActivityForResult(intent, MainActivity.EXPORT_REQUEST)
}


internal fun MainActivity.importBackup() {
    startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "application/json"
            addCategory(Intent.CATEGORY_OPENABLE)
        },
        MainActivity.IMPORT_REQUEST
    )
}

