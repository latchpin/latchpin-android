# Latchpin roadmap to 1.0

These proposed milestones supplement the [original feature map](haven-feature-map.txt). Hardware checks and release decisions remain open. Maintain the existing five-metric coverage gate and exercise migrations at each step.

## 0.8 — Validate reliability

- [ ] On the reference Pixel 7 running GrapheneOS, check overnight screen-off monitoring with motion only, then optional audio and cameras. Record battery drain, heat, trigger misses, false positives and heartbeat delays.
- [ ] Exercise airplane mode, Wi-Fi to cellular handover, captive portals and repeated loss. Compare log and alert times. Verify behavior if stopped during an outage.
- [ ] Test fresh and upgraded configurations, multiple named phones, and mixed local, ntfy and Matrix destinations. Verify consent isolation, attachment freshness and loss of permission. Confirm real recipients can open encrypted media.
- [ ] Verify process death, reboot, force-stop, notification dismissal and sensor privacy switches. Confirm monitoring stays off after termination and document any gaps.

## 0.9 — Privacy, security and usability

- [ ] Review the threat model, consent and disclosures, including non-triggered heartbeat media. Decide retention and deletion, event database encryption, authenticated Stop and account revocation. Document residual risks.
- [ ] Review retry and delivery failure visibility, battery guidance, missed-heartbeat expectations, accessibility and long translations. No independent missed-heartbeat detector exists today.
- [ ] Review dependencies, licenses, distribution rights and the security reporting process. Publish the privacy policy and user-facing limitations.

## Release candidate — Distribution and beta

- [ ] Confirm distribution channels and production signing ownership. Secure backups and separate upload credentials. Build and verify signed release APK and app bundle in CI. Debug and release IDs have separate data.
- [ ] Test clean installs and upgrades on multiple Android versions and hardware profiles. Check native dependency compatibility, release builds, rollback planning and setup documentation.
- [ ] For Play distribution, complete policy review, foreground-service demonstrations, data-safety disclosures, listing and applicable beta requirements. Gather feedback and resolve release-blocking bugs.

## 1.0 — Release

- [ ] Review hardware evidence, privacy and threat-model decisions. Confirm no open release blockers. Tag the reviewed commit and publish signed artifacts, checksums, release notes and support contacts.

A dedicated receiver, independent missed-heartbeat alerts and any additional transports remain separate scope decisions.
