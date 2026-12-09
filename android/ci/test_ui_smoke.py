"""Pure regression tests for the narrow emulator-launcher ANR recovery policy."""
import importlib.util
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
from pathlib import Path

spec = importlib.util.spec_from_file_location("ui_smoke", Path(__file__).with_name("ui-smoke.py"))
ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ui)


def dialog(title, package="android", enabled="true", clickable="true"):
    root = ET.Element("hierarchy")
    ET.SubElement(root, "node", {"package": package, "resource-id": "android:id/alertTitle", "text": title})
    ET.SubElement(root, "node", {"package": package, "resource-id": "android:id/aerr_close",
                                "text": "Close app", "enabled": enabled, "clickable": clickable,
                                "bounds": "[70,1170][1010,1296]"})
    return root


class LauncherAnrPolicyTest(unittest.TestCase):
    def test_known_foreign_launcher_dialog_only(self):
        node = ui.launcher_anr_close(dialog("Pixel Launcher isn't responding"))
        self.assertEqual(node.get("resource-id"), "android:id/aerr_close")

    def test_target_anr_and_other_crashes_are_fatal(self):
        for title in ("YourOwn Live isn't responding", "YourOwn Live keeps stopping",
                      "System UI isn't responding", "Pixel Launcher keeps stopping"):
            with self.subTest(title=title):
                with self.assertRaises(AssertionError):
                    ui.launcher_anr_close(dialog(title))

    def test_app_cannot_spoof_android_system_dialog(self):
        self.assertIsNone(ui.launcher_anr_close(dialog("Pixel Launcher isn't responding", ui.PACKAGE)))

    def test_normal_tree_is_unchanged(self):
        root = ET.Element("hierarchy")
        ET.SubElement(root, "node", {"package": ui.PACKAGE, "text": "发现直播"})
        self.assertIsNone(ui.launcher_anr_close(root))

    def test_missing_or_disabled_close_is_fatal(self):
        with self.assertRaises(AssertionError):
            ui.launcher_anr_close(dialog("Pixel Launcher isn't responding", enabled="false"))
        with self.assertRaises(AssertionError):
            ui.launcher_anr_close(dialog("Pixel Launcher isn't responding", clickable="false"))


class VerifiedSearchInputTest(unittest.TestCase):
    URL = "https://live.bilibili.com/h5/987654321"

    def test_correct_input_needs_no_retry(self):
        with patch.object(ui, "focus_search_editor"), patch.object(ui, "adb") as adb, \
             patch.object(ui, "search_input_matches", return_value=True):
            ui.enter_verified_search(self.URL)
            adb.assert_called_once_with("shell", "input", "text", self.URL)

    def test_transposed_letters_retry_input_not_search(self):
        editor = ET.Element("node", {"text": "hptts://live.bilibili.com/h5/987654321"})
        with patch.object(ui, "focus_search_editor") as focus, patch.object(ui, "adb") as adb, \
             patch.object(ui, "search_editor", return_value=editor), \
             patch.object(ui, "search_input_matches", side_effect=[False, True]), \
             patch.object(ui.time, "sleep"), patch.object(ui, "log"):
            ui.enter_verified_search(self.URL)
            self.assertEqual(focus.call_count, 2)
            adb.assert_any_call("shell", "input", "keycombination", "113", "29")
            adb.assert_any_call("shell", "input", "keyevent", "KEYCODE_DEL")
            chars = [c.args[-1] for c in adb.call_args_list
                     if c.args[:3] == ("shell", "input", "text")][1:]
            self.assertEqual("".join(chars), self.URL)
            self.assertEqual(adb.call_count, 3 + len(self.URL))

    def test_second_bad_input_fails_closed(self):
        with patch.object(ui, "focus_search_editor"), patch.object(ui, "adb"), \
             patch.object(ui, "search_editor", return_value=ET.Element("node")), \
             patch.object(ui, "search_input_matches", side_effect=[False, False]), \
             patch.object(ui.time, "sleep"), patch.object(ui, "log"):
            with self.assertRaisesRegex(AssertionError, "bounded retry"):
                ui.enter_verified_search(self.URL)


if __name__ == "__main__":
    unittest.main()
