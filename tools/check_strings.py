#!/usr/bin/env python3
"""Verify that every UiText resource ID exists in both Android locales."""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(__file__).resolve().parents[1]
ui_text = (root / "app/src/main/java/com/abo/avatarblackout/UiText.kt").read_text(encoding="utf-8")
required = set(re.findall(r"R[.]string[.](ui_text_[0-9]+)", ui_text))

def names(path):
    document = ET.parse(path).getroot()
    items = [item.attrib["name"] for item in document.findall("string")]
    duplicates = sorted({name for name in items if items.count(name) > 1})
    if duplicates:
        raise SystemExit(f"Duplicate string names in {path}: {duplicates}")
    return set(items)

english = names(root / "app/src/main/res/values/strings.xml")
arabic = names(root / "app/src/main/res/values-ar/strings.xml")
for locale, available in (("English", english), ("Arabic", arabic)):
    missing = sorted(required - available)
    if missing:
        raise SystemExit(f"{locale} resources missing: {missing}")
english_ui = {name for name in english if name.startswith("ui_text_")}
arabic_ui = {name for name in arabic if name.startswith("ui_text_")}
if english_ui != arabic_ui:
    raise SystemExit("English and Arabic UI string keys do not match")
print(f"Verified {len(required)} localized UI string keys in English and Arabic.")
