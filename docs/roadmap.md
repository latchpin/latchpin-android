# Latchpin 1.0 roadmap

The distribution target is the main F-Droid repository. The [original feature map](haven-feature-map.txt) remains the historical plan. This roadmap records current priorities. Keep the five-metric coverage gate, test each change and use synthetic or emulator inputs during development. Broader physical tests can continue after release.

## Completed field check

The owner reported a Thursday-to-Friday screen-off run on the reference Pixel 7. Times are local. The exact date, build, initial charge and full sensor configuration were not recorded in the report.

| Time | Observation |
| --- | --- |
| Thu 22:09 | Monitoring started. The screen stayed off throughout the test. |
| Fri 03:58 | First low-battery sound captured in audio. Estimated 15% charge, unconfirmed. |
| Fri 04:45 | Second low-battery sound captured in audio. Estimated 5% charge, unconfirmed. |
| Fri 05:09 | Last heartbeat received, seven hours after Start. |
| Fri 06:00 | Phone found depleted, 7 h 51 min after Start. Exact shutdown time unknown. |

This meets the owner's overnight smoke-test goal. It does not establish eight hours of continuous operation or a battery-life guarantee. Recommend external power for unattended overnight use. The phone's own warning sounds can trigger audio events.

## 0.9 — Protect local history and monitoring

- [x] Encrypt history and the outbox with SQLCipher Community and an Android Keystore-wrapped secret. See [upgrade evidence and limitations](claude-review.md).
- [x] Require system authentication for both user Stop paths. Keep privacy shutdown immediate.
- [x] Keep forever by default. Authenticate retention changes and preserve pending work. No manual delete.
- [x] Add [first-run onboarding and privacy information](privacy-proposal.md).
- [ ] Verify real keyguard interactions, interrupted upgrades under storage pressure and absence of developer callbacks in the release build.
- [ ] Perform a focused maintainer review of key handling, consent, authenticated Stop, data flow and dependencies. Document limitations and a reporting contact. No paid external audit is planned.

## 0.9.1 — Recovery and monitoring integrity

- [x] Add authenticated separate history creation, device transfer exclusions, new key separation, migration diagnostics, recovery and retention protections.
- [x] Handle screen-lock loss, notification dismissal, privacy-safe public notification variants and best-effort storage failure warnings.
- [x] Test WAL-only legacy rows, schemas 1–3, key loss, a damaged page and an interrupted rollback journal on an isolated Android emulator.
- [x] Disable dependency metadata and release VCS metadata. Assemble native notices and run local F-Droid scans. See [review brief](claude-review-0.9.1.md).
- [ ] Confirm physical keyguard, notification and GrapheneOS behavior. Review recovery for interrupted legacy transactions and the effect of clock changes before wider rollout.

## 0.9.2 — Low light and follow-up review

See [release notes](release-0.9.2-dev.md) and [follow-up review brief](claude-review-0.9.2.md).

- [x] Accept black frames, label dark feeds and preserve opt-in photos, independent camera triggers and heartbeats.
- [x] Separate temporary key errors, track earlier histories, authenticate return and check expiry on readable tracked histories.
- [x] Verify asynchronous notification restoration with a test double, safe no-lock refusal on the emulator, storage warnings on final-write failure and transient database locks.
- [x] Add an expiry clock guard, all-state pending count, rollback on a private copy, low-space messaging and an unsigned APK artifact check.
- [ ] Confirm physical darkness transitions and actual privacy-switch behavior, delayed posting after a real notification swipe, lock-screen Stop, screen-off delivery and dual-device alerts.
- [ ] Review interruption during scratch-file recovery, clock changes across reboot, older untracked history files and the final native dependency chain.

## 0.9.3-dev — Sensor resilience and feature freeze

- [x] Isolate failed inputs, delay loss and recovery alerts, expire superseded signal deliveries, guard version upgrades and limit automatic retries to the armed session.
- [ ] Verify delayed checks with screen off, CameraX and audio recovery, privacy toggles, and alert delivery on the reference Pixel. Perform short checks with motion alone and with both cameras. Extended testing is handled independently by the maintainer and does not block RC preparation. Confirm that losing one input leaves healthy inputs and authenticated Stop available.
- Feature scope is frozen for the 1.0 release candidate. Limit changes to defects, verification, documentation and distribution preparation. Keep the trusted-device list after 1.0.

## Release candidate — F-Droid

- [ ] Confirm the model names, responsibilities and human acceptance testing described in [AI usage](../AI_USAGE.md) before publishing 1.0.

- [ ] Complete the [dependency and artwork review](dependencies.md). Original code uses GPL-3.0-only. Review native transitive notices and confirm branding rights.
- [ ] Verify a clean source build with the Matrix Rust Android dependency and the chosen encrypted database library. Check build tools and repository compatibility early. Prepare public tagged source, app descriptions, screenshots using synthetic data, icon, changelog and F-Droid build metadata.
- [ ] Decide before distributing the first production APK whether to use F-Droid signing or an upstream-signed reproducible build. Keep developer production keys and signing operations outside CI. CI can test, lint and produce unsigned release artifacts. For upstream signing, sign locally with protected offline backups, publish the certificate fingerprint and verify reproducibility.
- [ ] Document the separate debug and production app IDs. Test the production install and upgrade path with disposable test data. Publish the privacy policy, battery guidance, limitations and security contact. Submit to F-Droid and resolve inclusion or build issues.

See [F-Droid inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) and [reproducible builds](https://f-droid.org/en/docs/Reproducible_Builds/).

## After 1.0

- [ ] Add a **Trusted devices** list under **Notification hub → Matrix**. Let users verify and remove individual devices and send each encrypted notification and its attachments to all selected verified devices at once. Recheck trust on sends and retries. Never fall back to plaintext.

Longer battery and thermal measurements, more phones, network handovers, repeated interruption and permission changes and additional real-world media testing can continue after launch. Keep unverified hardware cases marked pending. A separate receiver and independent missed-heartbeat detection remain future options. Play Store distribution is outside this release.
