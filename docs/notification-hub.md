# Notification hub · 0.9.3-dev

Open **Settings → Notification hub** while Latchpin is off. It is the first menu item. **Notification settings** inside the hub opens Android’s controls. Turn on any combination of Android alerts, ntfy and Matrix. Each destination has independent switches for device motion, camera, sound and power. Choose at least one event type. All destinations, attachments and heartbeats start disabled. Save changes before starting. Back discards edits. The controls do not start a session or grant sensor access.

## Sensor name

Give this phone an optional name at the top of the hub, then tap **Save changes**. For example, a heartbeat from the garage will read `Garage · 2026-12-18T02:00:00Z · Monitoring is running`. Clear the field and save to return to the original wording. You can save a name even with all alert destinations off.

Use up to 32 printable ASCII characters so the name also works in ntfy attachment headers. Spaces at either end are trimmed. Pick a name you’re comfortable showing on a notification and sharing with every enabled destination. The name is stored in private app preferences. It appears on the countdown, ongoing status and local event titles. Remote messages use the current saved name at send time, including retries. Matrix encrypts the name inside the message. The ntfy server can read it.

## Destinations

- **Android alerts** posts private-visibility event notifications on the Latchpin events channel. The low-importance Monitoring status channel and its authenticated Stop action remain separate. Android determines sounds, vibration, lock-screen visibility, and whether the recipient sees the event.
- **ntfy** requires an HTTPS server origin and a topic. Use an access-controlled topic and a narrowly scoped publish token. A token is optional for servers permitting anonymous publishing. Latchpin uses [ntfy HTTP publishing](https://docs.ntfy.sh/publish/) and sends binaries as named attachments. Server attachment support, limits and retention apply.
- **Matrix** sends only encrypted room messages and encrypted attachments. See [Matrix setup](#matrix-setup). Previously configured 0.5 Matrix routes are disabled on upgrade. Saving settings replaces those old credentials. Old queued deliveries cannot use a new route.

Use origins without path prefixes. Changing the server clears the token in the draft. Saving a disabled destination deletes its configuration. Android Keystore protects the stored remote configuration with AES-GCM. SQLCipher encrypts local events and delivery records. Pending work survives migration, but media held only in memory cannot survive a process restart. Remote requests use HTTPS, reject redirects and require Network access on GrapheneOS. No server is preconfigured.

**ntfy is a separate opt-in route and is readable by its server.** For encrypted remote delivery only, leave ntfy disabled. Failed Matrix attempts never switch channels or use plaintext. Local Android alerts follow device notification settings. Recipients can retain or forward content. Use only with informed consent. The original security and physical-device gates remain open.

## Matrix setup

1. Use a dedicated sender account and a private encrypted room with exactly two joined accounts, the sender and your recipient. Join both accounts first. Use the room ID, including its leading exclamation mark. A room alias is insufficient.
2. With monitoring Off, open **Settings → Notification hub → Matrix → Sign in with matrix.org**. Allow Network access on GrapheneOS. Tap **Open matrix.org** or open the displayed HTTPS address on another trusted device. Enter only the code shown by your own Latchpin app at account.matrix.org. Check the sender account before granting full Matrix access. Keep the sign-in dialog open.
3. Return to Latchpin, check the displayed sender ID and tap **Use this account**. Enter the room ID. The new session stays in memory until **Save changes**. If the code expired or you selected the wrong account, start over.
4. Enter the recipient’s full Matrix ID. Leave the device ID and fingerprint blank for automatic setup. Open Element X on the iPhone, complete the account’s own verification and recovery setup, and check the device ID at the [bottom of Settings](https://github.com/element-hq/element-x-ios/blob/develop/ElementX/Sources/Screens/Settings/SettingsScreen/View/SettingsScreen.swift#L235-L249). Tap **Discover devices** in Latchpin. Select the exact ID. Names are untrusted hints. Selection may register public sender keys and sends a verification request to that device.
5. Accept the expected request on the iPhone. Compare all seven symbols in order on both screens. Cancel on either device if anything differs. If identical, confirm on the iPhone and tap **All seven match** in Latchpin. After both sides complete, tap **Use verified device**. This fills the draft only. Cancellation, a failed check or a two-minute timeout leaves the saved route unchanged. Restart discovery if necessary.
6. Select events, attachments and heartbeat as desired. Tap **Save changes**. Verification is separate from saving. Every send and retry repeats the checks. An invalid pin, changed recipient, unencrypted room, missing keys, unsupported encryption or network failure blocks delivery. Review the receipt and recheck the route. When replacing the receiving device, independently verify its new fingerprint and save a new route.

### Sign-in and renewal

Latchpin uses the [device authorization grant](https://spec.matrix.org/latest/client-server-api/#device-authorisation-grant) with a new random device ID for every sign-in. It checks the returned sender and device before using them. Only matrix.org is supported for OAuth. New registrations use the [Latchpin Android project](https://github.com/latchpin/latchpin-android) as the application information page. Live sign-in was confirmed on the previous development build. Registration with this URL still needs a live check.

Saved credentials are encrypted with Android Keystore protection. Before a Matrix request, Latchpin [renews](https://spec.matrix.org/latest/client-server-api/#refresh-token-grant) a session with at most 60 seconds remaining. A 401 triggers one renewal and retry. No periodic task runs while idle. A network failure preserves the session for retry. A rejected renewal blocks Matrix and requires a fresh sign-in. Removing the route clears local credentials on Save. Revoke unused sessions separately in the sender account, including any authorized in the browser and then discarded.

Manual tokens remain available for existing setups and other homeservers. They require a fresh, dedicated device token and cannot renew automatically. Never reuse an active Element token or a device that already has another client's encryption keys. If the room check fails, confirm both accounts have joined and that encryption is enabled. If a fingerprint changes, verify the device again independently.

### Verification scope

The [Matrix SAS](https://spec.matrix.org/latest/client-server-api/#short-authentication-string-sas-verification) exchange uses the Rust SDK, with emoji comparison only. The app temporarily polls the sender's device event queue and processes matching verification control events. Use a dedicated sender session. The server can see protocol events, device identifiers and timing. No alert text, attachment or room key is sent by the verification flow. The app validates the selected signing key before and after the comparison and pins that one receiving device. There is no account-wide signing, QR verification or automatic trust in new devices. The receiver may still display trust warnings. [Element's verification controller](https://github.com/matrix-org/matrix-rust-sdk/blob/main/bindings/matrix-sdk-ffi/src/session_verification.rs) requires a complete cross-signing setup to accept other users’ requests.

Manual setup remains available if you can verify the device signing key through a trusted independent channel. Use the 43-character Base64 Ed25519 fingerprint, never a recovery key or access token. **Check device keys** rechecks the supplied pin against the server and can publish sender keys. It does not perform the emoji exchange. A server-provided key alone cannot establish the recipient’s identity.

### Encryption and storage

The [Matrix Rust crypto SDK](https://github.com/matrix-org/matrix-rust-sdk) maintains the sender identity and Olm sessions in an app-private encrypted store per homeserver, user and device. The random store password is wrapped with the Android Keystore key using AES-GCM. The configuration and access token also use authenticated encryption. Disabling a destination and saving removes the route. The separate encrypted crypto store persists to avoid losing or reusing device identities. Removing the route does not revoke the server token, erase stored session keys or recall sent events. Revoke obsolete sessions on the homeserver.

The sender refreshes device keys and checks both the supplied fingerprint and the SDK's device record. Each delivery attempt uses a new Megolm room key shared through Olm with the pinned recipient. Room sends use only m.room.encrypted with the durable delivery ticket. [Matrix encrypted attachment v2](https://spec.matrix.org/latest/client-server-api/#sending-encrypted-attachments) uses a fresh AES-256-CTR key and IV per file. Only ciphertext is uploaded as application/octet-stream. The key, IV, SHA-256 digest, filename, MIME type, caption and media URL travel inside the encrypted room event. Homeservers can still observe account and room metadata, traffic timing and sizes. Outside verification there is no inbound message synchronization, key backup, history recovery or key forwarding by Latchpin.

### Test boundary

The Android emulator exercised two real Rust crypto stores with a simulated relay, matching seven-symbol comparisons with each side starting SAS, a changed fingerprint, an interrupted key send, identity reuse, nine alert kinds and byte-for-byte decryption of synthetic attachments. JVM tests also cover wrong algorithms, membership changes, storage and network failures, old settings, status and retry handling. Live federation, Element client trust policies and physical GrapheneOS delivery remain unverified.

## Internet and status checks

While armed, Latchpin checks Android’s validated default network every five seconds using ACCESS_NETWORK_STATE. It sends no probe and records no network identifiers. Starting offline does not create a false outage. An online-to-offline transition adds one local loss event. The first detected recovery logs a second event and queues an alert with both UTC times for each enabled destination. The usual retry policy applies. Unknown access leaves the previous transition state intact.

Short drops between checks may be missed. Android validation can lag or differ from reachability of a particular server. Suspension can delay checks. Checks end with monitoring. If the session ends before recovery, the loss stays in the log and no background reconnection task runs.

Start and heartbeat messages report the active inputs, internet status, battery percentage when available, sensitivity margin, camera threshold when applicable and the receiving destination’s heartbeat schedule. A disabled heartbeat is marked off. No other destination’s schedule or account details are shared.

### Heartbeat attachments

While off, select a destination and enable **Heartbeat**. Choose **Heartbeat photos** and/or **Heartbeat audio** independently. Both default to off, including after upgrading. The corresponding Camera or Sound event filter and session input must be enabled. These switches never open sensors. Event attachments and heartbeat attachments have separate consent.

Each check-in starts with a status message. Audio uses the preceding 30 seconds from the rolling buffer. Each selected camera contributes the next valid frame, even if nothing moved. Each attachment has its own delivery receipt and can arrive separately. Missing audio history or an image conversion failure leaves a text message. A missing camera frame may leave the check-in without a photo. Stop discards pending captures. Unsent heartbeat jobs expire outside their session. Messages in flight and completed attachments have the same limitations as event media. Matrix encrypts text and files. An ntfy server can read both.

## Signal alerts

After arming, a failed input can generate a text-only **Monitoring continues** alert identifying the input as unavailable, restored or unstable. These SIGNAL events go to every enabled destination regardless of event filters. They never include attachments. Heartbeats and the ongoing notification show which inputs are available. A dark camera image still counts as a frame.

A single bad frame or brief gap should not trigger an alert. Recovery requires ten seconds of fresh readings. Three separate interruptions within 15 minutes, including short gaps that crossed the timeout, produce one unstable warning. Latchpin suppresses further changes for that input until ten minutes of stable readings. Detection on a recovered input can resume during that quiet period.

A failed signal alert can retry on the normal schedule while current. A newer signal for that input or the end of monitoring expires its unsent predecessors. Relaunching expires leftover signal jobs. Requests already in flight may still arrive out of order. Check the timestamp and the latest heartbeat. This expiry does not remove the local event or cancel unrelated alerts.

## Event behavior

Every enabled destination gets a start message after calibration succeeds and a stop message on a normal Stop or known monitoring failure. Cancelling the countdown sends neither. Force-stop, reboot, abrupt power loss and OS termination can prevent a final notification. Power events mean a charger connection or disconnection observed by Android while armed.

A local log failure while armed stops capture. A one-shot stop warning bypasses the broken queue. Android uses the monitoring channel if optional event notifications are off. Enabled remote routes receive a text-only attempt using the same configured protocol. Changed routes are skipped. Matrix encryption failures never fall back to plaintext. The warning has no durable retry or receipt. Connectivity, OS termination or a blocked channel can prevent delivery.

Android receives a generic public version of event notifications without sensor name, details, actions or media. Device settings can still allow full private content on the lock screen. Hide sensitive notifications in Android if required.

Messages include a UTC trigger timestamp, sensor or lifecycle event, and acceleration delta for motion. Separate front and rear events name the lens. A heartbeat is optional per destination, defaults to 60 minutes and accepts 1–1440 minutes. Its interval starts after calibration. It uses elapsed time and skips missed intervals. It is best effort while the monitoring process runs. There is no independent missed-heartbeat receiver.

Enable **Include photos and audio** separately on each destination. Also select the relevant camera or microphone for that session. A qualifying frame produces a rotated JPEG from the triggering camera. Microphone alerts use 16 kHz mono 16-bit PCM in a WAV file. Overlapping windows share a rolling memory buffer. Each complete clip contains 240,000 samples up to the trigger and 240,000 after it. Delivery waits for the second half. Insufficient history, interrupted capture or image conversion failure falls back to event text. No samples are collected before Start or after Stop.

A very dark camera continues producing frames. Darkness transitions can trigger the usual change threshold. Camera attachments and scheduled photos may be black. No camera pixels are synthesized to replace missing input.

The notification shows a picture or a Play clip action for local media. The ten most recent completed attachments are available in app memory until eviction or process exit. Stop clears live previews, chart and incomplete recording buffers. It cannot recall posted notifications or data already transferred. No attachment bytes are stored in Room or external files. Use the app only on a trusted device.

## Delivery and verification

Room schema 4 adds an optional status description while preserving events and pending deliveries. Schema 3 added one delivery row per event and destination in the same transaction as the event. Migration leaves prior entries alone. Independent workers send after commit. Posted means submitted to Android. Accepted means a successful HTTP response. Neither is a read receipt. Temporary failures retry after 15 seconds and then 60 seconds while the process survives. Use Retry pending alerts while idle to retry remaining queued or failed work. Changing a route invalidates pending work for the old settings. In-flight requests may finish. Attachments may be unavailable on retry. An ambiguous network failure can duplicate an ntfy alert or Matrix media upload.

Tests use fabricated sensor data, private test databases, simulated HTTP connections and Android's emulator. Public discovery metadata was checked. Registration, sign-in, refresh and delivery tests used simulated servers. No real accounts were used. Matrix client caption behavior, ntfy attachment settings, server authentication, GrapheneOS delivery, real microphone timing, acoustics, sensor sensitivity and overnight battery use remain device or integration checks.
