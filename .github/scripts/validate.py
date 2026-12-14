#!/usr/bin/env python3
"""Lightweight repo checks: plugin.xml parses, versions agree, required files exist."""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
errors = []


def read(rel):
    p = ROOT / rel
    if not p.is_file():
        errors.append(f"missing file: {rel}")
        return ""
    return p.read_text(encoding="utf-8")


# 1. plugin.xml must be well-formed and carry the expected id / version / since-build
xml_text = read("src/main/resources/META-INF/plugin.xml")
if xml_text:
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as e:
        errors.append(f"plugin.xml is not valid XML: {e}")
    else:
        def txt(tag):
            el = root.find(tag)
            return (el.text or "").strip() if el is not None else ""

        plugin_id = txt("id")
        version = txt("version")
        idea = root.find("idea-version")
        since = idea.get("since-build") if idea is not None else None

        if plugin_id != "com.moyu.zhihu.native.reader":
            errors.append(f"unexpected plugin id: {plugin_id!r}")
        if not re.fullmatch(r"\d+\.\d+\.\d+", version):
            errors.append(f"bad plugin version: {version!r}")
        if since != "231":
            errors.append(f"since-build should be 231 (IDE 2023.1), got {since!r}")
        print(f"plugin.xml: id={plugin_id} version={version} since-build={since}")

# 2. build.gradle.kts version must match plugin.xml
gradle = read("build.gradle.kts")
if gradle and xml_text:
    m = re.search(r'^version\s*=\s*"([^"]+)"', gradle, re.M)
    gv = m.group(1) if m else None
    mv = re.search(r"<version>([^<]+)</version>", xml_text)
    xv = mv.group(1).strip() if mv else None
    if gv != xv:
        errors.append(f"version mismatch: build.gradle.kts={gv!r} plugin.xml={xv!r}")
    else:
        print(f"versions agree: {gv}")

# 3. offline build script version must match too
script = read("build-offline.sh")
if script and xml_text:
    m = re.search(r'^VERSION="([^"]+)"', script, re.M)
    ov = m.group(1) if m else None
    mv = re.search(r"<version>([^<]+)</version>", xml_text)
    xv = mv.group(1).strip() if mv else None
    if ov != xv:
        errors.append(f"version mismatch: build-offline.sh={ov!r} plugin.xml={xv!r}")
    else:
        print(f"offline script version agrees: {ov}")

# 4. README must reference the tracked screenshot
readme = read("README.md")
if readme and "marketplace/01-main.png" not in readme:
    errors.append("README does not reference marketplace/01-main.png")
if not (ROOT / "marketplace/01-main.png").is_file():
    errors.append("missing screenshot: marketplace/01-main.png")
if readme and "marketplace/02-full-window.jpg" not in readme:
    errors.append("README does not reference marketplace/02-full-window.jpg")
if not (ROOT / "marketplace/02-full-window.jpg").is_file():
    errors.append("missing screenshot: marketplace/02-full-window.jpg")

if errors:
    print("\nFAILED:", file=sys.stderr)
    for e in errors:
        print(f"  - {e}", file=sys.stderr)
    sys.exit(1)
print("\nAll checks passed.")
