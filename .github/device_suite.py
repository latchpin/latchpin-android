"""Run every instrumentation test, including upgrade and rollback, on a clean emulator."""
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile

APP = "dev.latchpin.android.debug"
ROOT = Path(__file__).resolve().parents[1]


def fixtures(root):
    # Snapshot the WAL before checkpointing. All credentials and event data are synthetic.
    db = sqlite3.connect(root / "seed")
    db.executescript("""
        PRAGMA user_version=4;
        CREATE TABLE Entry(session TEXT,kind TEXT,time INTEGER,delta REAL,threshold REAL,
            id INTEGER PRIMARY KEY AUTOINCREMENT,batteryPercent INTEGER,details TEXT);
        CREATE TABLE Delivery(entryId INTEGER,target TEXT,revision TEXT,kind TEXT,ticket TEXT PRIMARY KEY,state TEXT);
        PRAGMA journal_mode=WAL;
        PRAGMA wal_autocheckpoint=0;
    """)
    for n in range(1, 514):
        db.execute("INSERT INTO Entry(session,kind,time,id,details) VALUES ('upgrade-test',?,?,?,?)",
                   ("STOP" if n == 513 else "MOTION", 100+n, n, f"private-synthetic-{n}"))
        if n < 513:
            db.execute("INSERT INTO Delivery VALUES (?,'LOCAL','old','MOTION',?,?)",
                       (n, f"test-{n}", ("Queued", "Retry", "Failed", "Posted")[n % 4]))
    db.commit()
    for suffix in ("", "-wal"):
        shutil.copyfile(root / ("seed"+suffix), root / ("events.db"+suffix))
    db.close()

    # Cache pressure spills uncommitted pages. Copy before rollback, without killing SQLite.
    db = sqlite3.connect(root / "scratch")
    db.executescript("""
        PRAGMA page_size=4096;
        PRAGMA user_version=1;
        PRAGMA journal_mode=DELETE;
        PRAGMA synchronous=FULL;
        PRAGMA cache_size=5;
        PRAGMA cache_spill=ON;
        CREATE TABLE Entry(session TEXT NOT NULL,kind TEXT NOT NULL,time INTEGER NOT NULL,
            delta REAL,threshold REAL,id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL);
    """)
    db.executemany("INSERT INTO Entry(session,kind,time) VALUES (?,'MOTION',?)",
                   [("A"*3000, i) for i in range(100)])
    db.commit()
    for n in range(1, 101):
        db.execute("UPDATE Entry SET session=? WHERE id=?", ("B"*3000, n))
    for suffix in ("", "-journal"):
        shutil.copyfile(root / ("scratch"+suffix), root / ("fixture-hot"+suffix))
    db.close()


def check_serial(serial):
    if not re.fullmatch(r"emulator-\d+", serial):
        raise ValueError("An explicit emulator serial is required")


def verify(output, expected, *, expected_status=0):
    results = []
    fields = {}
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line[24:].partition("=")
            fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = int(line.split(": ")[1])
            if status == expected_status:
                results.append(fields.get("class", "")+"#"+fields.get("test", ""))
            elif status != 1:
                raise ValueError(f"Instrumentation failed or skipped a test ({status})")
            fields.clear()
    if not expected or sorted(results) != sorted(expected) or "INSTRUMENTATION_CODE: -1" not in output.splitlines():
        raise ValueError(f"Incomplete instrumentation. Expected {sorted(expected)}, got {results}")


GATED = {
    "app.latchpin.android.LowLightDeviceTest#noLockRefusalSurvivesPromotionDeadline",
    "app.latchpin.android.RecoveryDeviceTest#interruptedRollbackUsesOnlyCommittedRows",
    "app.latchpin.android.HubDeviceTest#installedHistorySurvivesEncryption",
}


def check_missing_arguments(adb):
    result = adb("shell", "am", "instrument", "-w", "-r", "-e", "class", ",".join(sorted(GATED)),
                 APP+".test/androidx.test.runner.AndroidJUnitRunner")
    print(result)
    verify(result, GATED, expected_status=-4)
    print("All three fixture checks report missing arguments as assumption failures")


def main(serial):
    check_serial(serial)

    def adb(*args, data=None):
        return subprocess.check_output(["adb", "-s", serial, *args], input=data, timeout=360).decode().strip()

    if adb("shell", "getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("Expected an Android emulator")
    if adb("shell", "pm", "list", "packages", APP):
        raise RuntimeError("Use a fresh emulator with no Latchpin debug installation")

    tests = (ROOT / "app/src/androidTest").rglob("*.kt")
    expected = {"app.latchpin.android."+file.stem+"#"+name for file in tests
                for name in re.findall(r"@Test\s+fun\s+(\w+)", file.read_text())}
    for apk in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
        print(adb("install", str(ROOT / "app/build/outputs/apk" / apk)))
    adb("shell", "run-as", APP, "mkdir", "-p", "files", "databases")
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        fixtures(root)
        for name in ("events.db", "events.db-wal", "fixture-hot", "fixture-hot-journal"):
            directory = "files" if name.startswith("fixture") else "databases"
            adb("shell", "-T", f"run-as {APP} sh -c 'cat > {directory}/{name}'", data=(root/name).read_bytes())
    adb("shell", "pm", "grant", APP, "android.permission.POST_NOTIFICATIONS")
    try:
        result = adb("shell", "am", "instrument", "-w", "-r", "-e", "seeded", "yes",
                     "-e", "hot", "yes", "-e", "noLock", "yes",
                     APP+".test/androidx.test.runner.AndroidJUnitRunner")
        report = ROOT / "app/build/reports/device-suite.txt"
        report.parent.mkdir(parents=True, exist_ok=True)
        report.write_text(result+"\n")
        print(result)
        verify(result, expected)
        print(f"All {len(expected)} instrumentation tests passed")
    finally:
        adb("shell", "pm", "revoke", APP, "android.permission.POST_NOTIFICATIONS")
    # Run separately after the seeded suite so startup cannot pre-create the database.
    check_missing_arguments(adb)


if __name__ == "__main__":
    main(sys.argv[1])
