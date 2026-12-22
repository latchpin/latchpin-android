"""Validate the unsigned CI artifact before offline release signing."""
import hashlib
import pathlib
import sys
import zipfile

apk = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(apk) as package:
    if len(set(package.namelist())) != len(package.namelist()) or package.testzip() or "AndroidManifest.xml" not in package.namelist():
        sys.exit("Invalid APK")
    # Reject unexpected native libraries and missing ABI variants.
    abis = ("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    libraries = ("libandroidx.graphics.path.so", "libimage_processing_util_jni.so",
                 "libsurface_util_jni.so", "libjnidispatch.so", "libmatrix_sdk_crypto_ffi.so",
                 "libsqlcipher.so")
    expected = {f"lib/{abi}/{lib}" for abi in abis for lib in libraries}
    actual = {path for path in package.namelist() if path.startswith("lib/") and path.endswith(".so")}
    if expected != actual:
        sys.exit(f"Native inventory mismatch. Missing {sorted(expected-actual)}, extra {sorted(actual-expected)}")
    # CameraX links libyuv. Keep the redistribution notice in the APK.
    notice = package.read("assets/licenses/Native-notices.txt")
    if b"Copyright 2011 The LibYuv Project Authors." not in notice:
        sys.exit("Missing CameraX libyuv notice")
    for path in (b"aws-lc/third_party/fiat/LICENSE", b"src/unicode_tables/LICENSE-UNICODE",
                 b"src/polyfill/once_cell/LICENSE-MIT", b"src/spin/LICENSE"):
        if path not in notice:
            sys.exit(f"Missing nested Rust attribution for {path.decode()}")
    for name in package.namelist():
        if name == "META-INF/version-control-info.textproto":
            sys.exit("Checkout-dependent VCS metadata in release APK")
        if name.upper().startswith("META-INF/") and name.upper().endswith((".RSA", ".DSA", ".EC", ".SF")):
            sys.exit("Unexpected JAR signature in unsigned release")
    # AGP dependency metadata lives in the APK signing block. No block is
    # expected at all in an unsigned artifact. F-Droid scans it separately.
    with apk.open("rb") as stream:
        stream.seek(package.start_dir - 16)
        if stream.read(16) == b"APK Sig Block 42":
            sys.exit("Unexpected APK signing block in unsigned release")
print(hashlib.sha256(apk.read_bytes()).hexdigest(), apk.name)
