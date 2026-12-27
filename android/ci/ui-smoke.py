#!/usr/bin/env python3
"""Offline black-box Android UI acceptance checks for either actual APK.

Run outside the target process, after the independent reflection test exits.
No app debug build, accessibility injection library or release-key access.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.dustweb.yourownlive"
COMPONENT = PACKAGE + "/.MainActivity"
DUMP = "/sdcard/yourownlive-smoke-window.xml"
RESULTS = Path("smoke-results")
TIMEOUT = 45


def log(message):
    print(message, flush=True)


def adb(*args, timeout=25, check=True):
    result = subprocess.run(
        ["adb", *args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, encoding="utf-8", errors="replace", timeout=timeout
    )
    if check and result.returncode:
        raise RuntimeError(f"adb {' '.join(args)} returned {result.returncode}:\n{result.stdout}")
    return result.stdout


def foreground():
    output = adb("shell", "dumpsys", "activity", "activities")
    matches = [line.strip() for line in output.splitlines()
               if "topResumedActivity" in line or "mResumedActivity" in line]
    return "\n".join(matches)


def dump_tree():
    # Clear the previous dump first so a failed dump cannot produce a
    # stale positive result. Keep the last real hierarchy for diagnostics.
    adb("shell", "rm", "-f", DUMP)
    result = adb("shell", "uiautomator", "dump", DUMP, timeout=15, check=False)
    if "ERROR" in result.upper() or "dumped to" not in result.lower():
        raise RuntimeError("UI hierarchy unavailable: " + result.strip())
    xml = adb("exec-out", "cat", DUMP, timeout=10)
    (RESULTS / "last-window.xml").write_text(xml, encoding="utf-8")
    return ET.fromstring(xml)



# Only this exact, evidenced *foreign system process* ANR can be recovered.
# Do not dismiss our app's ANR/crash, permission dialogs or arbitrary errors.
LAUNCHER_ANR_TITLE = "Pixel Launcher isn't responding"
MAX_LAUNCHER_ANR_RECOVERIES = 2
launcher_anr_recoveries = 0


def launcher_anr_close(root):
    android_nodes = [n for n in root.iter("node") if n.get("package") == "android"]
    buttons = [n for n in android_nodes if n.get("resource-id") in
               ("android:id/aerr_close", "android:id/aerr_wait", "android:id/aerr_restart")]
    if not buttons:
        return None
    titles = [n.get("text", "") for n in android_nodes if
              n.get("resource-id") == "android:id/alertTitle"]
    if titles != [LAUNCHER_ANR_TITLE]:
        raise AssertionError("Unexpected Android crash/ANR dialog: " + repr(titles))
    close = [n for n in buttons if n.get("resource-id") == "android:id/aerr_close"
             and n.get("enabled") == "true" and n.get("clickable") == "true"]
    if len(close) != 1:
        raise AssertionError("Pixel Launcher ANR has no unambiguous Close app action")
    return close[0]


def recover_launcher_anr(root, button):
    global launcher_anr_recoveries
    if launcher_anr_recoveries >= MAX_LAUNCHER_ANR_RECOVERIES:
        raise AssertionError("Pixel Launcher ANR exceeded bounded recovery limit")
    launcher_anr_recoveries += 1
    evidence = RESULTS / ("launcher-anr-" + str(launcher_anr_recoveries))
    evidence.with_suffix(".xml").write_text(ET.tostring(root, encoding="unicode"), encoding="utf-8")
    with evidence.with_suffix(".png").open("wb") as image:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=image,
                       stderr=subprocess.DEVNULL, timeout=10, check=False)
    before = foreground()
    log("RECOVER external Pixel Launcher ANR #" + str(launcher_anr_recoveries) +
        "; foreground=" + before)
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", button.get("bounds", ""))
    if not match:
        raise AssertionError("Missing launcher ANR close bounds")
    x1, y1, x2, y2 = map(int, match.groups())
    if x2 <= x1 or y2 <= y1:
        raise AssertionError("Invalid launcher ANR close bounds")
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    deadline = time.monotonic() + 20
    relaunched = False
    while time.monotonic() < deadline:
        time.sleep(.5)
        try:
            current = dump_tree()
        except (RuntimeError, ET.ParseError, subprocess.TimeoutExpired):
            continue
        if launcher_anr_close(current) is not None:
            continue  # Never repeatedly click the same blocked dialog.
        if PACKAGE + "/" not in foreground() and not relaunched:
            # Resume the same app/task without force-stop or clearing data.
            launch(cold=False)
            relaunched = True
            continue
        if any(n.get("package") == PACKAGE for n in current.iter("node")):
            log("PASS external launcher dialog dismissed; real app UI recovered")
            return current
    raise AssertionError("External launcher dialog recovery did not restore target UI")


def tree():
    root = dump_tree()
    close = launcher_anr_close(root)
    return recover_launcher_anr(root, close) if close is not None else root


def matching(root, value, attribute="text"):
    return [node for node in root.iter("node")
            if node.get("package") == PACKAGE and node.get(attribute) == value]


def await_node(value, attribute="text", timeout=TIMEOUT):
    end = time.monotonic() + timeout
    last_error = ""
    while time.monotonic() < end:
        try:
            nodes = matching(tree(), value, attribute)
            if nodes:
                return nodes[0]
        except (RuntimeError, ET.ParseError, subprocess.TimeoutExpired) as exc:
            last_error = str(exc)
        time.sleep(.25)
    raise AssertionError(f"Missing UI: {attribute}={value!r}; {last_error}; foreground={foreground()}")


def require_text(value):
    await_node(value)


def gone(value):
    end = time.monotonic() + TIMEOUT
    while time.monotonic() < end:
        try:
            if not matching(tree(), value):
                return
        except (RuntimeError, ET.ParseError, subprocess.TimeoutExpired):
            pass  # An unavailable hierarchy is not evidence of disappearance.
        time.sleep(.25)
    raise AssertionError(f"UI did not disappear: {value!r}; foreground={foreground()}")


def tap(value, attribute="text"):
    node = await_node(value, attribute)
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not match:
        raise AssertionError("Missing tap bounds for " + value)
    x1, y1, x2, y2 = map(int, match.groups())
    if x2 <= x1 or y2 <= y1:
        raise AssertionError("Empty tap bounds for " + value)
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def search_editor():
    nodes = matching(tree(), "直播搜索关键词", "content-desc")
    editors = [n for n in nodes if n.get("class") == "android.widget.EditText"]
    if len(editors) != 1:
        raise AssertionError("Expected exactly one discovery search editor")
    return editors[0]


def focus_search_editor():
    tap("直播搜索关键词", "content-desc")
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        if search_editor().get("focused") == "true":
            return
        time.sleep(.25)
    raise AssertionError("Discovery search editor did not receive focus")


def search_input_matches(value, timeout=6):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if search_editor().get("text", "") == value:
            return True
        time.sleep(.25)
    return False


def enter_verified_fixture(value, focus, editor, matches):
    """Inject only synthetic ASCII fixtures through the real UI.
    The sole recovery is a bounded input retry before submitting any data.
    No application assertion or persistence check is retried or bypassed.
    """
    if not re.fullmatch(r"[A-Za-z0-9:/._-]{1,160}", value):
        raise ValueError("Unsupported synthetic test fixture")
    focus()
    adb("shell", "input", "text", value)
    if matches(value):
        return
    observed = editor().get("text", "")
    log("RECOVER synthetic editor input mismatch: " + repr(observed))
    focus()
    adb("shell", "input", "keycombination", "113", "29")  # Ctrl+A
    adb("shell", "input", "keyevent", "KEYCODE_DEL")
    for char in value:
        adb("shell", "input", "text", char)
        time.sleep(.045)
    if not matches(value):
        raise AssertionError("ADB editor input remains incorrect after bounded retry")
    log("PASS exact synthetic fixture restored")


def enter_verified_search(value):
    enter_verified_fixture(value, focus_search_editor, search_editor, search_input_matches)


def tab(value):
    tap(value, "content-desc")


def launch(cold=False):
    if cold:
        adb("shell", "am", "force-stop", PACKAGE)
    response = adb(
        "shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000",
        "-n", COMPONENT, timeout=45
    )
    log("Activity launch:\n" + response.strip())
    if re.search(r"(?im)^\s*(Error:|Exception|Permission Denial|Status:\s*(?!ok\b)\w+)", response):
        raise AssertionError("Activity launch rejected")
    if "Status: ok" not in response:
        raise AssertionError("Activity launch did not report success: " + response)


def theme(label):
    tap("主题")
    require_text("应用主题")
    tap(label)
    gone("应用主题")
    require_text("主题")
    require_text(label)  # Settings displays persisted selected theme.
    log("PASS theme: " + label)


def background():
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    end = time.monotonic() + 15
    while time.monotonic() < end:
        state = foreground()
        if state and PACKAGE + "/" not in state:
            log("Background state: " + state)
            return
        time.sleep(.25)
    raise AssertionError("Home did not background target: " + foreground())


def search_smoke():
    """No live endpoints are needed for direct-link and local-history checks."""
    tab("发现")
    require_text("发现直播")
    enter_verified_search("HistorySmoke")
    tap("搜索直播", "content-desc")
    tap("清除搜索", "content-desc")
    require_text("HistorySmoke")
    tap("HistorySmoke")
    if not search_input_matches("HistorySmoke"):
        raise AssertionError("History chip did not populate the search editor")
    tap("清除搜索", "content-desc")
    enter_verified_search("987654321")
    tap("搜索直播", "content-desc")
    for platform in ("B站", "抖音", "斗鱼", "虎牙"):
        await_node("直达 " + platform, "content-desc")
    tap("仅看开播，已关闭", "content-desc")
    await_node("仅看开播，已开启", "content-desc")
    tap("仅看开播，已开启", "content-desc")
    await_node("仅看开播，已关闭", "content-desc")
    tap("清除搜索", "content-desc")
    log("PASS numericDirectAndLocalLiveFilter")
    enter_verified_search("https://live.bilibili.com/h5/987654321")
    tap("搜索直播", "content-desc")
    require_text("直达直播间")
    require_text("B站 · 987654321")
    tap("清除搜索", "content-desc")
    require_text("HistorySmoke")
    launch(cold=True)
    tab("发现")
    require_text("HistorySmoke")
    tap("清空")
    gone("HistorySmoke")
    log("PASS discoveryDirectRoomAndHistory")



def node_bounds(node):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not match:
        raise AssertionError("Missing view bounds: " + repr(node.attrib))
    return tuple(map(int, match.groups()))


def tap_dual_picture(role, status):
    role_node = await_node(role)
    status_node = await_node(status)
    left, _, right, top = node_bounds(role_node)
    _, bottom, _, _ = node_bounds(status_node)
    if right <= left or bottom <= top + 20:
        raise AssertionError("No tappable video between the role and status")
    # Upper third of picture, outside any bottom playback controls.
    adb("shell", "input", "tap", str((left + right) // 2), str(top + (bottom - top) // 3))


def dual_wide_promotion_smoke():
    """Exercise the real tap and original controls without resolving a live room."""
    density = adb("shell", "wm", "density")
    override = re.search(r"Override density:\s*(\d+)", density)
    primary = lambda n: f"主屏 · 第 {n} 路"
    secondary = lambda n: f"副屏 · 第 {n} 路 · 点击切为主屏"
    status = lambda n: f"第 {n} 路 · 点击放大"
    try:
        # The Pixel 6 profile is >1080 px wide; 200 dpi enables the 720 dp UI.
        adb("shell", "wm", "density", "200")
        tab("播放")
        tap("更多")
        tap("双屏")
        require_text("双屏观看")
        require_text("全部暂停")
        tap("看播组合")
        require_text("保存当前组合")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        require_text("双屏观看")
        require_text(primary(1))
        require_text(secondary(2))
        tap("静音")
        if len(matching(tree(), "发声")) != 2:
            raise AssertionError("Both panes should start this check muted")
        tap_dual_picture(primary(1), status(1))
        require_text(primary(1))
        tap_dual_picture(secondary(2), status(2))
        require_text(primary(2))
        require_text(secondary(1))
        view = tree()
        main_x = node_bounds(matching(view, primary(2))[0])[0]
        sub_x = node_bounds(matching(view, secondary(1))[0])[0]
        if main_x >= sub_x or len(matching(view, "发声")) != 2:
            raise AssertionError("Panes did not reorder, or mute ownership changed")
        tap("交换主副屏")
        require_text(primary(1))
        tap("放大")
        require_text("恢复双屏")
        gone(secondary(2))
        tap("恢复双屏")
        require_text(secondary(2))
        if len(matching(tree(), "发声")) != 2:
            raise AssertionError("Muted panes should stay muted after focus restoration")
        tap("‹ 返回")
        require_text("更多")
        log("PASS wideDualPanePromotionAndMute")
    finally:
        adb("shell", "wm", "density", override.group(1) if override else "reset")


def main():
    RESULTS.mkdir(exist_ok=True)
    adb("shell", "input", "keyevent", "82")
    adb("shell", "wm", "dismiss-keyguard", check=False)
    # Fresh test installation only. Reflection checks have finished, so
    # no Instrumentation is active during the real launcher/task test.
    result = adb("shell", "pm", "clear", PACKAGE)
    if "Success" not in result:
        raise AssertionError("Failed to initialize isolated test app: " + result)
    log("STEP cold launch")
    launch(cold=True)
    require_text("发现直播")
    require_text("全部热门")
    log("STEP discovery direct room and history")
    search_smoke()
    log("STEP favorites and player")
    tab("收藏")
    require_text("关注的直播间")
    tab("播放")
    require_text("想看哪一场直播？")
    log("STEP room-entry dialog")
    tap("添加直播间", "content-desc")
    require_text("粘贴")
    tap("关闭", "content-desc")
    gone("粘贴")
    log("STEP wide dual-pane promotion")
    dual_wide_promotion_smoke()
    log("STEP settings and themes")
    tab("设置")
    require_text("主题")
    theme("浅色")
    theme("跟随系统")
    theme("深色")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    require_text("发现直播")
    tab("收藏")
    require_text("关注的直播间")
    log("STEP background and foreground")
    background()
    launch()
    require_text("关注的直播间")
    log("STEP cold restart and persisted theme")
    launch(cold=True)
    require_text("发现直播")
    tab("设置")
    require_text("主题")
    require_text("深色")
    log("PASS navigationThemeAndLifecycle")
    log("PLATFORM_UI_OK")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        log("PLATFORM_UI_FAILED: " + repr(exc))
        try:
            log("Final foreground: " + foreground())
        except Exception:
            pass
        raise
