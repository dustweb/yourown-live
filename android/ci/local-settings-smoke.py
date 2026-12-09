#!/usr/bin/env python3
"""Actual R8 APK, offline, with dummy WebDAV credentials only."""
import importlib.util
import re
import time
from pathlib import Path

spec=importlib.util.spec_from_file_location("ui_smoke",Path(__file__).with_name("ui-smoke.py"))
ui=importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)

def bounds(node):
    match=re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",node.get("bounds",""))
    if not match:
        raise AssertionError("UI node has no bounds")
    x1,y1,x2,y2=map(int,match.groups())
    if x2<=x1 or y2<=y1:
        raise AssertionError("UI node is not visible")
    return x1,y1,x2,y2

def tap_node(node):
    x1,y1,x2,y2=bounds(node)
    ui.adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))

def scroll(root,down):
    nodes=[n for n in root.iter("node") if n.get("package")==ui.PACKAGE and n.get("class")=="android.widget.ScrollView" and n.get("scrollable")=="true"]
    if not nodes:
        raise AssertionError("Settings scroller not found")
    x1,y1,x2,y2=bounds(nodes[0])
    x=(x1+x2)//2
    top=y1+(y2-y1)//5
    bottom=y1+(y2-y1)*4//5
    start,end=(bottom,top) if down else (top,bottom)
    ui.adb("shell","input","swipe",str(x),str(start),str(x),str(end),"350")

def top():
    for _ in range(5):
        root=ui.tree()
        if ui.matching(root,"主题"):
            return
        scroll(root,False)
    ui.require_text("主题")

def row(title):
    # Locate the clickable parent of the actual settings label, so the
    # value and its title are checked in the same row, not in a toast.
    for down in (True,False,True):
        for _ in range(7):
            root=ui.tree()
            parents={child:parent for parent in root.iter() for child in parent}
            for n in ui.matching(root,title):
                p=n
                while p is not None:
                    if p.get("clickable")=="true":
                        return p
                    p=parents.get(p)
            scroll(root,down)
    raise AssertionError("Missing settings row: "+title)

def entry(title):
    tap_node(row(title))

def summary(title,predicate):
    end=time.monotonic()+45
    while time.monotonic()<end:
        values=[n.get("text","") for n in row(title).iter("node")]
        if title in values:
            values.remove(title)  # The row title is not evidence of its setting value.
        if any(predicate(v) for v in values):
            return
        time.sleep(.3)
    raise AssertionError("Unexpected settings summary: "+title)

def equal_summary(title,value):
    summary(title,lambda text:text==value)

def timer_active():
    summary("定时关闭",lambda text:re.fullmatch(r"定时 [1-9][0-9]*m",text) is not None)

def playback_settings():
    ui.tab("设置")
    top()
    entry("解码兼容模式")
    ui.tap("优先软件解码")
    equal_summary("解码兼容模式","优先软件解码")
    entry("画面比例")
    equal_summary("画面比例","铺满裁剪")
    entry("定时关闭")
    ui.tap("90 分钟")
    timer_active()
    top()
    ui.theme("浅色")
    timer_active()
    equal_summary("画面比例","铺满裁剪")
    entry("定时关闭")
    ui.tap("关闭")
    equal_summary("定时关闭","定时关闭")
    top()
    ui.theme("深色")
    ui.launch(cold=True)
    ui.tab("设置")
    equal_summary("解码兼容模式","优先软件解码")
    equal_summary("画面比例","铺满裁剪")
    entry("画面比例")
    equal_summary("画面比例","拉伸铺满")
    entry("画面比例")
    equal_summary("画面比例","适应画面")
    entry("解码兼容模式")
    ui.tap("默认硬解优先")
    equal_summary("解码兼容模式","默认硬解优先")
    entry("默认画质")
    ui.tap("省流优先")
    equal_summary("默认画质","省流优先")
    entry("移动网络保护")
    ui.tap("自动省流")
    equal_summary("移动网络保护","自动省流")
    ui.launch(cold=True)
    ui.tab("设置")
    equal_summary("默认画质","省流优先")
    equal_summary("移动网络保护","自动省流")
    entry("默认画质")
    ui.tap("最高画质")
    equal_summary("默认画质","最高画质")
    entry("移动网络保护")
    ui.tap("关闭")
    equal_summary("移动网络保护","关闭")
    ui.log("PASS localPlaybackSettingsAndTimer")

ADDRESS="https://example.invalid/dav/"
USER="SmokeLocalUser"

def config():
    # Save/clear completes on a worker; retry opening only if the sheet
    # reports a still-running local operation. Never invoke network sync.
    for _ in range(3):
        entry("WebDAV 同步")
        ui.tap("配置 HTTPS 目录")
        try:
            ui.await_node("WebDAV 配置",timeout=10)
            return
        except AssertionError:
            time.sleep(.5)
    raise AssertionError("Unable to open local WebDAV configuration")

def input_field(hint,value):
    ui.tap(hint,"content-desc")
    ui.adb("shell","input","text",value)

def dismiss_keyboard():
    state=ui.adb("shell","dumpsys","input_method",check=False)
    if re.search(r"\bmInputShown=true\b|\bmIsInputViewShown=true\b",state):
        ui.adb("shell","input","keyevent","KEYCODE_BACK")

def verify_saved():
    ui.require_text(ADDRESS)
    ui.require_text(USER)
    password=ui.await_node("应用密码","content-desc")
    if password.get("password")!="true":
        raise AssertionError("WebDAV password field is not masked")

def webdav_settings():
    config()
    input_field("HTTPS 目录地址",ADDRESS)
    input_field("用户名（可为空）",USER)
    input_field("应用密码","SyntheticSmokePassword")
    dismiss_keyboard()
    ui.tap("保存")
    ui.gone("WebDAV 配置")
    config()
    verify_saved()
    ui.tap("取消")
    ui.gone("WebDAV 配置")
    ui.launch(cold=True)
    ui.tab("设置")
    config()
    verify_saved()
    ui.tap("取消")
    ui.gone("WebDAV 配置")
    entry("WebDAV 同步")
    ui.tap("清除凭据")
    ui.require_text("清除 WebDAV 凭据？")
    ui.tap("清除")
    ui.gone("清除 WebDAV 凭据？")
    config()
    for value in (ADDRESS,USER):
        if ui.matching(ui.tree(),value):
            raise AssertionError("Local credential was not cleared")
    ui.tap("取消")
    ui.gone("WebDAV 配置")
    ui.log("PASS webdavKeystorePersistenceAndClear")

def checked_option(root, title):
    nodes=ui.matching(root,title)
    if not nodes:
        raise AssertionError("Missing checkbox "+title)
    parents={child:parent for parent in root.iter() for child in parent}
    for node in nodes:
        if node.get("checkable")=="true":
            return node.get("checked")=="true"
        parent=parents.get(node)
        if parent is not None:
            controls=[c for c in parent.iter("node") if c.get("checkable")=="true"]
            if len(controls)==1:
                return controls[0].get("checked")=="true"
    raise AssertionError("No checkable control for "+title)


def assert_checked(title,expected):
    end=time.monotonic()+25
    while time.monotonic()<end:
        if checked_option(ui.tree(),title)==expected:
            return
        time.sleep(.3)
    raise AssertionError("Unexpected checked state: "+title)


def find_geek():
    title="显示播放技术信息（极客浮层）"
    for down in (True,False,True):
        for _ in range(7):
            root=ui.tree()
            matches=ui.matching(root,title,"content-desc")
            if matches:
                return matches[0]
            scroll(root,down)
    raise AssertionError("Missing geek information switch")


def new_options():
    ui.tab("设置")
    title="显示播放技术信息（极客浮层）"
    if find_geek().get("checked")!="false":
        raise AssertionError("Geek overlay must default off")
    ui.tap(title,"content-desc")
    if find_geek().get("checked")!="true":
        raise AssertionError("Geek overlay setting did not enable")
    entry("开播提醒")
    quiet="夜间免打扰（23:00–08:00）"
    wifi="仅 Wi-Fi 检查（非计费网络）"
    assert_checked(quiet,False)
    assert_checked(wifi,False)
    ui.tap(quiet);ui.tap(wifi)
    assert_checked(quiet,True);assert_checked(wifi,True)
    ui.tap("保存")
    ui.gone(quiet)
    ui.launch(cold=True)
    ui.tab("设置")
    if find_geek().get("checked")!="true":
        raise AssertionError("Geek overlay preference not retained")
    entry("开播提醒")
    assert_checked(quiet,True);assert_checked(wifi,True)
    ui.tap(quiet);ui.tap(wifi)
    ui.tap("保存")
    ui.gone(quiet)
    find_geek()
    ui.tap(title,"content-desc")
    if find_geek().get("checked")!="false":
        raise AssertionError("Geek overlay setting did not disable")
    entry("播放诊断")
    ui.require_text("播放诊断（脱敏）")
    root=ui.tree()
    lines="\n".join(n.get("text","") for n in root.iter("node") if n.get("package")==ui.PACKAGE)
    for field in ("版本：","Android API：","默认画质：","最近错误："):
        if field not in lines:
            raise AssertionError("Missing diagnostic field "+field)
    for forbidden in ("http://","https://","Authorization","Cookie","Token","WebDAV"):
        if forbidden.lower() in lines.lower():
            raise AssertionError("Unexpected diagnostic field "+forbidden)
    ui.tap("复制")
    ui.gone("播放诊断（脱敏）")
    entry("复制排障诊断信息")
    ui.log("PASS reminderAndGeekPreferencesAndRedactedDiagnostics")


if __name__=="__main__":
    playback_settings()
    webdav_settings()
    new_options()
    ui.log("LOCAL_SETTINGS_SMOKE_OK")
