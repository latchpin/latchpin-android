# Latchpin 0.9.1-dev · Encrypted history and monitoring safeguards

**Pre-release for testing · Android 13 or newer · Build 12**

Latchpin now encrypts its event history and pending alerts on the phone. You can choose how long to keep events, and Android verifies your identity when you stop monitoring.

> [!WARNING]
> **Known low-light issue** — A dark or covered camera can cause a “No camera signal” error and stop the entire session, including non-camera inputs. For unattended testing in darkness, leave both cameras off. Do not rely on this preview as your only alarm.

## Highlights since 0.8-dev

- SQLCipher encrypts local history and the alert queue. On upgrade, Latchpin checks the copied records before removing the original database.
- Stop from the dashboard or notification requires a strong biometric or your Android PIN, pattern or password. Set up a screen lock before starting.
- History stays indefinitely by default. Choose 24 hours, 7, 30, 90 or 365 days in **Settings → Event retention**. Active sessions and unresolved alerts can keep records beyond that period.
- A new welcome screen explains monitoring, privacy and optional recording. **Notification hub** is first in Settings and contains the shortcut to Android notification settings.

## Fixes in 0.9.1-dev

- Protects active sessions from automatic expiry and stops monitoring if the Android screen lock is removed.
- Attempts to restore a dismissed monitoring notification. Monitoring ends if visibility cannot be confirmed.
- Adds a redacted notification for Android’s public lock-screen view. Your Android settings still control how much content is visible.
- Adds storage diagnostics and best-effort, text-only failure warnings to configured destinations. Matrix continues to require encrypted delivery.
- Excludes database files and private preferences from Android device transfer. Adds offline third-party license notices.

## Installation and recovery

These steps apply to the historical package ID. See the [current IDs](development.md#instrument-dashboard) before installing a newer version.

Use `Latchpin-0.9.1-dev-debug.apk` for testing. This is a debug-signed build with package ID `app.latchpin.android.debug`. Install it over an earlier debug build signed with the same certificate. If Android rejects the update, keep the existing installation and its data intact.

If history is unavailable, reopen Latchpin and retry first. **Do not clear storage or start a separate history as a troubleshooting step.** A separate history keeps the previous files but leaves their events and pending alerts inaccessible in the new log. An interrupted database transaction can pause migration. Storage failure warnings are best effort and may be missed if the final stop record fails.

## Verification

206 JVM tests and 18 emulator tests passed. The existing five-metric coverage gate passed at 100%. The upgrade test preserved 513 synthetic events and 512 delivery records, including 384 pending alerts. Local F-Droid scans passed. Physical-device validation and F-Droid submission are still in progress.

**Debug APK SHA-256**

```text
5d6dd9a9871f56c72d1edd394c42c672943ae02cacccf7feb4dbb55fa93d9e30
```
