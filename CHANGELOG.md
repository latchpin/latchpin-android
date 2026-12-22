# Latchpin changelog

## 1.0.0-rc2 · Build 17 · Unreleased

- Added CameraX libyuv and nested Rust dependency attributions to offline licenses.
- Prepared F-Droid listing metadata, source and APK scans, and signed release verification.
- Pinned GitHub Actions to specific commits. Monitoring behavior and permissions are unchanged.

## 1.0.0-rc1 · Build 16

- A leftover file that cannot be deleted no longer blocks access to a verified encrypted history. Latchpin retries cleanup when the history reopens.
- Removed three obsolete JNA architectures and added an APK check for the full native library inventory.
- Changed the release and debug IDs to `dev.latchpin.android` and `dev.latchpin.android.debug` in preparation for F-Droid. Earlier builds, including RC1 artifacts made before this change, use separate storage. Check the package ID as well as the version.
- Moved offline release signing to the separate signing-infrastructure repository. Android CI checks unsigned artifacts independently.

- Monitoring stays off while Latchpin checks or queues a switch to an earlier history. Restart Latchpin to complete the switch. This keeps an unexpected restart from separating an active session from its history and pending alerts.
- When a previously initialized encrypted history opens successfully and the old database is gone, Latchpin cleans up leftover SQLite journals, write-ahead logs and migration scratch files.
- ntfy attachment headers replace unsupported characters with question marks. Text-only messages still use UTF-8.
- The test harness checks the list of fixture-dependent tests against their declarations. The migration test checks its prerequisites before accessing history.

## 0.9.4-dev · Build 15

- A delayed check no longer makes one continuous outage count as several interruptions.
- A damaged camera frame no longer discards the last usable comparison grid. A gap longer than five seconds requires a new pair of frames. Isolated frames cannot keep a stalled detector reporting healthy.
- The redacted lock-screen notification shows only that Latchpin is starting or monitoring. Android’s lock-screen settings determine whether the full notification is shown.
- The test harness verifies that missing migration, interrupted rollback and screen-lock prerequisites produce explicit skips. The full suite still requires every test to pass.

## 0.9.3-dev · Build 14

- Uses system emoji to avoid an automatic font download on first launch. Matrix verification still displays the symbols and their names.
- Failed inputs no longer end an armed session. Enabled destinations receive text updates about loss, recovery and instability. Older unsent signal updates expire.
- Late watchdog checks and preview conversion failures no longer immediately report an outage. A recovering input must supply fresh readings for ten seconds.
- A stalled camera group and a dead microphone recorder have separate, bounded retry budgets. One healthy lens keeps a dual-camera pair connected.
- The event reader tolerates unfamiliar kinds. Avoid downgrading to build 13 after recording a signal event.

## 0.9.2-dev · Build 13

Dark camera frames remain usable. Added history switching, safer recovery of interrupted migrations and improved handling of clock changes.

## 0.9 and 0.9.1-dev

Added encrypted event history and delivery queues, authenticated Stop, configurable retention, onboarding and recovery safeguards.

## 0.8-dev

Added sensor names, outage and reconnection reporting, detailed start messages and optional heartbeat photos and audio.

## 0.7-dev

The baseline included user-started monitoring, configurable sensitivity, cameras, sound, movement, power and delivery through Android, ntfy and encrypted Matrix.
