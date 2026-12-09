"""Pure regression tests for the narrow emulator-launcher ANR recovery policy."""
import importlib.util
import unittest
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


if __name__ == "__main__":
    unittest.main()
