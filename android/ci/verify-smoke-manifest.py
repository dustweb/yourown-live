#!/usr/bin/env python3
"""Validate the compiled instrumentation declaration from aapt dump xmltree.

Android accepts relative, simple and fully qualified component class names.
Normalize them before comparing; require name and targetPackage on the SAME
instrumentation node. Never treat a substring match as a valid target.
"""
import re
import sys
from pathlib import Path

PACKAGE = "io.github.dustweb.yourownlive.smoke"
RUNNER = PACKAGE + ".PlatformSmokeRunner"
TARGET = "io.github.dustweb.yourownlive"


def validate(text):
    nodes = []
    current = None
    indent = -1
    for line in text.splitlines():
        element = re.match(r"^(\s*)E:\s+(\S+)", line)
        if element:
            depth = len(element.group(1))
            if current is not None and depth <= indent:
                current = None
            if element.group(2) == "instrumentation":
                current = {}
                nodes.append(current)
                indent = depth
            continue
        if current is None:
            continue
        attribute = re.match(
            r'^\s*A:\s+(?:android:)?(name|targetPackage)(?:\([^)]*\))?\s*=\s*"([^"]*)"',
            line,
        )
        if attribute:
            current[attribute.group(1)] = attribute.group(2)
    if len(nodes) != 1:
        raise ValueError("Expected exactly one instrumentation node, found " + str(len(nodes)))
    name = nodes[0].get("name", "")
    if name.startswith("."):
        name = PACKAGE + name
    elif name and "." not in name:
        name = PACKAGE + "." + name
    target = nodes[0].get("targetPackage", "")
    if name != RUNNER or target != TARGET:
        raise ValueError("Unexpected instrumentation name=%r target=%r" % (name, target))
    return name, target


def self_test():
    def fixture(name, target=TARGET):
        return (
            'E: manifest (line=1)\n'
            '  E: application (line=2)\n'
            '  E: instrumentation (line=3)\n'
            '    A: android:name(0x01010003)="%s" (Raw: "%s")\n'
            '    A: android:targetPackage(0x01010021)="%s" (Raw: "%s")\n'
        ) % (name, name, target, target)
    for name in (".PlatformSmokeRunner", "PlatformSmokeRunner", RUNNER):
        assert validate(fixture(name)) == (RUNNER, TARGET)
    for invalid in (
        fixture(".WrongRunner"),
        fixture(RUNNER, TARGET + ".wrong"),
        fixture(RUNNER, ""),
        fixture(RUNNER) + fixture(RUNNER),
        fixture(RUNNER).replace("E: instrumentation", "E: activity"),
    ):
        try:
            validate(invalid)
        except ValueError:
            pass
        else:
            raise AssertionError("Invalid instrumentation accepted")
    print("PASS: relative/simple/qualified names and rejection cases")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        self_test()
    else:
        try:
            runner, target = validate(Path(sys.argv[1]).read_text())
        except (ValueError, OSError) as exc:
            raise SystemExit("Invalid compiled smoke manifest: " + str(exc))
        print("Verified instrumentation: " + runner + " -> " + target)
