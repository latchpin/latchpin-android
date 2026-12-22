"""Tests use fixtures only. Integration runs F-Droid against the actual APK."""
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import verify_fdroid as check


class FDroidVerification(unittest.TestCase):
    def test_source_and_binary_findings_stop_build(self):
        for source, binary in ((1, 0), (0, 1)):
            scanner = Mock()
            scanner.scan_source.return_value = source
            scanner.scan_binary.return_value = binary
            with self.subTest(source=source), self.assertRaises(SystemExit):
                check.scan(scanner, Path("tree"), Path("unsigned.apk"))

    def test_scans_both(self):
        scanner = Mock()
        scanner.scan_source.return_value = scanner.scan_binary.return_value = 0
        check.scan(scanner, Path("tree"), Path("unsigned.apk"))
        scanner.scan_source.assert_called_once_with("tree")
        scanner.scan_binary.assert_called_once_with(Path("unsigned.apk"))

    def test_signer_pin_is_unique(self):
        line = "Signer #1 certificate SHA-256 digest: " + check.PIN
        for report in ("", line.replace(check.PIN, "0"*64), line + "\n" + line.replace("#1", "#2")):
            with self.subTest(report=report), self.assertRaises(SystemExit):
                check.check_signer(report)
        check.check_signer(line)

    @patch("verify_fdroid.subprocess.check_output")
    def test_fails_closed_on_signature_copy_mismatch(self, output):
        output.return_value = "Signer #1 certificate SHA-256 digest: " + check.PIN
        server = Mock()
        server.verify_apks.return_value = "signature mismatch"
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            with self.assertRaisesRegex(SystemExit, "signature mismatch"):
                check.compare(server, Path("signed.apk"), Path("unsigned.apk"), work)
            server.verify_apks.assert_called_once_with("signed.apk", "unsigned.apk", tmp)
            server.verify_apks.return_value = None
            check.compare(server, Path("signed.apk"), Path("unsigned.apk"), work)


if __name__ == "__main__":
    unittest.main()
