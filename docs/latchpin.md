# Latchpin · Pulse clasp · 0.5-dev

The replacement kit supersedes the earlier design handoffs. The original feature map and release gates remain in force. The archive was inspected as data. No kit code ran.

## Design

- The manifest and day/night window resources use Theme.Latchpin. Instrument.kt retains the system-selected Instrument palettes, Compose Material 3 1.4.0 and local typography. No dependency or permission changes.
- MainActivity.kt pairs the new wordmark with the adaptive launcher foreground and a 16 dp open or connected clasp beside the status text. The clasp connects only after calibration. Changes are immediate. Stop remains available during the countdown. Failures that end a session still return to Off. The existing stop summary remains inline.
- Replaced launcher foreground and monochrome vectors. Added the frame colour and reused the identical standard and round adaptive XML. Minimum API 33 needs no legacy PNG fallback. The wordmark and status icon use lp_wordmark.xml and ic_stat_latchpin.xml. Existing sensor and action vectors match the kit with platform tint attributes.
- The five bundled Space Grotesk and JetBrains Mono fonts match after ignoring timestamps and checksums. Both SIL OFL notices match exactly and remain in app/src/main/assets/licenses. The wordmark is supplied outlined artwork. Separate commercial name and trademark clearance remains outside these checks.
- MonitorService.kt preserves the input and attachment disclosures, adding the same local session start time as the dashboard. AlertHub.kt uses Latchpin for the event channel and title. AlertTransport.kt labels new attachments latchpin.jpg and latchpin.wav. Previously posted notifications and files may retain older labels.
- The copy in lp_strings.xml reflects real countdown calibration, dBFS, movement delta and camera change thresholds. Stop clears previews and the chart. Opted-in photos and audio can remain in the attachment cache or with recipients. See [the notification hub](notification-hub.md).

## Application identity

The Gradle project is Latchpin. The release ID is `dev.latchpin.android`. The Kotlin namespace remains `app.latchpin.android`. Development builds add `.debug` to the application ID only. Both variants use the same source code and separate Android sandboxes. No credentials, permissions or history are transferred from other installations. The Room schema archive keeps its original namespace.

## Verification limits

Synthetic checks cover both palettes, status art, launcher layers, notification content, motion and media paths and 200% primary action accessibility. Light mode is still a proposed palette. Verify launcher masks and themed icons in a launcher, real status bar rendering, long localized text, full large-text layouts and contrast on hardware before release. The emulator binary failed macOS signature verification during this pass. No physical device was used.
