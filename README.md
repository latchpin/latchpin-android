<img src="Latchpin-icon-512.png" alt="" width="80" align="left">

# Latchpin

**Turn a spare Android phone into a motion, sound, and power monitor.**

Leave the phone on a desk, plug it in, and start monitoring. If someone picks it up or unplugs the charger, Latchpin logs when it happened. You can check the log when you get back or have an alert sent to another device.

Latchpin works offline on **Android 13 or later** and is designed with GrapheneOS in mind. Camera, microphone, and alerts are all off by default.

> **0.8-dev · Early preview**
>
> Latchpin is available to [build from source](#build-from-source). We're still testing how reliably it runs with the screen off and how much battery it uses overnight. Don't rely on it as your only alarm.

## Try it in a minute

You only need the phone and a charger. No account or network connection is required.

1. Plug in the phone. Leave the camera and microphone off.
2. Tap **Start monitoring**. Allow notifications if Android asks, then tap Start again if needed. Latchpin needs a visible notification to run.
3. Set the phone down and leave it still for five seconds. Latchpin uses the last two seconds to learn how much movement is normal.
4. When you see **Monitoring**, unplug the charger. Look for **Power disconnected** and the battery level in the **Event log**.
5. Tap **Stop monitoring** in the app or **Stop** in the notification. After a reboot, monitoring stays off until you start it again.

## Choose what to watch

While monitoring is off, you can adjust sensitivity and choose extra inputs. Only use the cameras or microphone with everyone's consent.

| Input | What Latchpin detects |
| --- | --- |
| Phone movement | A bump or a lift that exceeds the phone's resting movement level. |
| Power | A charger being connected or disconnected. |
| Camera | Changes between frames. Choose the front camera, rear camera, or both if your phone supports them together. Each event names the camera. |
| Microphone | Sound above the background level. A live chart shows the last 30 seconds. |

Getting too many alerts? Raise **Alert margin** for movement and sound, or raise **Camera threshold** for visual changes. The camera threshold starts at 15%. If the room gets noisier, stop and start again to measure a new baseline.

## Choose where alerts go

Open **Settings → Notification hub** while monitoring is off. If you use several phones, give each a **Sensor name** like `Hallway` or `Garage`. You’ll see that name on monitoring notifications and every alert. Choose which events go where. The start message lists the active inputs, sensitivity, network status, battery level when available, and that destination’s heartbeat interval. If the phone loses internet during monitoring, Latchpin logs the outage and alerts you when it detects a connection again.

Turn on **Heartbeat** to receive regular status updates. **Heartbeat photos** and **Heartbeat audio** are separate choices, off by default. They can send a fresh photo from each active camera and the last 30 seconds of microphone audio even when nothing triggered an event. Enable the matching Camera or Sound filter and select the input before starting.

- **Android** shows alerts on the monitoring phone.
- **Matrix** sends end-to-end encrypted messages and attachments to a verified device. If verification or encryption fails, Matrix delivery stops. [Set up Matrix with Element X](docs/notification-hub.md#matrix-setup).
- **ntfy** sends alerts to a topic you choose. The server can read the messages and attachments. Leave ntfy off if you want only encrypted remote alerts.

[See how to configure alerts, attachments, and check-ins](docs/notification-hub.md).

## What stays on the phone?

Latchpin stores the event log privately on your phone. If you enable remote alerts, the event details you select also go to those destinations. You can view the latest 200 entries. Older entries are kept, and the database has no extra layer of app-level encryption.

If you enable attachments, a camera alert can include a photo. A sound alert can include **15 seconds before and 15 seconds after** the trigger. Latchpin buffers audio during monitoring to capture those first 15 seconds.

Stopping clears live previews and incomplete recordings. Completed attachments can remain in memory or in notifications. Stopping can't recall anything already sent.

## Build from source

Open the project in Android Studio with JDK 21, Android SDK Platform 37.0, and Build Tools 36.0.0 installed. Run the `app` configuration on an Android 13+ emulator, or build the debug APK from the project root.

```sh
./gradlew assembleDebug
```

You'll find the app at `app/build/outputs/apk/debug/app-debug.apk`. Debug and release builds have separate settings, permissions, and event logs.

For build checks, sensor calculations, and device tests, see the [developer guide](docs/development.md). See the proposed [roadmap to 1.0](docs/roadmap.md). The [original feature map](docs/haven-feature-map.txt) describes the inspiration from Haven and the longer-term plans. A project license hasn't been selected yet.
