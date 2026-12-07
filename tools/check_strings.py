#!/usr/bin/env python3
"""Verify localized resources and statically translated UI phrases."""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(__file__).resolve().parents[1]
source_root = root / "app/src/main/java/com/abo/avatarblackout"
ui_text_path = source_root / "UiText.kt"
ui_text = ui_text_path.read_text(encoding="utf-8")

mapping = re.findall(
    r'^\s*"((?:\\.|[^"\\])*)"\s+to R[.]string[.](ui_text_[0-9]+)',
    ui_text,
    re.MULTILINE,
)
phrases = [phrase for phrase, _ in mapping]
duplicates = sorted({phrase for phrase in phrases if phrases.count(phrase) > 1})
if duplicates:
    raise SystemExit(f"Duplicate UiText phrase mappings: {duplicates}")
required = {resource for _, resource in mapping}
phrase_set = set(phrases)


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

# Every static phrase passed through translate() must have a resource mapping.
# The two interpolated diagnostics are translated by explicit prefix rules in UiText.
dynamic_prefixes = ("Backup failed: ", "Heading: ")
special_names = {"Swizy", "swizy", "سويزي", "لويري"}
call_pattern = re.compile(
    r'\b(?:translate|UiText[.]translate)\s*\(\s*"((?:\\.|[^"\\])*)"'
)
unmapped = []
for source in source_root.rglob("*.kt"):
    if source == ui_text_path:
        continue
    text = source.read_text(encoding="utf-8")
    for match in call_pattern.finditer(text):
        phrase = match.group(1)
        after_literal = text[match.end():].lstrip()
        # Multiline literal concatenation is a single phrase, mapped as a whole.
        if after_literal.startswith("+"):
            continue
        if phrase not in phrase_set and phrase not in special_names and not phrase.startswith(dynamic_prefixes):
            unmapped.append(f"{source.relative_to(root)}: {phrase}")

if unmapped:
    raise SystemExit("Unmapped translated UI phrases:\n" + "\n".join(unmapped))

print(f"Verified {len(required)} localized UI phrases in English and Arabic.")
