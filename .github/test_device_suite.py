"""Regression tests for the device test harness. No device or credentials required."""
import re
import sqlite3
import tempfile
import unittest
from pathlib import Path

import device_suite as suite


class DeviceSuiteTest(unittest.TestCase):
    def test_rejects_physical_or_ambiguous_targets(self):
        for serial in ("", "usb", "emulator-5554 extra", "localhost:5555"):
            with self.assertRaises(ValueError):
                suite.check_serial(serial)
        suite.check_serial("emulator-5582")

    def test_instrumentation_must_actually_complete(self):
        expected = {"Example#first", "Example#second"}
        ok = "".join(f"INSTRUMENTATION_STATUS: class=Example\nINSTRUMENTATION_STATUS: test={name}\n"
                     "INSTRUMENTATION_STATUS_CODE: 0\n" for name in ("first", "second"))
        ok += "OK (2 tests)\nINSTRUMENTATION_CODE: -1\n"
        suite.verify(ok, expected)
        for bad in ("", "OK (2 tests)", ok.replace("second", "first"), ok.replace("CODE: 0", "CODE: -3"),
                    ok.replace("CODE: 0", "CODE: -2"), ok.replace("CODE: -1", "CODE: 0")):
            with self.assertRaises(ValueError):
                suite.verify(bad, expected)

    def test_all_fixture_assumptions_are_first_and_in_negative_control(self):
        gated = set()
        for path in (suite.ROOT / "app/src/androidTest").rglob("*.kt"):
            source = path.read_text()
            methods = re.split(r"@Test\s+fun\s+(\w+)", source)
            for name, body in zip(methods[1::2], methods[2::2]):
                if "assumeTrue(" in body:
                    gated.add("app.latchpin.android." + path.stem + "#" + name)
                    self.assertRegex(body, r"^\(\)\s*(?:=\s*fixture\s*)?\{\s*org\.junit\.Assume\.assumeTrue\(")
        self.assertEqual(suite.GATED, gated)

    def test_missing_fixture_arguments_must_report_assumptions(self):
        result = "".join(f"INSTRUMENTATION_STATUS: class={case.split('#')[0]}\n"
                         f"INSTRUMENTATION_STATUS: test={case.split('#')[1]}\n"
                         "INSTRUMENTATION_STATUS_CODE: -4\n" for case in suite.GATED)
        result += "INSTRUMENTATION_CODE: -1\n"
        suite.verify(result, suite.GATED, expected_status=-4)
        with self.assertRaises(ValueError):
            suite.verify(result, suite.GATED)
        with self.assertRaises(ValueError):
            suite.verify(result.replace("CODE: -4", "CODE: 0", 1), suite.GATED, expected_status=-4)

    def test_fixtures_exercise_wal_and_actual_rollback(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            suite.fixtures(root)
            self.assertGreater((root / "events.db-wal").stat().st_size, 32)
            with sqlite3.connect(root / "events.db") as db:
                self.assertEqual(513, db.execute("SELECT count(*) FROM Entry").fetchone()[0])
                self.assertEqual(384, db.execute("SELECT count(*) FROM Delivery WHERE state!='Posted'").fetchone()[0])
            self.assertIn(b"B" * 3000, (root / "fixture-hot").read_bytes())
            self.assertEqual(bytes.fromhex("d9d505f920a163d7"), (root / "fixture-hot-journal").read_bytes()[:8])
            with sqlite3.connect(root / "fixture-hot") as db:
                self.assertEqual(100, db.execute("SELECT count(*) FROM Entry WHERE session=?", ("A"*3000,)).fetchone()[0])


if __name__ == "__main__":
    unittest.main()
