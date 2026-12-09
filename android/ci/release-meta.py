#!/usr/bin/env python3
"""Read the single version source; fail closed on ambiguous/non-stable metadata."""
import re
from pathlib import Path

gradle = Path("android/app/build.gradle.kts").read_text(encoding="utf-8")
versions = re.findall(r'^\s*versionName\s*=\s*"(\d+\.\d+\.\d+)"\s*$', gradle, re.M)
codes = re.findall(r'^\s*versionCode\s*=\s*(\d+)\s*$', gradle, re.M)
if len(versions) != 1 or len(codes) != 1 or int(codes[0]) <= 10008:
    raise SystemExit("Invalid or ambiguous stable version configuration")
version, code = versions[0], codes[0]
notes = f"android/RELEASE_NOTES_{version}.md"
if not Path(notes).is_file():
    raise SystemExit("Missing version-specific release notes")
print(f"VERSION={version}\nVERSION_CODE={code}\nRELEASE_NOTES={notes}")
