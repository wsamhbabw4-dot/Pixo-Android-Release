#!/usr/bin/env python3
"""Fail CI when Arabic and English Android string resources drift."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RESOURCE_ROOT = ROOT / "app" / "src" / "main" / "res"
FILES = {
    "Arabic (default)": RESOURCE_ROOT / "values" / "strings.xml",
    "English": RESOURCE_ROOT / "values-en" / "strings.xml",
}


def load_keys(label: str, path: Path) -> set[str]:
    if not path.is_file():
        raise SystemExit(f"{label} resource file is missing: {path}")
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise SystemExit(f"{label} XML is invalid: {error}") from error

    keys = [node.attrib["name"] for node in root.findall("string") if "name" in node.attrib]
    duplicates = sorted({key for key in keys if keys.count(key) > 1})
    if duplicates:
        raise SystemExit(f"{label} has duplicate string keys: {', '.join(duplicates)}")
    return set(keys)


def main() -> int:
    loaded = {label: load_keys(label, path) for label, path in FILES.items()}
    arabic = loaded["Arabic (default)"]
    english = loaded["English"]

    missing_english = sorted(arabic - english)
    missing_arabic = sorted(english - arabic)
    if missing_english or missing_arabic:
        if missing_english:
            print("Missing English translations:", ", ".join(missing_english), file=sys.stderr)
        if missing_arabic:
            print("Missing Arabic translations:", ", ".join(missing_arabic), file=sys.stderr)
        return 1

    locale_config = RESOURCE_ROOT / "xml" / "locales_config.xml"
    try:
        locale_root = ET.parse(locale_config).getroot()
    except (FileNotFoundError, ET.ParseError) as error:
        raise SystemExit(f"Locale configuration is missing or invalid: {error}") from error
    locales = {
        node.attrib.get("{http://schemas.android.com/apk/res/android}name")
        for node in locale_root.findall("locale")
    }
    if not {"ar", "en"}.issubset(locales):
        raise SystemExit("Locale configuration must declare both 'ar' and 'en'.")

    print(f"Locale resources are valid: {len(arabic)} matching Arabic/English string keys.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
