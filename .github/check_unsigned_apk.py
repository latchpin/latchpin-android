"""Validate the unsigned CI artifact before offline release signing."""
import hashlib
import pathlib
import sys
import zipfile

apk = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(apk) as package:
    if package.testzip() or "AndroidManifest.xml" not in package.namelist():
        sys.exit("Invalid APK")
    for name in package.namelist():
        if name == "META-INF/version-control-info.textproto":
            sys.exit("Checkout-dependent VCS metadata in release APK")
        if name.startswith("META-INF/") and name.upper().endswith((".RSA", ".DSA", ".EC", ".SF")):
            sys.exit("Unexpected JAR signature in unsigned release")
    # AGP dependency metadata lives in the APK signing block. No block is
    # expected at all in an unsigned artifact. F-Droid scans it separately.
    with apk.open("rb") as stream:
        stream.seek(package.start_dir - 16)
        if stream.read(16) == b"APK Sig Block 42":
            sys.exit("Unexpected APK signing block in unsigned release")
print(hashlib.sha256(apk.read_bytes()).hexdigest(), apk.name)
