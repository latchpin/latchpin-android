<img src="Latchpin-icon-512.png" alt="" width="80" align="left">

# Latchpin

[![Build passing or failing on main](https://github.com/latchpin/latchpin-android/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/latchpin/latchpin-android/actions/workflows/build.yml?query=branch%3Amain)
[![Tests passing or failing on main](https://github.com/latchpin/latchpin-android/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/latchpin/latchpin-android/actions/workflows/android.yml?query=branch%3Amain)
[![F-Droid Verification](https://github.com/latchpin/latchpin-android/actions/workflows/fdroid.yml/badge.svg?branch=main)](https://github.com/latchpin/latchpin-android/actions/workflows/fdroid.yml?query=branch%3Amain)
[![Code coverage](.github/coverage.svg)](CONTRIBUTING.md#checks)

**Turn a spare Android phone into a motion, sound, and power monitor.**

Leave the phone on a desk, plug it in, and start monitoring. If someone picks it up or unplugs the charger, Latchpin logs when it happened. You can check the log when you get back or have an alert sent to another device.

Latchpin works offline on **Android 13 or later** and is designed with GrapheneOS in mind. Camera, microphone, and alerts are all off by default.

> **1.0.0-rc2 · In development**
>
> Latchpin is available to [build from source](#build-from-source). We're still testing how reliably it runs with the screen off and how much battery it uses overnight. Don't rely on it as your only alarm.

[Privacy](PRIVACY.md) · [Security reporting](SECURITY.md) · [Changelog](CHANGELOG.md) · [Contributing](CONTRIBUTING.md) · [AI usage](AI_USAGE.md)

## Try it in a minute

Set up an Android screen lock first. Read the first-run privacy notice and tap **Continue**. This opens the dashboard without starting monitoring. No account or network connection is required.

1. Plug in the phone. Leave the camera and microphone off.
2. Tap **Start monitoring**. Allow notifications if Android asks, then tap Start again if needed. Latchpin needs a visible notification to run.
3. Set the phone down and leave it still for five seconds. Latchpin uses the last two seconds to learn how much movement is normal.
4. When you see **Monitoring**, unplug the charger. Look for **Power disconnected** and the battery level in the **Event log**.
5. Tap **Stop monitoring** in the app or **Stop** in the notification. Confirm with a strong biometric or your Android PIN, pattern or password. After a reboot, monitoring stays off until you start it again.

## Choose what to watch

While monitoring is off, you can adjust sensitivity and choose extra inputs. Before deploying this sensor, review and comply with all applicable recording and surveillance laws, including any notice and consent requirements.

| Input | What Latchpin detects |
| --- | --- |
| Phone movement | A bump or a lift that exceeds the phone's resting movement level. |
| Power | A charger being connected or disconnected. |
| Camera | Changes between frames. Choose the front camera, rear camera, or both if your phone supports them together. Each event names the camera. |
| Microphone | Sound above the background level. A live chart shows the last 30 seconds. |

**Dark** means the camera is delivering a very dark image. It can still detect the lights turning on or off. An obstructed lens or system privacy control can look the same. Enabled camera photos can be black.

**If an input stops responding during monitoring**, Latchpin keeps the session running. It marks that input unavailable, logs the change, and sends a text alert to enabled destinations. Other inputs and heartbeats continue. Latchpin waits for ten seconds of fresh readings before trusting a recovered input. Repeated interruptions produce one **unstable** warning.

During an armed session Latchpin can retry a stalled camera setup or a dead microphone recorder up to three times. If one of two cameras is still working, Latchpin leaves the pair connected. If an input stays unavailable, check access and manually stop and restart when it is safe to do so.

If Android hides sensitive notifications on the lock screen, the public notification shows only that Latchpin is starting or monitoring. Check your lock-screen settings if you want to keep sensor names and status private.

Short gaps and late checks after sleep get a grace period. Latchpin still requires the selected inputs to pass calibration before arming. A single unreadable camera frame during the countdown can cancel Start. Check camera access and try again. Revoking a required permission, removing the screen lock, or losing the monitoring notification can still end the session.

Getting too many alerts? Raise **Alert margin** for movement and sound, or raise **Camera threshold** for visual changes. The camera threshold starts at 15%. If the room gets noisier, stop and start again to measure a new baseline.

## Choose where alerts go

Open **Settings → Notification hub** while monitoring is off. If you use several phones, give each a **Sensor name** like `Hallway` or `Garage`. You’ll see that name on monitoring notifications and every alert. Choose which events go where. The start message lists the active inputs, sensitivity, network status, battery level when available, and that destination’s heartbeat interval. If the phone loses internet during monitoring, Latchpin logs the outage and alerts you when it detects a connection again.

Turn on **Heartbeat** to receive regular status updates. **Heartbeat photos** and **Heartbeat audio** are separate choices, off by default. They can send a fresh photo from each active camera and the last 30 seconds of microphone audio even when nothing triggered an event. Enable the matching Camera or Sound filter and select the input before starting.

- **Android** shows alerts on the monitoring phone.
- **Matrix** sends end-to-end encrypted messages and attachments to a verified device. If verification or encryption fails, Matrix delivery stops. [Set up Matrix with Element X](#matrix-setup).
- **ntfy** sends alerts to a topic you choose. The server can read the messages and attachments. Leave ntfy off if you want only encrypted remote alerts.

### Matrix setup

1. Join a private encrypted room with exactly two accounts, a dedicated sender and your recipient. Copy the room ID beginning with `!`.
2. With monitoring off, open **Notification hub → Matrix → Sign in with matrix.org**. Enter the code from Latchpin at `account.matrix.org`. Check the sender account before granting access.
3. Return to Latchpin, tap **Use this account**, and enter the room ID and the recipient’s full Matrix ID.
4. Tap **Discover devices**. Match the device ID to the one in Element X settings. Accept the request on that device and compare all seven emoji in order. Cancel if any differ.
5. Confirm on both devices, tap **Use verified device**, choose your alerts and tap **Save changes**.

## What stays on the phone?

Latchpin stores the event log privately on your phone. If you enable remote alerts, the event details you select also go to those destinations. You can view the latest 200 entries. SQLCipher encrypts the full log and delivery queue. Keep your screen lock and app data intact. Clearing storage, uninstalling or losing the key can permanently destroy access.

**Settings → Event retention** defaults to **Keep forever**. A shorter period automatically expires older events after you authenticate. Active sessions are kept until they end. Pending and failed alerts can keep their events and closing records indefinitely. Check **Event retention** for a count of queued, retrying and failed alerts and **Notification hub** to retry. There is no manual delete. See **Settings → Privacy policy** for sharing details and offline licenses.

If you enable attachments, a camera alert can include a photo. A sound alert can include **15 seconds before and 15 seconds after** the trigger. Latchpin buffers audio during monitoring to capture those first 15 seconds.

If history won’t open, keep app storage intact. Free space if requested and reopen Latchpin. If the database or key is missing, **Start new encrypted history** creates a separate log after authentication. Existing files stay on the phone. Old events and pending alerts are unavailable in the new log. If a previous history tracked by 0.9.2 becomes readable, select it in Settings and authenticate. Monitoring stays off until Latchpin restarts and finishes the switch. If reopening still shows the restart prompt, force-stop Latchpin in Android settings while monitoring is off, then reopen it. Keep app storage intact. A lost key cannot be restored by Latchpin.

Removing the Android screen lock ends monitoring. If you dismiss the monitoring notification, Latchpin tries to restore it and stops if it cannot. To stop deliberately, tap **Stop** and authenticate. If local storage fails while armed, Latchpin attempts a local warning and a text-only warning to each enabled remote destination.

Stopping clears live previews and incomplete recordings. Completed attachments can remain in memory or in notifications. Stopping can't recall anything already sent.

## Installation and updates

Release APKs use `dev.latchpin.android`. Debug APKs use `dev.latchpin.android.debug`. Earlier builds under `app.latchpin.android` or its debug variant stay installed separately. Their history and alert credentials stay in the old app. Keep it installed until you’ve reviewed your data and set up the new app. If both launchers look alike, check the package ID before monitoring.

GitHub Actions publishes an unsigned APK for independent comparison. Maintainers handle production signing offline in the separate private `latchpin/signing-infrastructure` repository.

## Build from source

Open the project in Android Studio with JDK 21, Android SDK Platform 37.0, and Build Tools 36.0.0 installed. Run the `app` configuration on an Android 13+ emulator, or build the debug APK from the project root.

```sh
./gradlew assembleDebug
```

You'll find the app at `app/build/outputs/apk/debug/app-debug.apk`. Debug and release builds have separate settings, permissions, and event logs.

See [Contributing](CONTRIBUTING.md) for build checks and emulator tests.

## License

Latchpin was inspired by Haven. Latchpin’s original code and artwork are licensed under [GPL-3.0-only](LICENSE). This grants no trademark rights. Fonts and third-party components retain their [own licenses](app/src/main/assets/licenses/).
