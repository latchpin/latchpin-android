# Latchpin 0.9.2-dev · Monitoring in the dark

**Pre-release for testing · Android 13 or later · Build 13**

Turning off the lights should no longer stop monitoring. Earlier builds could mistake a black camera image for a disconnected camera and stop every sensor. Latchpin now checks whether frames are arriving independently of how bright they are.

## What changes in the dark

- Each camera can arm in darkness. A very dark feed is marked **Dark** on the dashboard and in start and heartbeat status messages.
- A change from light to dark or back can trigger a camera event under the existing sensitivity and cooldown settings. A steady black image doesn’t generate repeated motion alerts.
- If you enabled camera attachments or heartbeat photos, those photos can now be black. The app does not start continuous video recording.
- The microphone, motion sensor, power monitoring and check-ins can keep running while the camera receives black frames. Missing frames, lost permissions and other safety failures can still end a session.

A black image can mean darkness, an obstructed lens or a privacy control that supplies blank frames. **Dark** describes the image only. It cannot tell you what is happening in the room.

## Reliability and privacy

- Temporary key-provider errors prompt a retry. Creating a separate encrypted history still requires authentication. Earlier histories tracked by this version can be selected in Settings if their keys become available again. Switching takes effect on the next app process start.
- Retention counts queued, retrying and failed alerts. A large forward clock jump can pause expiry. Check the date and authenticate your retention choice again to resume.
- Migration can recover an interrupted SQLite transaction on a private working copy. Latchpin verifies the encrypted copy before removing the original database.
- A storage failure while saving the final Stop event now triggers a best-effort warning to configured destinations. A temporary database lock during alert delivery leaves the job pending for manual retry.
- A dismissed monitoring notification gets one additional service tick to reappear. Blocked notifications still stop monitoring. Starting without a screen lock is refused before sensor activation.

## Installing the preview

These steps apply to the historical package ID. See the [current IDs](development.md#instrument-dashboard) before installing a newer version.

Use **Latchpin-0.9.2-dev-debug.apk**. It is debug-signed and uses the same application ID and signing certificate as the 0.9.1-dev test build. Install over the existing app. If Android reports a signature conflict, keep the existing installation and data intact.

For a two-phone test, assign distinct sensor names in **Settings → Notification hub**. Enable heartbeat photos only if you want images sent. Check the start messages, turn the lights off for at least 10 seconds, wait for a heartbeat, then turn the lights back on. Confirm that both phones remain armed and that each alert identifies its source.

## Verification and limitations

220 JVM tests and 20 emulator tests passed. All five coverage metrics reached 100%. Local F-Droid scans passed and two unsigned release builds matched byte for byte on the same host. Physical low-light, GrapheneOS notification behavior and live dual-device delivery still need confirmation. This is a development preview.

**Debug APK SHA-256**

```text
83c1f6297f11878349797e2f412259d9c4499e49412a3823872ef55691ac0594
```
