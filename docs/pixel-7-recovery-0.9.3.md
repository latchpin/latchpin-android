# Pixel 7 sensor recovery • 0.9.3-dev

**Passed for Quick Settings interruptions during an armed session.** On December 21, 2026, the maintainer tested build 14 on a physical Pixel 7 running GrapheneOS on Android 17. The same foreground service stayed up through both interruptions. Both cameras and the microphone recovered without restarting monitoring.

The installed debug APK had SHA-256 `2e3dfbe52fc3d9d296c635714651e67a930ac1b67587963216aa29e8d7846308`. The maintainer operated the phone and checked the protected UI and timeline. Read-only Android diagnostics checked service continuity, camera clients, microphone use, permissions and privacy switches. Times below are approximate device-local times. They identify observations, not precise recovery latencies.

## What happened

The initial startup check showed two live views, an active audio graph, the ongoing notification and system privacy indicators. The maintainer manually stopped and restarted during setup. Those separate sessions are excluded from the continuity result.

| Time | Action and observation on the phone | Android diagnostics |
| --- | --- | --- |
| 10:07:28 | Started Front + rear and Microphone. Waited for Monitoring. | Both camera states reached OPEN. |
| 10:07:47 | Blocked Camera access in Quick Settings. Shook the phone while the cameras were blocked. Monitoring continued and the maintainer confirmed the motion event in the timeline. | Camera access was blocked. Microphone use and the ongoing foreground service continued. |
| 10:08:33–58 | Allowed Camera access. Both previews responded to movement and the timeline showed restoration entries. | Camera use resumed. Two Latchpin camera clients were present. |
| 10:09:18 | Blocked Mic access. The phone showed the microphone as unavailable and logged a camera event after movement in view. | Microphone use stopped. Both camera clients remained active. |
| 10:09:45–10:10:16 | Allowed Mic access. After the recovery interval, the maintainer clapped twice and confirmed microphone restoration and a new sound event. | Microphone use resumed alongside both cameras. The same foreground service and ongoing notification remained present. |
| By 10:10:38 | Authenticated Stop succeeded. Restored both system access switches to blocked. | No monitoring service or ongoing monitoring notification, zero Latchpin camera clients and no active microphone use. Camera, microphone and notification grants matched their starting values. |

## Boundaries

The system switches interrupted access while the app retained its permissions. This run did not exercise permission revocation, an isolated lens failure, a CameraX provider crash, recorder death or exhaustion of the automatic retry budget. It does not explain the earlier overnight camera loss. Remote delivery, lock-screen behavior and sustained screen-off operation were outside this check. See the [roadmap](roadmap.md) for follow-up.
