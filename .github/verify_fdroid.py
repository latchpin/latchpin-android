"""Run on the build host. Never load a keystore or give the scanner the working tree."""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tarfile
import tempfile

# SHA-256 of the public Android release certificate, independent of downloaded assets.
PIN = "35aad5c890b2c6a39db9464107e5586d0ac2a4d81d068814855ed0ebf8bbdc10"


def scan(scanner, source, unsigned):
    if scanner.scan_source(str(source)):
        raise SystemExit("F-Droid source scan found problems")
    if scanner.scan_binary(unsigned):
        raise SystemExit("F-Droid unsigned APK scan found problems")
    print("F-Droid source and unsigned APK scans passed", flush=True)


def check_signer(report):
    matches = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", report, re.M)
    if [value.lower() for value in matches] != [PIN]:
        raise SystemExit("Expected exactly one signer with the pinned Latchpin release certificate")


def compare(server, signed, unsigned, work):
    report = subprocess.check_output(
        ["apksigner", "verify", "--print-certs", str(signed)], text=True
    )
    check_signer(report)
    result = server.verify_apks(str(signed), str(unsigned), str(work))
    if result is not None:
        raise SystemExit(f"F-Droid reproduction failed: {result}")
    print("F-Droid verified the signed release against the unsigned build")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("unsigned", type=Path)
    parser.add_argument("--signed", type=Path, help="Locally downloaded signed release APK")
    args = parser.parse_args()
    from fdroidserver import common, scanner

    repo = Path(__file__).resolve().parents[1]
    sdk = os.environ["ANDROID_HOME"]
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        unsigned = work / "unsigned.apk"
        signed = work / "signed.apk"
        shutil.copyfile(args.unsigned, unsigned)
        if args.signed:
            shutil.copyfile(args.signed, signed)
        # scan_source deletes the Gradle wrapper. Give it a disposable snapshot
        # of exactly the commit CI built. Never scan a live checkout in place.
        archive = work / "source.tar"
        subprocess.run(["git", "archive", "--format=tar", "-o", archive, "HEAD"], cwd=repo, check=True)
        with tarfile.open(archive) as source:
            source.extractall(work / "source", filter="data")
        (work / "config.yml").write_text("sdk_path: " + json.dumps(sdk) + "\n")
        cwd = Path.cwd()
        try:
            os.chdir(work)
            common.read_config()
            scan(scanner, Path("source"), unsigned)
            if args.signed:
                compare(common, signed, unsigned, work)
        finally:
            os.chdir(cwd)


if __name__ == "__main__":
    main()
