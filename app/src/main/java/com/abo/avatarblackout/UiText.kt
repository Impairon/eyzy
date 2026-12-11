package com.abo.avatarblackout

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale
import java.util.WeakHashMap

/** Maps legacy source phrases to localized Android string resources. */
object UiText {
    private val resourceIds = mapOf(
        "Lowery" to R.string.ui_text_001,
        "Sibha" to R.string.ui_text_002,
        "Prayers" to R.string.ui_text_003,
        "Qibla" to R.string.ui_text_004,
        "Settings" to R.string.ui_text_005,
        "Language" to R.string.ui_text_006,
        "App lock" to R.string.ui_text_007,
        "Lock app with fingerprint" to R.string.ui_text_008,
        "Protect Swizy when you open it. It locks again after 60 seconds in the background." to R.string.ui_text_009,
        "Swizy is locked" to R.string.ui_text_010,
        "Authenticate to continue." to R.string.ui_text_011,
        "Unlock with fingerprint" to R.string.ui_text_012,
        "Use device PIN or password" to R.string.ui_text_013,
        "Fingerprint is unavailable. Use your device screen lock." to R.string.ui_text_014,
        "Fingerprint not recognized. Try again." to R.string.ui_text_015,
        "Authentication required to open Swizy." to R.string.ui_text_016,
        "Unlock Swizy" to R.string.ui_text_017,
        "Confirm it is you to continue" to R.string.ui_text_018,
        "Set a PIN, pattern, or password in Android Settings first." to R.string.ui_text_019,
        "Device screen-lock authentication is unavailable." to R.string.ui_text_020,
        "Set up device security first" to R.string.ui_text_021,
        "Add a fingerprint or a PIN, pattern, or password in Android Settings before enabling the app lock." to R.string.ui_text_022,
        "Open Settings" to R.string.ui_text_023,
        "Choose the language used by Swizy." to R.string.ui_text_024,
        "Diagnostics" to R.string.ui_text_025,
        "While a supported app is open, long-press the floating paw for 0.7 seconds to save its accessibility layout. Personal text, names, message contents, and descriptions are excluded." to R.string.ui_text_026,
        "Capture privacy-safe accessibility tree" to R.string.ui_text_027,
        "Enable Lowery's accessibility service first." to R.string.ui_text_028,
        "No active accessibility window was available. Open a supported app and try again." to R.string.ui_text_029,
        "Saved: " to R.string.ui_text_030,
        "swizy's touch ✨" to R.string.ui_text_031,
        "swizy protects profile pictures with a narrow bar while keeping chats, buttons, and the keyboard usable." to R.string.ui_text_032,
        "swizy is patrol" to R.string.ui_text_033,
        "Open Accessibility settings" to R.string.ui_text_034,
        "Hide an area manually" to R.string.ui_text_035,
        "Choose any part of WhatsApp or another supported app and keep it completely black. The small side control can hide or restore it, choose a new area, or remove it." to R.string.ui_text_036,
        "Summon the paw" to R.string.ui_text_037,
        "Enable the swizy accessibility service first" to R.string.ui_text_038,
        "Use the ball menu, then choose Add" to R.string.ui_text_039,
        "SIBHA" to R.string.ui_text_040,
        "Tap to count" to R.string.ui_text_041,
        "Reset" to R.string.ui_text_042,
        "Undo" to R.string.ui_text_043,
        "Reset count?" to R.string.ui_text_044,
        "Large one-handed Sibha counting area" to R.string.ui_text_045,
        "This will clear the current count." to R.string.ui_text_046,
        "Cycle progress: %1\$d / 33" to R.string.ui_text_047,
        "Qibla finder" to R.string.ui_text_048,
        "Point your phone to find the direction of the Kaaba in Mecca." to R.string.ui_text_049,
        "Enable Swizy in Android Accessibility settings first." to R.string.ui_text_050,
        "Swizy on" to R.string.ui_text_051,
        "Protection active" to R.string.ui_text_052,
        "Protection paused" to R.string.ui_text_053,
        "Enable accessibility service" to R.string.ui_text_054,
        "Calibrate compass" to R.string.ui_text_055,
        "I've done it" to R.string.ui_text_056,
        "Skip" to R.string.ui_text_057,
        "Move the phone slowly in a wide figure-eight for 5–10 seconds.\n\nTilt and rotate it through different angles, then hold it still for a moment.\n\nDo this away from laptops, magnets, car mounts, speakers, and metal objects. If the compass still reports Low or Unreliable, repeat in a different spot." to R.string.ui_text_058,
        "Set your location in the Prayers page first, or enable GPS there, then come back." to R.string.ui_text_059,
        "Go to Prayers" to R.string.ui_text_060,
        "The saved location is invalid. Update it from the Prayers page." to R.string.ui_text_061,
        "Finding compass direction…" to R.string.ui_text_062,
        "Refreshing compass for a moment…" to R.string.ui_text_063,
        "Good" to R.string.ui_text_064,
        "Medium" to R.string.ui_text_065,
        "Low" to R.string.ui_text_066,
        "Unreliable" to R.string.ui_text_067,
        "Your location: " to R.string.ui_text_068,
        "Hold the phone at your comfortable upward angle (around 45° is fine). Keep the screen facing you and use the top edge as the forward direction. The compass compensates for tilt." to R.string.ui_text_069,
        "A live compass sensor is unavailable. The calculated Qibla bearing is shown, but the arrow cannot track your phone." to R.string.ui_text_070,
        "About Qibla" to R.string.ui_text_071,
        "The Qibla is the direction faced during prayer, toward the Kaaba in Mecca. The compass shows this direction relative to north as detected by your phone." to R.string.ui_text_072,
        "Live compass unavailable — showing the calculated bearing only." to R.string.ui_text_073,
        "Magnetic interference detected. Move away from your laptop, magnets or metal." to R.string.ui_text_074,
        "Compass is unreliable. Move away from laptops, magnets and metal, then hold still while it settles." to R.string.ui_text_075,
        "Compass signal is weak. Move away from metal and electronics." to R.string.ui_text_076,
        "Facing Qibla" to R.string.ui_text_077,
        "Hold steady — checking alignment…" to R.string.ui_text_078,
        "Qibla is behind you — turn around." to R.string.ui_text_079,
        "Control how swizy masks profile pictures." to R.string.ui_text_080,
        "swizy mask mode" to R.string.ui_text_081,
        "Simple line" to R.string.ui_text_082,
        "Dynamic circle" to R.string.ui_text_083,
        "Do nothing (manual only)" to R.string.ui_text_084,
        "Mask color" to R.string.ui_text_085,
        "Black (privacy safe)" to R.string.ui_text_086,
        "Purple" to R.string.ui_text_087,
        "White" to R.string.ui_text_088,
        "Mask opacity (black boxes)" to R.string.ui_text_089,
        "Paw opacity when idle" to R.string.ui_text_090,
        "Line thickness" to R.string.ui_text_091,
        "Dynamic circle size" to R.string.ui_text_092,
        "Show privacy indicator while masking" to R.string.ui_text_093,
        "Battery saver mode" to R.string.ui_text_094,
        "Quick Settings action" to R.string.ui_text_095,
        "Start app" to R.string.ui_text_096,
        "Start app and summon the paw" to R.string.ui_text_097,
        "Settings for the prayer counter." to R.string.ui_text_098,
        "Peep every N counts (0 disables)" to R.string.ui_text_099,
        "Save Sibha reminder" to R.string.ui_text_100,
        "Sibha reminder saved" to R.string.ui_text_101,
        "Prayer time calculation and announcement settings." to R.string.ui_text_102,
        "Temporary reveal" to R.string.ui_text_103,
        "Press and hold to temporarily reveal saved hidden areas. Release to restore protection. It automatically restores after 12 seconds." to R.string.ui_text_104,
        "Hold to reveal hidden areas" to R.string.ui_text_105,
        "Next prayer" to R.string.ui_text_106,
        "Prayer times unavailable" to R.string.ui_text_107,
        "Refresh your location to calculate prayer times." to R.string.ui_text_108,
        "Monthly prayer timetable" to R.string.ui_text_109,
        "The current month's timetable is saved on this device and remains available offline." to R.string.ui_text_110,
        "No monthly timetable cached yet. Connect once to download it." to R.string.ui_text_111,
        "Egyptian General Authority: Egypt-focused timings. Muslim World League: widely used internationally. Umm Al-Qura: Saudi convention. Karachi: commonly used in South Asia. ISNA: commonly used in North America. They differ mainly in the solar angles used for Fajr and Isha; follow your local mosque if it uses a specific method." to R.string.ui_text_112,
        "Choose the method used by your local community when known. Egypt's General Authority is a sensible default in Egypt." to R.string.ui_text_113,
        "Asr calculation rule" to R.string.ui_text_114,
        "Standard (Shafi'i) uses a shadow factor of 1. Hanafi uses a shadow factor of 2, so Asr is generally later." to R.string.ui_text_115,
        "Standard (Shafi'i)" to R.string.ui_text_116,
        "Hanafi" to R.string.ui_text_117,
        "Travel mode (refresh when city changes)" to R.string.ui_text_118,
        "Travel mode checks your location while the app is open and refreshes after a move of about 20 km. It does not track you in the background." to R.string.ui_text_119,
        "Date" to R.string.ui_text_120,
        "Prayer calculation method" to R.string.ui_text_121,
        "Egyptian General Authority" to R.string.ui_text_122,
        "Muslim World League" to R.string.ui_text_123,
        "Umm Al-Qura" to R.string.ui_text_124,
        "Karachi" to R.string.ui_text_125,
        "ISNA" to R.string.ui_text_126,
        "Use 24-hour prayer times" to R.string.ui_text_127,
        "Speak the time on long-press headset button" to R.string.ui_text_128,
        "How to change voice" to R.string.ui_text_129,
        "Say the time now" to R.string.ui_text_130,
        "Profiles & backup" to R.string.ui_text_131,
        "Manual boxes are saved separately for each app profile and screen orientation." to R.string.ui_text_132,
        "Choose any part of WhatsApp or another supported app and keep it completely black. The paw menu can hide or restore it, choose a new area, remove it, or temporarily reveal all hidden areas while you hold the reveal row." to R.string.ui_text_133,
        "Remove" to R.string.ui_text_134,
        "Remove profile?" to R.string.ui_text_135,
        "Cancel" to R.string.ui_text_136,
        "Export layouts" to R.string.ui_text_137,
        "Import layouts" to R.string.ui_text_138,
        "Release" to R.string.ui_text_139,
        "Today's prayer times" to R.string.ui_text_140,
        "No current schedule cached" to R.string.ui_text_141,
        "Set a location below and refresh. The last saved schedule remains available offline." to R.string.ui_text_142,
        "Location and updates" to R.string.ui_text_143,
        "Prayer times are fetched once per day and cached for offline use." to R.string.ui_text_144,
        "Use device location" to R.string.ui_text_145,
        "Update prayer times" to R.string.ui_text_146,
        "Enter valid latitude and longitude" to R.string.ui_text_147,
        "Updating prayer times…" to R.string.ui_text_148,
        "Prayer times updated" to R.string.ui_text_149,
        "Could not update. Cached times remain available." to R.string.ui_text_150,
        "Prayer service is temporarily limiting requests. Try again shortly." to R.string.ui_text_151,
        "Prayer service returned an error. Cached times remain available." to R.string.ui_text_152,
        "No internet connection. Cached times remain available." to R.string.ui_text_153,
        "Prayer service returned invalid data. Cached times remain available." to R.string.ui_text_154,
        "Enable location services or enter coordinates." to R.string.ui_text_155,
        "Finding your location…" to R.string.ui_text_156,
        "Location unavailable. Enter coordinates instead." to R.string.ui_text_157,
        "Open Qibla compass" to R.string.ui_text_158,
        "Fajr" to R.string.ui_text_159,
        "Sunrise" to R.string.ui_text_160,
        "Dhuhr" to R.string.ui_text_161,
        "Asr" to R.string.ui_text_162,
        "Maghrib" to R.string.ui_text_163,
        "Isha" to R.string.ui_text_164,
        "Latitude, e.g. 30.0444" to R.string.ui_text_165,
        "Longitude, e.g. 31.2357" to R.string.ui_text_166,
        "Create profiles from the paw menu: choose Add profile in the target app, draw your boxes, then choose Save profile. swizy will apply that profile automatically whenever the app is open." to R.string.ui_text_167,
        "swizy 1.7.0" to R.string.ui_text_168,
        "Changelog: faster scanning, rotation fixes, Qibla compass, refined UI, per-orientation control position." to R.string.ui_text_169,
        "Crash logs are stored locally and are never uploaded automatically." to R.string.ui_text_170,
        "Layouts exported" to R.string.ui_text_171,
        "Layouts imported" to R.string.ui_text_172,
        "Change the announcement voice" to R.string.ui_text_173,
        "Open Android Settings" to R.string.ui_text_174,
        "Close" to R.string.ui_text_175,
        "Open Android Settings, then search for Text-to-speech output." to R.string.ui_text_176,
        "Turn on the swizy accessibility service first" to R.string.ui_text_177,
        "1. Go to Settings and search for Text to speech\n2. Choose a language you like\n3. For voices, go to the favorite engine and click the settings or gear tab on the side and choose Install voice data\n4. Choose the language and voice\n5. Reboot the phone & enjoy" to R.string.ui_text_178,
        "Backup failed" to R.string.ui_text_179,
        "Scan completed" to R.string.ui_text_180,
        "Structure saved" to R.string.ui_text_181,
        "Scan saved to swizy_scans" to R.string.ui_text_200,
        "Share diagnostic scan" to R.string.ui_text_201,
        "Unsupported app" to R.string.ui_text_182,
        "Could not capture structure" to R.string.ui_text_183,
        "Add hidden area" to R.string.ui_text_184,
        "Add profile" to R.string.ui_text_185,
        "Open the app you want to configure first" to R.string.ui_text_186,
        "Return to the app being configured before saving" to R.string.ui_text_187,
        "Edit profile" to R.string.ui_text_188,
        "Save profile" to R.string.ui_text_189,
        "Cancel profile" to R.string.ui_text_190,
        "Remove last added area" to R.string.ui_text_191,
        "Remove all black boxes" to R.string.ui_text_192,
        "Hide all black boxes" to R.string.ui_text_193,
        "Show all black boxes" to R.string.ui_text_194,
        "Move black boxes" to R.string.ui_text_195,
        "Resize black boxes" to R.string.ui_text_196,
        "Drag over the area to hide" to R.string.ui_text_197,
        "Drag a black box to move it" to R.string.ui_text_198,
        "Drag the lower-right corner to resize" to R.string.ui_text_199,
        "Show monthly timetable" to R.string.ui_text_202,
        "Hide monthly timetable" to R.string.ui_text_203
    )

    private val resourceCache = WeakHashMap<Context, MutableMap<String, Resources>>()

    private fun resourcesFor(context: Context, language: String): Resources {
        val appContext = context.applicationContext
        synchronized(resourceCache) {
            val byLanguage = resourceCache.getOrPut(appContext) { mutableMapOf() }
            return byLanguage.getOrPut(language) {
                val configuration = Configuration(appContext.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(language))
                }
                appContext.createConfigurationContext(configuration).resources
            }
        }
    }

    fun translate(value: String, language: String, context: Context): String {
        if (language == "ar") {
            when (value) {
                "Swizy", "swizy" -> return "سويزي"
                "Lowery" -> return "لويري"
            }
            resourceIds[value]?.let { return resourcesFor(context, language).getString(it) }
        } else {
            when (value) {
                "سويزي" -> return "Swizy"
                "لويري" -> return "Lowery"
            }
        }
        if (language != "ar") return value
        return when {
            value.startsWith("Turn right ") -> "استدر يمينًا " + value.removePrefix("Turn right ")
            value.startsWith("Turn left ") -> "استدر يسارًا " + value.removePrefix("Turn left ")
            value.startsWith("Heading: ") -> value.replaceFirst("Heading:", "الاتجاه:")
                .replace("magnetic", "مغناطيسي").replace("Tilt:", "الميل:")
                .replace("Field:", "المجال:").replace("Good", "جيد")
                .replace("Medium", "متوسط").replace("Low", "ضعيف").replace("Unreliable", "غير موثوق")
            value.startsWith("Your location: ") -> value.replaceFirst("Your location:", "موقعك:")
            value.startsWith("Qibla from true north: ") -> value.replaceFirst("Qibla from true north:", "اتجاه القبلة من الشمال الحقيقي:")
            value.startsWith("Magnetic interference suspected") -> "يُشتبه بوجود تداخل مغناطيسي. ابتعد عن الحاسوب والمعادن."
            value.startsWith("Backup failed: ") -> "فشل النسخ الاحتياطي: " + value.removePrefix("Backup failed: ")
            else -> value
        }
    }
}
