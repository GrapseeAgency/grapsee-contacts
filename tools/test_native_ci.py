"""Synthetic tests of the CI gates, not of either mobile application."""
import re
import tempfile
import xml.etree.ElementTree as ET
import unittest
from pathlib import Path
from native_ci import REQUIRED_JVM, iphone, junit, xcresult


def device(kind, suffix, available=True):
    return {"deviceTypeIdentifier": "com.apple.CoreSimulator.SimDeviceType." + kind,
            "isAvailable": available, "udid": "10000000-0000-4000-8000-" + suffix.zfill(12)}


class TestGates(unittest.TestCase):
    def test_choose_available_compatible_iphone(self):
        p = {"devices": {
            "com.apple.CoreSimulator.SimRuntime.iOS-16-1": [device("iPhone-SE", "1")],
            "com.apple.CoreSimulator.SimRuntime.iOS-18-1": [device("iPhone-16", "2"), device("iPhone-16-Pro", "3", False)],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-0": [device("iPad-Air", "4")],
            "com.apple.CoreSimulator.SimRuntime.watchOS-26-0": [device("iPhone-fake", "5")],
        }}
        self.assertEqual(iphone(p), device("iPhone-16", "2")["udid"])

    def test_preserves_simulator_uuid_case_for_xcode(self):
        expected = "CECEBABE-0001-4002-8003-ABCD00000004"
        for identifier in (expected, expected.lower()):
            d = {**device("iPhone-17", "9"), "udid": identifier}
            self.assertEqual(iphone({"devices": {"com.apple.CoreSimulator.SimRuntime.iOS-26-2": [d]}}),
                             identifier)

    def test_no_old_ipad_or_unavailable_fallback(self):
        for version, d in [("iOS-15-9", device("iPhone-13", "1")),
                           ("iOS-26-0", device("iPad-Air", "2")),
                           ("iOS-26-0", device("iPhone-16", "3", False))]:
            with self.assertRaises(ValueError):
                iphone({"devices": {"com.apple.CoreSimulator.SimRuntime." + version: [d]}})

    def verify_jvm(self, rows, attrs=None):
        with tempfile.TemporaryDirectory() as directory:
            suite = ET.Element("testsuite", attrs or {})
            for cls, method, status in rows:
                case = ET.SubElement(suite, "testcase", classname=cls, name=method)
                if status:
                    ET.SubElement(case, status)
            ET.ElementTree(suite).write(Path(directory) / "TEST-synthetic.xml")
            return junit(directory)

    def baseline_rows(self):
        return [(cls, name, None) for cls, name in sorted(REQUIRED_JVM)]

    def test_baseline_matches_all_original_methods(self):
        root = Path(__file__).resolve().parents[1] / "android/app/src/test/java/com/grapsee/contacts"
        current = {("com.grapsee.contacts." + f.stem, name)
                   for f in root.glob("*Test.kt")
                   for name in re.findall(r"@Test\s+fun (\w+)\(", f.read_text())}
        self.assertEqual(len(REQUIRED_JVM), 16)
        self.assertTrue(REQUIRED_JVM <= current)

    def test_full_baseline_and_additional_passes(self):
        rows = self.baseline_rows()
        self.assertIn("16 JVM test cases passed", self.verify_jvm(rows))
        self.assertIn("17 JVM test cases passed", self.verify_jvm(rows + [("example.New", "another", None)]))

    def test_each_missing_case_fails_even_with_compensating_extra(self):
        rows = self.baseline_rows()
        for n in range(len(rows)):
            with self.subTest(n=n), self.assertRaisesRegex(ValueError, "Missing required"):
                self.verify_jvm(rows[:n] + rows[n+1:] + [("example.New", "replacement", None)])

    def test_duplicates_and_unnamed_not_counted(self):
        rows = self.baseline_rows()
        for extra in [rows[0], ("x", "", None), ("", "x", None)]:
            with self.assertRaises(ValueError):
                self.verify_jvm(rows + [extra])

    def test_each_kind_of_nonpass_is_rejected(self):
        rows = self.baseline_rows()
        for tag in ["skipped", "error", "failure"]:
            with self.assertRaises(ValueError):
                self.verify_jvm(rows[:-1] + [(*rows[-1][:2], tag)])
            with self.assertRaises(ValueError):
                self.verify_jvm(rows + [("example.New", "another", tag)])

    def test_missing_report_and_inconsistent_summary_fail(self):
        with tempfile.TemporaryDirectory() as directory, self.assertRaises(ValueError):
            junit(directory)
        for summary in [{"tests": "22"}, {"skipped": "1"}, {"errors": "1"}, {"failures": "1"}]:
            with self.assertRaises(ValueError):
                self.verify_jvm(self.baseline_rows(), summary)

    def test_ui_zero_skip_or_failure_never_passes(self):
        ok = {"result": "Passed", "passedTests": 1, "failedTests": 0, "skippedTests": 0}
        self.assertIn("1 simulator", xcresult(ok))
        for change in ({"passedTests": 0}, {"failedTests": 1}, {"skippedTests": 1}, {"result": "Failed"}):
            with self.assertRaises(ValueError):
                xcresult(dict(ok, **change))


if __name__ == "__main__":
    unittest.main()
