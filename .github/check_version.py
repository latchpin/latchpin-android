"""Prevent a previous tagged APK from replacing a build with newer stored data."""
import pathlib
import re
import subprocess

def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()

def code(text):
    return int(re.search(r"(?m)^\s*versionCode\s*=\s*(\d+)\s*$", text)[1])

path = "app/build.gradle.kts"
base = git("describe", "--tags", "--abbrev=0", "--match", "v[0-9]*", "HEAD^" if git("tag", "--points-at", "HEAD", "--list", "v[0-9]*") and not git("diff", "HEAD", "--", path) else "HEAD")
previous = code(git("show", f"{base}:{path}"))
current = code(pathlib.Path(path).read_text())
if current <= previous:
    raise SystemExit(f"versionCode {current} must exceed {previous} from {base}")
print(f"{base} ({previous}) -> versionCode {current}")
