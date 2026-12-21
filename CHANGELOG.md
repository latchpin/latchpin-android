# Latchpin changelog

## 0.9.3-dev · Build 14

- Uses system emoji to avoid an automatic font download on first launch. Matrix verification still displays the symbols and their names.
- Failed inputs no longer end an armed session. Enabled destinations receive text updates about loss, recovery and instability. Older unsent signal updates expire.
- Late watchdog checks and preview conversion failures no longer immediately report an outage. A recovering input must supply fresh readings for ten seconds.
- A stalled camera group and a dead microphone recorder have separate, bounded retry budgets. One healthy lens keeps a dual-camera pair connected.
- The event reader tolerates unfamiliar kinds. Avoid downgrading to build 13 after recording a signal event.

## 0.9.2-dev · Build 13

Dark camera frames remain usable. Added history switching, safer recovery of interrupted migrations and improved handling of clock changes. See [release notes](docs/release-0.9.2-dev.md).

## 0.9 and 0.9.1-dev

Added encrypted event history and delivery queues, authenticated Stop, configurable retention, onboarding and recovery safeguards. See [release notes](docs/release-0.9.1-dev.md).

## 0.8-dev

Added sensor names, outage and reconnection reporting, detailed start messages and optional heartbeat photos and audio.

## 0.7-dev

The baseline included user-started monitoring, configurable sensitivity, cameras, sound, movement, power and delivery through Android, ntfy and encrypted Matrix.
