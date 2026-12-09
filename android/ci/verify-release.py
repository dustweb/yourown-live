#!/usr/bin/env python3
"""Verify the actual fixed-signature upgrade/release APK and checksum."""
import hashlib
import os
import re
import subprocess
import sys
from pathlib import Path

CERT = "fc29287b5025dbd7479b4eb6e8e8a7b659e5dced8451f78b05dfa3509834524d"
PACKAGE = "io.github.dustweb.yourownlive"


def verify(directory, version, code):
    directory = Path(directory)
    name = f"YourOwn-Live-Android-{version}.apk"
    apk = directory / name
    checksum = (directory / "SHA256SUMS.txt").read_text(encoding="utf-8").strip()
    match = re.fullmatch(r"([a-fA-F0-9]{64})[ \t]+\*?" + re.escape(name), checksum)
    if not match:
        raise AssertionError("Checksum manifest must name exactly the expected APK")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if digest != match.group(1).lower():
        raise AssertionError("APK checksum mismatch")
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    signed = subprocess.check_output([str(tools / "apksigner"), "verify", "--print-certs", str(apk)], text=True)
    certs = re.findall(r"certificate SHA-256 digest:\s*([a-fA-F0-9:]+)", signed)
    if [c.replace(":", "").lower() for c in certs] != [CERT]:
        raise AssertionError("Unexpected signing identity")
    badging = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(apk)], text=True)
    first = badging.splitlines()[0]
    fields = dict(re.findall(r"(\w+)='([^']*)'", first))
    if fields.get("name") != PACKAGE or fields.get("versionCode") != str(code) or fields.get("versionName") != version:
        raise AssertionError("Unexpected APK identity/version: " + first)
    print(f"Verified {name}: {apk.stat().st_size} bytes, versionCode={code}, SHA-256={digest}")
    return apk


if __name__ == "__main__":
    verify(*sys.argv[1:])
