# Swizy

Swizy is an Android privacy utility with Lowery avatar masking, manual screen
regions, per-app layouts, a Sibha counter, Qibla compass, and cached prayer times.

## Lowery

Enable Swizy's accessibility service, then turn Lowery on in the app. Automatic
avatar masking currently supports WhatsApp, WhatsApp Business, LinkedIn,
Telegram variants, and Instagram. Detection depends on the accessibility
structure exposed by each app version, so some screens may still require a
manual Lowery region. Choose a simple privacy line, a dynamic circle, or **Do
nothing (manual only)** in Settings.

To create a manual region, open Lowery and summon the floating control. Choose
**Add hidden area**, then drag over the region to cover. Multiple regions can
be saved independently for each app profile and screen orientation. Profiles
can be added or edited from the floating control and managed in Settings.

The floating control can add, move, resize, hide/show, or remove regions. Drag
it to the bottom close target to dismiss the current control session.

## Other features

- Arabic and English interface
- Optional app lock using device biometrics or screen credentials
- Quick Settings tile for pausing/resuming protection
- Optional battery-saver scan interval and privacy indicator
- Mask color, opacity, line thickness, and circle size controls
- JSON layout export/import
- Sibha counter with optional sound and vibration reminders
- Qibla compass and prayer times with a cached schedule for offline viewing
- Optional headset long-press time announcement
- Local crash log; logs are not uploaded automatically

## Privacy and permissions

- Lowery's accessibility-based screen inspection, avatar detection, masks, and
  saved regions are processed on-device. Screen contents and accessibility
  trees are not uploaded.
- Prayer-time refreshes contact the Aladhan API over HTTPS. The request includes
  the requested date or month, calculation method, Asr school, and coordinates
  rounded to two decimal places (approximately 1 km). Exact saved coordinates
  remain on the device for local Qibla and travel calculations.
- Location is used for initial prayer-time setup, schedule refreshes, and the
  optional travel mode. The app requests approximate location only; it does not
  request background-location permission.
- The monthly prayer timetable and daily times are cached locally for offline
  viewing. A new month, location, or calculation-method change requires an
  internet refresh, but normal day-to-day use does not require a new GPS fix.
- Crash logs remain in the app's private storage and are not uploaded
  automatically.

## Build

The project uses Gradle 9.6, Android Gradle Plugin 9.4.1, Android SDK 36.1,
and JDK 17. Run the same checks used by CI:

```sh
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
./gradlew assembleRelease
```

The debug APK is unsigned and can be installed for testing. CI also builds an
unsigned release APK to verify the release variant. For a signed release APK
and Android App Bundle, configure the four GitHub Actions signing secrets
described in [RELEASING.md](RELEASING.md), then run the Android release
workflow or push a version tag such as `v1.7.0`.

The original artwork sources remain in the repository root. The app uses
pre-generated static drawable resources under
`app/src/main/res/drawable-nodpi/`; no image-processing build task is needed.
