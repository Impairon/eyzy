# Diagnostic fixture tools

These scripts keep raw accessibility dumps out of Git and turn them into safe structure-only test data.

## Install the local commit hook

Run once in your clone:

```bash
git config core.hooksPath .githooks
```

The hook blocks raw UI XML and diagnostic export folders and validates staged JSON fixtures.

## Scrub a UIAutomator dump

Keep the raw file outside the repository, then run:

```bash
python3 tools/scrub_xml.py /path/to/window.xml /tmp/window-structure.json
```

The scrubber discards text, content descriptions and other free-form attributes, redacts identifiers that do not look like Android resource IDs, skips password subtrees, and collapses repeated sibling rows. Review the output before adding it as a fixture. Add the device density, pixel dimensions and SDK metadata when known.

## Validate fixtures

```bash
python3 tools/check_fixtures.py app/src/test/resources/fixtures
```

CI runs the scrubber unit tests and this fixture check before Gradle. The headset time speaker is isolated in `HeadsetTimeAnnouncer.kt` so its key handling and TTS lifecycle can be reviewed independently. Never commit the original XML or unreviewed diagnostic JSON. CI also runs a synthetic privacy regression test against the scrubber.
