# Instrument implementation notes · 0.4-dev

This historical handoff predates [the 0.5-dev notification and attachment changes](notification-hub.md).

The source was the Option B kit in `instrument-brand-kit.zip`. Its brief, style guide, screen spec, copy checklist, tokens and dark reference informed this pass. The archive was inspected as data. No kit code was run. The original project feature map and release gates still apply.

## Changes

- `Instrument.kt` defines the Compose Material 3 theme, local fonts and shared flat panels. System night resources supply both the window and Compose colors. The window uses Android platform themes because the supplied XML assumes Material Components for Views. No new dependency, font provider or network access.
- The manifest now selects the Instrument window, standard and round adaptive icons. The old teal background and shared `ic_monitor` glyph were retired. Reviewed vectors use local palette resources and platform attributes. The notification glyph is separate. API 33 is the minimum, so legacy PNGs and store art are outside the APK.
- `MainActivity.kt`, `LivePanel.kt` and `SensorInventory.kt` implement the status card, previews, chart, sensor controls, settings and recent events. The dashboard keeps one Start or Stop action. Settings are available while idle. Failures remain visible on the status card. Optional inputs show missing permission explanations. The last confirmed Stop is shown with a date and time while it remains the latest log entry.
- `MonitorService.kt`, `Timeline.kt` and `Calibration.kt` expose display-only timing and numeric microphone guides. The channel ID remains `monitor`, with low importance and a direct Stop action. During arming the notification names inputs and counts down. Once armed it names the inputs in the body. Sensor algorithms, threshold settings, permission requests, service types, session cleanup, database schema and queries are unchanged.
- New copy is in `lp_strings.xml` and the Compose UI. Existing operational diagnostics and measurement formats remain partly inline. Translation and a full string-resource migration are pending.

## Copy decisions

The baseline is learned during the final two seconds of arming. The start event means arming began. The countdown can be cancelled. Failed sensors can end the entire session. A notification can be removed or blocked by Android. The app makes no promise of persistent visibility, ongoing detection, protection or external alerts.

Camera frames support live previews and motion comparisons. Stop clears preview state and the in-memory sound chart. No photos or audio clips are written. A logged event retains its measurement and threshold. The copy avoids promising secure erasure of all platform buffers. The sound scale is dBFS and the movement threshold is in m/s². Camera percentages describe changed sample points. Motion and sound share the dynamic margin. Camera motion now has its own 1–100% slider, defaulting to 15% for both lenses. Power changes are binary.

## Fonts and rights

Five static Latin-subset TTFs from the kit are bundled locally. Both supplied OFL 1.1 notices ship in `app/src/main/assets/licenses`. The internal family and face names are inconsistent across several instances, including Space Grotesk Light and JetBrains Mono Regular. Compose uses explicit resource weights. The emulator verified 400/500/600 and 400/500 respectively. Check subset provenance and naming before distribution. Some symbols and scripts may need system fallback. Review full font families before localization. The font notices do not establish the project's distribution license or rights to the remaining artwork. Confirm those separately.

## Verification and remaining work

JVM tests use synthetic readings, frames, permission outcomes and service states. Android 17 emulator tests cover Room, icon layers, notification glyph, font weights, notices and both wordmark palettes. Emulator checks included idle light and dark layouts, large text at 200%, arming, active baseline and elapsed time, notification metadata and Stop. The secure window stayed enabled. Accessibility bounds and resource checks are partial visual evidence. Physical GrapheneOS testing remains deferred.

- TODO Review the proposed light palette visually, including bright previews, all error states, 200% type on narrower devices and TalkBack order. Check closely spaced sound guides at low margins. The numeric legend remains available when lines overlap.
- TODO Check launcher appearance with actual circle, squircle and themed masks, status-bar tint and system privacy indicators. Resource tests alone do not verify launcher or system UI rendering.
- TODO Review the expanded recent-log layout and failure placement against the reference. It uses the existing 200-entry window. The stop confirmation is inline, state changes are immediate and the app retains its existing lens cycle. There is no new all-history query, animation, capture or delivery mechanism.
