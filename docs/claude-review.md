# Claude review brief · Latchpin 0.9-dev (11)

Please review the supplied working tree against 0.8-dev at `9c84567`. Report findings by severity with file and line references, reproduction steps, data-loss or privacy impact and a regression test for each. Keep review read-only. Use synthetic data on a disposable emulator only. Do not touch the Pixel, use real accounts, start live sensors, publish artifacts or access production signing material.

## Changes to inspect

* **HistoryStore.kt, AlertSettings.kt, Timeline.kt** — Room schema 4, SQLCipher Community. A random 32-byte secret is encoded and wrapped with the existing Android Keystore AES-GCM key, with the database name as associated data. Wrapped material and readiness live in private preferences. The key is shared with route protection so unattended writes can continue while locked. Encryption does not protect against code running inside an unlocked app process.
* **Upgrade** — read legacy events.db versions 1–4 read-only. Copy Entry and, from v3, Delivery in one transaction. Reopen history.db and compare counts and every original column by primary key before committing readiness and deleting the old database. An interrupted copy is checked again. Check WAL/journal handling, corrupt inputs, disk exhaustion, failed commits, key loss, concurrency and cleanup. Never silently replace a failed history. Allow space for both databases. Unlinking cannot guarantee forensic erasure. Media buffers are memory-only. Preserving queue rows does not guarantee delivery or recover lost attachments.
* **Protection.kt, MonitorService.kt, MainActivity.kt** — secure Android lock required to start. Dashboard and notification Stop use a private activity and strong biometric or Android device credential. Review session binding, stale intents, cancellations, background transitions and keyguard. Android force-stop and automatic safety stops remain possible. Monitoring must stay visible, opt-in and non-restarting.
* **Timeline.kt, Welcome.kt** — default forever, authenticated shorter retention, no manual delete. Inspect transaction boundaries and pending Queued, Retry and Failed deliveries. Preserve associated events and closing markers to avoid false interruptions on relaunch. Review onboarding, offline policy, licenses and the no-developer-collection commitment against actual network behavior. Notification hub is first in Settings. Android notification settings moved inside the hub.
* **Distribution** — review [dependency notes](dependencies.md) and [release gates](roadmap.md). GPL-3.0-only for original code. F-Droid is the goal. No paid audit or CI signing. Keep Matrix fail-closed and ntfy explicitly optional.

## Evidence and replay

`./gradlew --offline verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest assembleRelease --rerun-tasks` succeeded with cached dependencies. All 187 JVM tests passed. JaCoCo missed zero lines, instructions, branches, methods or classes under the unchanged gate. One existing ChromeOS rear-camera lint warning. Robolectric uses framework SQLite for migration logic and doubles for authentication. Native SQLCipher and Keystore ran on Android.

On a disposable API 37 emulator with cameras and audio disabled, install the same-key 0.8-dev debug APK without launching. Generate a SQLite fixture with the following Python from the repo root in a disposable checkout. Use a new empty directory for the fixture.

```python
import sqlite3,sys,json,glob
db=sqlite3.connect('events.db')
data=json.load(open(glob.glob("app/schemas/*/4.json")[0]))['database']
for e in data['entities']: db.execute(e['createSql'].replace('${TABLE_NAME}',e['tableName']))
for sql in data['setupQueries']: db.execute(sql)
db.execute('pragma user_version=4')
for i in range(1,514):
 db.execute("insert into Entry(session,kind,time,id,details) values(?,?,?,?,?)",('upgrade-test','STOP' if i==513 else 'MOTION',100+i,i,'private-synthetic-'+str(i)))
 if i<513: db.execute("insert into Delivery values(?,?,?,?,?,?)",(i,'LOCAL','old','MOTION','test-'+str(i),['Queued','Retry','Failed','Posted'][i%4]))
db.commit()
```

This historical fixture uses the 0.9-dev package ID. For current builds follow the [developer guide](development.md).

With ADB explicitly scoped to that empty emulator, use run-as for app.latchpin.android.debug to create databases/ and copy the fixture as databases/events.db only if absent. Compare file checksums. Install 0.9-dev with adb install -r and its debug test APK. Run `adb -s EMULATOR_SERIAL shell am instrument -w -e seeded yes app.latchpin.android.debug.test/androidx.test.runner.AndroidJUnitRunner`. Never run this fixture on a real phone or an existing user profile.

Observed the plaintext test fail before upgrade. After upgrade and on repeated launches all 13 emulator tests passed. All 513 entries and 512 receipts matched, including 384 pending. The legacy file was absent, the encrypted file lacked a plain SQLite header and the fixture text was absent from encrypted files inspected. A wrong wrapping key failed. A separate wrong SQLCipher password failed and the correct one reopened the row. No external delivery tested.

Pending checks include real locked-screen authentication, hardware-backed key behavior on GrapheneOS, physical power loss or storage exhaustion during upgrade, release network observation and F-Droid build review. The prior overnight smoke test predates these changes.
