# Latchpin developer guide

[Back to Latchpin](../README.md)

## Notification hub

Open **Settings → Notification hub** to configure Android, ntfy and Matrix independently. Each has sensor filters, optional photos and 30-second microphone clips, and an optional heartbeat with a 60-minute default. Active destinations also receive session start and stop events. **Matrix requires end-to-end encryption.** Sign in with a dedicated matrix.org account for automatic session renewal. Use [Discover devices and compare emoji](notification-hub.md#matrix-setup) to pair one receiving device. ntfy servers can read their own alerts. For encrypted remote delivery only, leave ntfy off. Review [setup, consent, retention and delivery limits](notification-hub.md) before enabling them.

## Instrument dashboard

Release builds use `dev.latchpin.android`. Debug builds use `dev.latchpin.android.debug` and can be installed alongside release builds or earlier prototypes. A different application ID creates a separate installation. Permissions, event history, alert settings, Matrix sessions and device keys stay with the original installation. Set up each new installation independently, including a fresh Matrix sign-in and recipient verification. Keep the original installation until you have reviewed any data you need.

Latchpin follows system light and dark modes. See the [Pulse clasp handoff and verification notes](latchpin.md) for the design decisions, font notices and remaining checks.

The status card shows **Not monitoring**, **Setting baseline…** or **Monitoring**. Stop requires system authentication, including during the countdown. Open the three-dot **Settings** menu while idle for Notification hub (including Android notification settings), sensor inventory, retention, privacy or battery guidance. The event card initially shows three rows. **See all** expands the recent query, limited to 200 entries. **Show latest** collapses it.

## Reference device

The **Google Pixel 7** is the selected GrapheneOS reference phone. Physical smoke checks are separate from automated tests. Use the emulator for development. The project follows the feature map’s launch-version rule for the minimum, [Android 13 (API 33) on Pixel 7](https://support.google.com/pixelphone/answer/7158570?hl=en). It compiles against and targets [Android 17 (API 37)](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp). Monitoring uses a visible foreground notification on all supported versions and the [specialUse service type](https://developer.android.com/reference/android/content/pm/ServiceInfo#FOREGROUND_SERVICE_TYPE_SPECIAL_USE) on Android 14 and later.

## Release identity and signing

The installed package ID and Kotlin namespace have different jobs. Keep Kotlin classes, the instrumentation test class names, Room schema directory and coverage filters under `app.latchpin.android`. The emulator harness installs `dev.latchpin.android.debug` and runs `dev.latchpin.android.debug.test/androidx.test.runner.AndroidJUnitRunner`. Older fixture and field notes refer to the app IDs used at the time.

Build verifies the unsigned release package, metadata, alignment and transfer checksum. Maintainers use the separate private `latchpin/signing-infrastructure` repository for offline signing and disposable-key rehearsals. Keep private keys out of this checkout, CI and transfer media.

### F-Droid checks

The [F-Droid Verification workflow](../.github/workflows/fdroid.yml) builds its own unsigned release and scans a temporary archive of the checked-out commit and the unsigned APK on every build. F-Droid's source scanner deletes Gradle wrapper files in that temporary copy. A published release also triggers a comparison against the signed asset named `Latchpin-<version>.apk` on the matching `v<version>` tag. The README badge tracks main branch checks. A green badge does not certify the signed release or indicate acceptance by F-Droid. The workflow has read-only permissions. It never signs an APK.

**Before publishing**, use a clean checkout at the proposed release commit on the build host. Verify the release against the reviewed public signing certificate and the fresh unsigned build. Use Python 3.12 with fdroidserver 2.4.6, Android Build Tools 36.0.0 and the Android SDK. Keep this verification environment off the signing machine.

```bash
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
./gradlew --no-build-cache clean assembleRelease
APK=app/build/outputs/apk/release/app-release-unsigned.apk
python3 .github/check_unsigned_apk.py "$APK"
python3 .github/verify_fdroid.py "$APK" --signed /path/to/Release/Latchpin-VERSION.apk
```

The comparison requires exactly one Android signer matching the pinned certificate, then calls F-Droid Server's `verify_apks` on temporary copies. The reference certificate fingerprint is the public RC1 leaf fingerprint. Confirm it against your independent Trust backup before relying on it for distribution. Any mismatch is a release blocker. Omitting `--signed` runs only the scans. The publishing workflow is a second check after release and cannot prevent publication.

#### RC1 compatibility results

* F-Droid Server 2.4.6 cloned the SHA-256 repository, listed tags and checked out `v1.0.0-rc1` and the full 64-character commit. GitPython 3.2.1 failed to resolve the reference via `getref` and raised a reference parsing error from `latesttags`. Start with a pinned revision and manual version updates. Recheck automatic updates with F-Droid maintainers before enabling tag discovery.
* The launcher bundled with 2.4.6 lacks the Gradle 9.4.1 download checksum. The [current buildserver launcher](https://gitlab.com/fdroid/gradlew-fdroid/-/tree/ac23ffb5285c0c0961a677e310dd58ef90531057) fetched the matching Gradle transparency-log entry. With a provisioned 9.4.1 distribution and cached Maven inputs it built the scanned checkout without the project wrapper. The unsigned digest matched CI. An independent F-Droid infrastructure build is still pending.
* RC1 predates alignment-preserving signing. Its original signature verifies, but F-Droid signature copying fails. Keep RC1 intact. Start developer-signed distribution with a later build that passes this comparison.

## Run

Use JDK 21 or newer for Android 17 Robolectric tests. Java source and bytecode remain at 17. Install Android SDK platform `platforms;android-37.0` and build tools `36.0.0`. Set ANDROID_HOME or configure the SDK in Android Studio. The wrapper pins Gradle 9.4.1 and its checksum. AGP 9.2 uses built-in Kotlin. Dependencies are pinned in [the catalog](../gradle/libs.versions.toml).

```sh
./gradlew verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest
./gradlew installDebug
```

Run the last two commands only with a dedicated test emulator connected. The standard connected task alone omits optional migration and no-lock checks.

### Full CI rehearsal

Use a fresh API 37 emulator with no Android screen lock, no installed debug app, cameras disabled and no host audio. Build both APKs first. Replace the emulator serial below with your disposable emulator’s serial.

```sh
python3 .github/check_version.py
python3 -B .github/test_device_suite.py
python3 -B .github/test_coverage_badge.py
./gradlew verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
python3 .github/check_unsigned_apk.py app/build/outputs/apk/release/app-release-unsigned.apk
python3 -B .github/device_suite.py emulator-5582
```

The harness refuses physical devices and existing debug installations. It stages a synthetic database with outstanding WAL writes, a hot rollback journal and the notification grant for the no-lock check. It requires a pass for every instrumentation test, then revokes notification permission. A separate run omits the seeded, hot and noLock arguments. All three affected tests must report assumption failures (status −4) in that run. The harness checks that tests using assumeTrue are included in the negative run and declare the assumption first in their test body. A plain connectedAndroidTest run without fixtures cannot certify the full suite. It does not grant camera or microphone access. Both workflows run on pushes, pull requests and manual dispatch. CI retains the test reports, debug app and unsigned release APK. Production keys stay offline. Physical smoke checks and the maintainer’s extended testing are separate.

## Coverage badge

The README links to separate Build and Tests runs on main. Build checks lint and produces APKs. Tests runs the JVM and emulator suites and enforces coverage. The checked-in coverage badge shows the lowest whole percentage across JaCoCo lines, branches, instructions, methods and classes. CI compares it with the actual report. A failed run leaves the last committed measurement visible. To regenerate it after a successful `./gradlew verifyCoverage`, run `python3 .github/coverage_badge.py > .github/coverage.svg`.

## Optional camera and microphone monitoring

Use only with the consent of everyone in the space. Select inputs while Latchpin is off. Tap **Camera off** to cycle through rear, front, **Front + rear** and off. Tap **Mic off** to toggle the microphone. No sensor opens just by selecting it. Tap **Start monitoring** in the visible activity. If Android asks for media permissions, grant only the ones you want, then tap **Start monitoring** again. A denial keeps the app off. Previous OS grants do not select inputs for the next session.

After the countdown the dashboard shows the selected camera tiles and, if enabled, a rolling 30-second sound histogram. Waiting means there is no valid sample yet for that tile or second. The underlying inputs still warm up during arming. Leaving the foreground clears the thumbnails. Android’s secure window flag protects the dashboard and may prevent screenshots or mirroring.

The solid line marks the sound baseline and the dashed line marks the trigger. The count represents one-second peaks at or above that level in the displayed window, including any warm-up peaks still visible. It can differ from the event count because of the arming delay and cooldown.

The rightmost bar shows the current second. Each bar uses that second’s highest RMS level on a fixed −96 to 0 dBFS scale. Missing samples leave gaps. These digital levels are relative to full scale and do not measure calibrated environmental loudness. Stop clears the previews and histogram.

Latchpin checks hardware features before requesting permissions. Dual mode also requires a front and rear pair advertised together by [CameraX](https://developer.android.com/reference/androidx/camera/lifecycle/ProcessCameraProvider). A failed pairing or binding ends the attempt. Choose a single lens explicitly to retry. Each camera has independent motion detection and cooldown. New events name the lens. Older camera events retain their original generic label.

The notification and in-app status identify the selected inputs. The service uses the [foreground types for the selected inputs](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start?hl=en) before opening them. During the five-second countdown, inputs warm up but create no media events. Stop from the notification or the app. No boot receiver, scheduled restart or automatic retry starts another session.

## How sensor thresholds work

**Camera threshold** is separate from the motion and sound margin. While off, drag the dashboard slider from 1% to 100% in whole percentage points. It defaults to 15%. Lower values make camera motion more sensitive. Both cameras share the setting and compare frames independently. Moving the slider does not enable either camera. The controls lock during arming and monitoring.

In 0.3-dev the accelerometer measured resting magnitude and used a fixed 2.5 m/s² deviation. Each camera required 15% changed points and the microphone used −25 dBFS. The timeline still shows the original threshold for historical events.

While Off, choose **Alert margin** on the dashboard. The choices are **5%** (default), **10%**, **25%** and **50%**. Higher settings require a larger change. The motion and sound margin and the separate camera threshold persist across launches. Optional inputs still require selection for each session. This control sets local event sensitivity. Select destinations separately in the notification hub.

Tap **Start monitoring**, set the device down and let the surroundings settle. The first three seconds allow placement and sensor warm-up. During the last two seconds Latchpin learns from the accelerometer and the microphone if selected. Each selected camera must supply at least three valid comparisons in that window. These check feed readiness only. It never opens sensors from the inventory for calibration. No disturbance events are written during arming. On successful calibration the dashboard shows the measured baselines, the margin and the resulting thresholds. They stay fixed until Stop. Stop and start again to recalibrate after the surroundings change.

For a margin of 5%, use m = 0.05. Comparisons include equality.

| Input | Baseline and minimum samples | Trigger |
| --- | --- | --- |
| Movement | Mean acceleration magnitude including gravity and its population standard deviation (noise), at least 10 valid readings | Absolute deviation from the mean reaches mean × m + 2 × noise on two consecutive readings within 150 ms. A resting mean of 10.00 m/s² and noise of 0.02 m/s² give a 0.54 m/s² threshold. |
| Sound | Average linear RMS amplitude of at least 5 nonzero blocks of 16 kHz mono PCM polled every 100 ms | RMS reaches mean amplitude × (1 + m). In dBFS this adds 20 log₁₀(1 + m), about 0.42 dB at 5%. A −40 dBFS baseline gives −39.58 dBFS. |
| Front and rear cameras | Fixed threshold per session. Frame comparisons during arming cannot raise or lower it. | Each [CameraX analysis](https://developer.android.com/media/camera/camerax/analyze) comparison uses 32 × 24 luminance samples at least 200 ms apart. A point changes at a difference of 24 levels or more. Log an event when the fraction of changed points reaches the slider value. At 15%, 115 of 768 points fall short and 116 trigger. At 25%, exactly 192 points trigger. |
| External power | Connected or disconnected, a binary state | Each plug or unplug during monitoring creates an event. No percentage margin applies. |

A single camera analysis error during the countdown cancels startup. Once armed, three consecutive analysis errors mark that lens unavailable. During arming, Latchpin cancels the countdown if readings are insufficient or the computed sound trigger exceeds 0 dBFS. Check access, reduce activity during calibration, or reduce the margin and explicitly start again. The baseline uses transient aggregates. No raw calibration data is written to the database. An opted-in audio window can include countdown audio. Sudden lighting changes, moving the phone, speech or ordinary background fluctuations may cause events. The default is a starting point for testing and has no measured Pixel 7 false-positive rate.

Each input has an independent three-second cooldown. The timeline stores event kind, session, time, measurement and threshold. Optional alert attachments use a bounded memory cache and may be transmitted to enabled recipients. Each camera keeps a transient comparison grid and, while visible, a thumbnail in memory. The app does not alter OS indicators or privacy switches.

### Sensor resilience in 0.9.4-dev

Arming still requires every selected input to validate. Once armed, the one-second watchdog checks permission, screen lock and notification visibility before signal handling. A missing required permission, removed lock, failed local log or visibility failure still ends the session. Notification reposting allows one tick for acknowledgement. Android can kill the process on permission changes. Recovery only knows the last committed event.

- After a gap longer than 2.5 seconds between ticks, skip sensor checks for that tick and the next. A reading more than five seconds old on two consecutive timely ticks confirms loss. Zero-energy PCM does not refresh the microphone. Black camera frames remain valid. Three consecutive analyzer failures or a recorder error can confirm loss sooner. A thumbnail conversion failure clears only the thumbnail.
- Late checks interrupt loss confirmation without counting a new outage. The first usable grid starts a five-second grace period for a new analyzer. Subsequent freshness requires a completed comparison between two usable grids at most five seconds apart. Transient malformed frames preserve the last grid. Three consecutive failures or confirmed loss clear it.
- Discard stale comparisons and pending photos on loss. Recovery requires ten seconds of readings no more than 2.5 seconds old at each check. Keep warming the comparison grid without publishing motion during this period. See [signal delivery and suppression](notification-hub.md#signal-alerts).
- The camera group and recorder have independent retry budgets. Delays are 10, 30 and 60 seconds, with three attempts per armed session. Rebind only the selected configuration when all its cameras are stale. A CameraX disabled error blocks retries until an open state. Recreate audio only after ERROR_DEAD_OBJECT. Android controls access. Do not interpret black imagery or silence as proof of a privacy toggle. Stop clears the observers, timers and budgets.
- Inspect local logcat tags LatchpinCamera and LatchpinAudio for state changes and errors. Logs contain no frames, audio or credentials. A CameraX open state alone does not establish recovery. Verify fresh frames and check the timeline. The [Pixel 7 smoke test](pixel-7-recovery-0.9.3.md) verified recovery after camera and microphone privacy switches while armed. Provider crashes and recorder death still need hardware verification.
- Build 14 decodes unknown event kinds as UNKNOWN, preserves their raw database values and skips delivery. Do not downgrade to build 13 after recording a SIGNAL. The older reader lacks this converter.

### Verification for 0.4-dev

Synthetic inputs cover arming boundaries, delayed samples, noisy motion, amplitude conversion, quiet and clipped sound, fixed camera thresholds and independent lens events, insufficient samples, cooldowns, per-session reset and dashboard preferences. The connected Pixel was excluded from testing. GrapheneOS accuracy, battery use, false alarms, and continuous screen-off monitoring remain unverified for this build.

### Verification for 0.3-dev

- On the Android 17 emulator with emulated cameras and host audio disabled, launch showed Off. Select **Front + rear**, enable the mic and tap **Start**. Both tiles reached Live, Android reported two camera clients for Latchpin, the chart reported −76 dBFS and the notification named both cameras and the mic. Stop cleared all three panels and released both cameras. After restoring temporary grants, relaunch stayed Off. Both Room tests passed, including legacy and lens-specific measurements.
- Synthetic tests cover unsupported hardware, incompatible pairs, binding rejection, frame loss, independent events, pause, Stop and peak heights including gaps and expiry.
- Pixel 7 with GrapheneOS remains pending for this build. Check live orientation, dual availability, indicators, permissions, screen-off behavior, real sound sensitivity and battery use separately.

### Earlier verification for 0.2-dev

- JVM tests use synthetic frames and PCM to verify measurements, cooldown, missing input, privacy failures, delayed camera setup, frame release and teardown. Android instrumentation tests cover selected events, encrypted SIGNAL persistence, unknown kinds and interruption recovery.
- Android 17 emulator checks used virtual cameras and no host audio. Checked opt-in permissions, camera-only, microphone-only and combined service types, notification labels, background countdown, stop, camera permission revocation and the microphone privacy switch. That historical build stopped the combined session. Build 14 passed the armed microphone switch check on the Pixel. Permission revocation remains a separate case. Silence alone after arming should now affect only the microphone. Physical detection accuracy and actual microphone sensitivity cannot be inferred from these runs.
- Pending on Pixel 7 with GrapheneOS: test both lenses and microphone separately and together, watch system privacy indicators, revoke each permission and quick-setting switch during arming and monitoring, and verify resource release on Stop. Measure false triggers, low-light behavior, sound sensitivity, sustained screen-off delivery, battery drain, force-stop and reboot recovery. The earlier 0.1-dev phone smoke test did not cover camera or audio. Its screen-off result was inconclusive.
- The stage 4 media capture gate remains open. Saving encrypted stills or clips, a viewer, consent policy and retention decisions are outside this monitoring build.

## Sensor inventory

While monitoring is off, open **Settings** and tap **Sensor inventory**. Latchpin lists the accelerometer, barometer, ambient light and significant motion first, followed by other Android sensor entries. “Not reported” means Android did not list that type. Rates are nominal maxima derived from the minimum sample interval. Event-driven devices show their reporting mode. The screen takes no readings and saves nothing. Reopen it to refresh.

## Battery guidance

While monitoring is off, open **Settings** and tap **Battery guidance** to see whether Android exempts Latchpin from battery optimization. **Open settings** opens the system list. Return to refresh the status, or tap **Close** to continue without changing anything. No exemption is required. Actual screen-off delivery and battery impact remain unverified on GrapheneOS.

## Test motion and power on the emulator

1. Open Latchpin. The initial state is Off. Deny notifications once and verify that Start cannot monitor invisibly. Enable notifications in settings and tap Start. Check both the app and the notification naming accelerometer and power.
2. Put the phone down promptly. The final two seconds of the five-second countdown measure its resting acceleration. The default policy requires at least ten baseline samples.
3. Once Monitoring appears, give the phone a short shake. Look for a single entry with time, acceleration change and threshold. Two consecutive samples within 150 ms must differ from the baseline magnitude by at least the displayed motion threshold. A three-second cooldown follows. Gentle taps and changes of orientation alone may be missed.
   On the emulator, toggle external power during countdown, while monitoring and after Stop. Only changes while Monitoring should appear. Each plug or unplug records a timestamp and the battery percentage reported at delivery. Missing or invalid percentages appear as “Battery unavailable”. No initial power snapshot is recorded. Power changes are independent of the motion cooldown.

   ```sh
   adb emu power capacity 72
   adb emu power ac off
   adb emu power ac on
   ```

4. Leave the app and repeat after cooldown. Return to see the same session. Stop from the app or notification. Verify that the monitoring notification disappears and motion no longer adds entries. Repeat Stop during countdown.
5. Start again, wait for Monitoring, then force-stop or reboot. Reopen the app. Expect Off and one “Monitoring ended unexpectedly” entry. Its time is when the interruption was detected. The log cannot distinguish reboot from process death. Relaunching should not duplicate it.
6. Test denied Sensors access, zeroed readings and notification dismissal. Expect missing sensors to prevent arming. After arming, stale readings should isolate that input. Blocked notifications must prevent or end monitoring. A dismissed notification should reappear or monitoring should stop. Remove the screen lock during a disposable session and verify capture ends. Repeat with the screen off and battery optimisation enabled. There is no wake lock. Sensor delivery while asleep and long-term battery use require real-device testing.

## Boundaries

- Only the launcher is exported. The private specialUse foreground service starts from a visible user action, returns START_NOT_STICKY and has no boot receiver or scheduled restart. The app declares INTERNET for opt-in remote alerts. No cleartext HTTP or external media files. Camera and microphone hardware are optional.
- Room stores session identifiers, timestamps, event kinds, battery percentages, measurements and thresholds in the app-private credential-protected database. Backups are disabled and database transfer is excluded. The latest 200 rows are displayed. SQLCipher encrypts the history and queue. Automatic expiry is optional. See [migration and recovery notes](claude-review-0.9.2.md). Remote configurations use Android Keystore. Use test data only.
- The app serialises writes and checks the last committed entry once per process. Abrupt termination can lose pending writes. A kill before the start row commits leaves no interruption marker.
- Sensor availability and notification presence are checked every second while the process can run. This cannot guarantee uninterrupted coverage or visibility across OS suspension or system controls.

## Plan and open decisions

The [supplied feature map](haven-feature-map.txt) is preserved verbatim, including the draft threat model, stage gates, test matrix, recommendations and all open questions. The original architecture widget was supplied as a placeholder. This is a prototype ahead of the gates. No gate or threat-model sign-off is claimed.

The implementation was written from the map and Android APIs without reading or copying Haven source. Original code uses GPL-3.0-only. The notification MVP supports local Android alerts, ntfy and Matrix. Matrix uses the Rust crypto SDK. A dedicated receiver app remains deferred.

The dependency review, threat-model review and physical GrapheneOS gates remain open. The dashboard now supports calibration, optional capture and alerts. Profile support, consent review, server policy, heartbeat reliability, export, physical authentication checks and distribution still need decisions or testing.

## Test-driven development and baseline

Write a failing behavioral test before each feature or fix. Confirm its failure, implement the change, and rerun the suite before refactoring. The local `check` task and CI require `verifyCoverage`. Run `./gradlew verifyCoverage` to execute the JVM suite and enforce the gate. Use `./gradlew debugCoverage` to generate the report alone.

The baseline covers the handwritten production code in the debug variant. JaCoCo 0.8.14 analyses compiled app classes with its normal compiler filters. The two explicitly excluded class families are Room-generated EventDatabase_Impl and Timeline_Impl. All handwritten production files are included, including the UI, service, sensor adapter and Room-facing code. The Android instrumentation test runs separately and contributes no probes to this baseline.

| Metric | Original six JVM tests | Original full JVM baseline |
| --- | ---: | ---: |
| Lines | 40/228 | 228/228 |
| Branches | 32/116 | 116/116 |
| Instructions | 335/2042 | 2042/2042 |
| Methods | 14/89 | 89/89 |
| Classes | 6/18 | 18/18 |

After adding power monitoring, 33 JVM tests cover all 255 lines, 133 branches, 2,217 instructions, 96 methods and 20 classes, including the Room upgrade from schema 1 to 2. The upgrade keeps old motion entries with an empty battery field.

At the notification hub milestone, 123 JVM tests were recorded covering all 1,325 lines, 778 branches, 14,520 instructions, 373 methods and 49 classes. The gate allows zero misses in each metric. It also checks for execution data and a nonempty report. Inspect coverage (local file `app/build/reports/jacoco/debugCoverage/html/index.html`) and individual tests (local file `app/build/reports/tests/testDebugUnitTest/index.html`) after running it.

- **MotionPolicyTest** checks calibration, arming, threshold boundaries, debounce, invalid samples, cooldown and interruption classification.
- **MonitorServiceTest** exercises sensor registration and units, the countdown, foreground notification actions, power registration and teardown, invalid battery readings, database upgrades, persisted events, stale and unavailable sensors, notification loss, storage errors, session recovery and the 200-row query limit.
- **MainActivityTest** exercises Compose controls, permission results, battery status refresh, dismissal, unavailable settings, blocked startup, log failure and session rendering.
- **SensorInventoryTest** checks reporting modes, missing sensors, refresh, navigation and the absence of active sensor listeners.
- **PrivacyTest** checks the permission allowlist, exported components, backup flag, service type and absence of receivers.

Robolectric simulates Android for the JVM suite. Run the device checks above separately. Full coverage does not demonstrate real sensor sensitivity, power behavior, GrapheneOS permission handling or reliability after reboot.
