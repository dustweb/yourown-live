#!/usr/bin/env python3
"""Exercise a real fixed-signature RC08/RC09/1.0.3/1.2.0/1.3.2/1.3.3/1.3.6 -> current candidate upgrade on an emulator.

All old data is created through the old application's actual UI, offline.
The test never clears app data between the old and new APK installations.
"""
import importlib.util
import os
import re
import sys
import time
from pathlib import Path

spec = importlib.util.spec_from_file_location("ui_smoke", Path(__file__).with_name("ui-smoke.py"))
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)

ROOM = "987654321"
ALIAS = "UpgradeAlias"
GROUP = "UpgradeGroup"
HISTORY = "UpgradeHistorySmoke"
BASELINES = {"rc08": ("1.0.0-rc08", 10007), "rc09": ("1.0.0-rc09", 10008), "1.0.3": ("1.0.3", 10012), "1.2.0": ("1.2.0", 10015), "1.3.2": ("1.3.2", 10018), "1.3.3": ("1.3.3", 10019), "1.3.6": ("1.3.6", 10022)}


def editor(index):
    nodes = [n for n in ui.tree().iter("node")
             if n.get("package") == ui.PACKAGE
             and n.get("class") == "android.widget.EditText"
             and n.get("enabled") == "true"]
    if not 0 <= index < len(nodes):
        raise AssertionError(f"Missing editor {index}; found {len(nodes)}")
    return nodes[index]


def tap_editor(index):
    node = editor(index)
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not match:
        raise AssertionError(f"Invalid editor {index} bounds")
    x1, y1, x2, y2 = map(int, match.groups())
    if x2 <= x1 or y2 <= y1:
        raise AssertionError(f"Editor {index} has no visible bounds")
    ui.adb("shell", "input", "tap", str((x1 + x2)//2), str((y1 + y2)//2))
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        if editor(index).get("focused") == "true":
            return
        time.sleep(.25)
    raise AssertionError(f"Editor {index} did not receive focus")


def editor_matches(index, value):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        node = editor(index)
        if node.get("focused") == "true" and node.get("text") == value:
            return True
        time.sleep(.25)
    return False


def hide_ime_if_visible():
    state = ui.adb("shell", "dumpsys", "input_method", check=False)
    if re.search(r"\bmInputShown=true\b|\bmIsInputViewShown=true\b", state):
        ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")


def enter(index, text):
    # The exact intended EditText must contain the fixture, not a matching
    # label elsewhere on the screen. Recover only before saving the fixture.
    ui.enter_verified_fixture(text, lambda: tap_editor(index),
                              lambda: editor(index),
                              lambda value: editor_matches(index, value))
    hide_ime_if_visible()


def verify_favorite():
    ui.tab("收藏")
    ui.require_text("关注的直播间")
    ui.require_text("★ " + ALIAS)
    ui.require_text("B站 · " + ROOM + " · " + GROUP)


def verify_settings(theme):
    ui.tab("设置")
    ui.require_text("播放缓冲")
    ui.require_text("稳定")
    if theme is not None:
        ui.require_text("主题")
        ui.require_text(theme)


def seed_old(previous):
    ui.launch(cold=True)
    # Startup may restore a different tab; exercise the actual navigation.
    ui.tab("发现")
    ui.require_text("发现直播")
    if previous in ("1.0.3", "1.2.0", "1.3.2", "1.3.3", "1.3.6"):
        ui.enter_verified_search(HISTORY)
        ui.tap("搜索直播", "content-desc")
        ui.tap("清除搜索", "content-desc")
        ui.require_text(HISTORY)
    ui.tap("添加直播间", "content-desc")
    ui.require_text("粘贴")
    enter(0, ROOM)
    ui.tap("仅收藏")
    ui.require_text("关注的直播间")
    ui.require_text(ROOM)
    ui.tap("管理收藏", "content-desc")
    ui.require_text("管理收藏")
    enter(0, ALIAS)
    enter(1, GROUP)
    ui.tap("置顶")
    ui.tap("保存")
    ui.gone("保存")
    verify_favorite()
    ui.tab("设置")
    ui.tap("播放缓冲")
    ui.require_text("播放缓冲策略")
    ui.tap("稳定")
    ui.gone("播放缓冲策略")
    ui.require_text("稳定")
    if previous != "rc08":
        ui.theme("浅色")
    # Confirm old state has actually survived a fresh process before upgrading.
    ui.launch(cold=True)
    # Startup may restore a different tab; exercise the actual navigation.
    ui.tab("发现")
    ui.require_text("发现直播")
    verify_favorite()
    verify_settings("浅色" if previous != "rc08" else None)
    ui.log("PASS old persisted favorite, group, pin and settings")


def assert_version(version, code):
    details = ui.adb("shell", "dumpsys", "package", ui.PACKAGE)
    if not re.search(r"\bversionCode=" + str(code) + r"\b", details):
        raise AssertionError("Installed versionCode mismatch")
    if not re.search(r"\bversionName=" + re.escape(version) + r"\s*$", details, re.M):
        raise AssertionError("Installed versionName mismatch")


def main():
    previous = os.environ["PREVIOUS"]
    if previous not in BASELINES:
        raise ValueError("Unknown baseline")
    old_version, old_code = BASELINES[previous]
    old = Path("upgrade-old") / f"YourOwn-Live-Android-{old_version}.apk"
    version = os.environ["VERSION"]
    code = int(os.environ["VERSION_CODE"])
    new = Path("signed") / f"YourOwn-Live-Android-{version}.apk"
    ui.RESULTS.mkdir(exist_ok=True)
    ui.log("STEP install signed " + old_version)
    # A separate, clean emulator is used for each baseline. Never operate on a
    # user's phone or delete an existing installation on a physical device.
    output = ui.adb("install", str(old), timeout=90)
    if "Success" not in output:
        raise AssertionError("Old APK installation failed: " + output)
    assert_version(old_version, old_code)
    ui.adb("shell", "svc", "wifi", "disable")
    ui.adb("shell", "svc", "data", "disable")
    ui.adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    ui.adb("shell", "settings", "put", "system", "user_rotation", "0")
    ui.adb("shell", "wm", "user-rotation", "lock", "0", check=False)
    ui.adb("shell", "input", "keyevent", "82")
    ui.adb("shell", "wm", "dismiss-keyguard", check=False)
    ui.adb("logcat", "-c")
    seed_old(previous)
    ui.adb("shell", "am", "force-stop", ui.PACKAGE)
    ui.log("STEP same-certificate in-place APK upgrade; retain app data")
    output = ui.adb("install", "-r", str(new), timeout=90)
    if "Success" not in output:
        raise AssertionError("Upgrade installation failed: " + output)
    assert_version(version, code)
    ui.launch(cold=True)
    # Startup may restore a different tab; exercise the actual navigation.
    ui.tab("发现")
    ui.require_text("发现直播")
    if previous in ("1.0.3", "1.2.0", "1.3.2", "1.3.3", "1.3.6"):
        ui.require_text(HISTORY)
        ui.log("PASS retained stable version search history")
    verify_favorite()
    verify_settings("浅色" if previous != "rc08" else "深色")
    ui.log("PASS retained favorite, group, pin, buffer and appearance")
    ui.log("UPGRADE_SMOKE_OK " + previous)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        ui.log("UPGRADE_SMOKE_FAILED: " + repr(exc))
        try:
            ui.log("Final foreground: " + ui.foreground())
        except Exception:
            pass
        raise
