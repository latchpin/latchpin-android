# Latchpin 1.0 roadmap

The distribution target is the main F-Droid repository. The [original feature map](haven-feature-map.txt) remains the historical plan. This roadmap records current priorities. Keep the five-metric coverage gate, test each change and use synthetic or emulator inputs during development. Broader physical tests can continue after release.

**RC1 verification** — Feature scope remains frozen. The [Pixel 7 field record](pixel-7-recovery-0.9.3.md) covers build 14. Repeat the hardware checks on the candidate. The maintainer runs extended tests separately.

## 1.0.0-rc1 · Build 16

- [x] Review [build 15](https://github.com/latchpin/latchpin-android/commit/a619712a382ce44f1b06f595bc06c0ea46dd545bd5ac32e0066fe254f29c8214). Claude confirmed the four earlier fixes and recommended proceeding to RC1.
- [x] **H1** Block Start during a history switch, including permission callbacks and queued service requests. Ignore a late history approval during monitoring. This prevents new overlapping sessions. It cannot reconstruct interruptions from an older build.
- [x] **H2** Clean up known legacy database remnants after reopening a ready history. Verify the stored event and pending delivery survive.
- [x] **H2a** Isolate failures when cleaning leftover migration files. Test that the encrypted history and its pending delivery remain accessible and other files are still cleaned up.
- [x] **D2** Remove obsolete JNA architectures and inventory the AndroidX native libraries. Independent source verification remains open.
- [x] **T1** Check fixture prerequisites first and verify the negative controls cover the gated tests.
- [x] **N1 and N2** Harden ntfy attachment headers and document strict camera validation during the countdown.
- [ ] Before tagging, verify camera and mic recovery in one session on the Pixel. Check that motion continues when camera access is blocked, that one interruption produces no unstable warning and that both lenses recover. Check public notification visibility, lock-screen redaction and authenticated Stop. Record settings and any cases left unverified.

## Earlier overnight field check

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
- [ ] Confirm physical darkness transitions, privacy switches during the countdown, delayed posting after a real notification swipe, lock-screen Stop, screen-off delivery and dual-device alerts.
- [ ] Review interruption during scratch-file recovery, clock changes across reboot, older untracked history files and the final native dependency chain.

## 0.9.3-dev — Sensor resilience and feature freeze

- [x] Isolate failed inputs, delay loss and recovery alerts, expire superseded signal deliveries, guard version upgrades and limit automatic retries to the armed session.
- [x] Verify both live views, audio, notification and indicators on the Pixel 7. Confirm motion during camera loss, camera detection during mic loss, restoration of both inputs in one session, authenticated Stop and resource release. See the [build 14 field record](pixel-7-recovery-0.9.3.md).
- [x] Complete the pre-RC static review. Claude judged the eight earlier findings addressed within scope. No critical or high defects were reported.

## 0.9.4-dev — Pre-RC review fixes

- [x] **R2 · Camera comparisons.** Confirmed alternating malformed and valid frames hid scene changes. The regression now requires a front-camera event and a healthy session. A separate test checks that isolated frames remain stale until a new comparison succeeds.
- [x] **R1 · Outage counting.** Preserve outage identity across pauses. Cover hard errors, near misses and the exact 15-minute window boundary.
- [x] **R3 · Lock screen.** Supply a generic public notification during countdown and monitoring with no names, input details or actions. The full notification retains its authenticated Stop action.
- [x] **R4 · Test integrity.** Require all seeded tests to pass. Separately omit the arguments and verify all three affected checks report skips.
- [x] Complete the build 15 review. Physical notification checks carry forward to RC1.

### Build 14 review evidence

The reviewed [commit](https://github.com/latchpin/latchpin-android/commit/0b74d6b15e587061da0601b7b928cdeb780ef4e12619aa998b3ef392dd0a7174) is a Git object ID. The review ZIP and the diff from v0.9.2-dev have separate SHA-256 prefixes `4879d806` and `c60a8785`. Both match the review. The earlier device evidence from `83d0b17` uses identical app sources and device harness.

- [x] **R5 · Logging disclosure.** Clarified which diagnostics Latchpin writes in the [privacy policy](../PRIVACY.md). Private reporting remains open below.
- [x] **R6 · Build comparison.** Clean local and [GitHub Linux](https://github.com/latchpin/latchpin-android/actions/runs/50835017332) unsigned APKs matched byte for byte at the reviewed commit. SHA-256 `eaa474aba3a65d2119d7be6d70fe3d2a37f1601207701fe46afcc90c4f4e0a3d`. An earlier incremental build differed in DEX and ART profile bytes. Repeat clean comparisons for the release tag.
- [x] [Tests](https://github.com/latchpin/latchpin-android/actions/runs/50835017370) passed with 247 JVM tests, 22 API 37 emulator tests, five harness and badge tests and 100% across all five coverage measures. Local F-Droid source and APK scans reported zero findings.

## Before 1.0 distribution

- [ ] Check motion-only suspend and delayed watchdog ticks, real provider or recorder failure, notification swipe, lock-screen authenticated Stop and remote signal delivery. Record which hardware failure modes remain unverified. A healthy lens prevents group rebind. A later loss during unstable-alert suppression may appear only in ongoing status and heartbeats.
- [ ] **R5 · Private reporting.** Establish and verify a confidential reporting route, then update [security guidance](../SECURITY.md). Keep public GitHub Issues for non-sensitive reports.
- [ ] Confirm the model names, responsibilities and human acceptance testing described in [AI usage](../AI_USAGE.md).
- [x] [Review RC1 runtime licenses, native binaries, fonts and artwork](dependencies.md). Record the artwork grant and include the missing libyuv notice in future builds.
- [ ] Confirm nested native notices and corresponding sources, especially Matrix Rust features, against the final release. Include libyuv attribution alongside any further RC1 distribution.
- [ ] Prepare public tagged source, descriptions, synthetic screenshots, icon, changelog and F-Droid metadata. Verify an independent F-Droid build from that tag and resolve submission issues.
- [x] Configure `dev.latchpin.android` and its separate debug ID. Move signing to the private signing-infrastructure repository and rehearse with disposable keys.
- [ ] Confirm control of `latchpin.dev` before publication. Rehearse offline on Tails, generate the production identity, verify restored backups and publish the certificate fingerprint. Confirm upstream signing with F-Droid and reproduce the tagged APK independently. Keep production keys and signing offline. Pin workflow actions by commit before using CI artifacts for signing.
- [x] Rehearse the former `app.latchpin.android` upgrade from build 13 to 14 on a disposable emulator with a test key. The original installation time was preserved.
- [ ] Verify the final distribution certificate, fresh installation and subsequent upgrade within `dev.latchpin.android`. Debug and production packages have separate IDs. Review battery guidance, limitations and privacy disclosures before submission.

See [F-Droid inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) and [reproducible builds](https://f-droid.org/en/docs/Reproducible_Builds/).

- [x] Exercise the [local F-Droid checks](development.md#f-droid-checks) and reproduce a disposable alignment-preserving signature. Preserve published RC1 unchanged.
- [ ] Use a pinned build revision while SHA-256 automatic tag lookup fails. Verify the next developer-signed APK against an independent rebuild before submission.

## After 1.0

- [ ] Add a **Trusted devices** list under **Notification hub → Matrix**. Let users verify and remove individual devices and send each encrypted notification and its attachments to all selected verified devices at once. Recheck trust on sends and retries. Never fall back to plaintext.

Longer battery and thermal measurements, more phones, network handovers, repeated interruption and permission changes and additional real-world media testing can continue after launch. Keep unverified hardware cases marked pending. A separate receiver and independent missed-heartbeat detection remain future options. Play Store distribution is outside this release.
