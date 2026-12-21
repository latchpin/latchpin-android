# Latchpin privacy policy

Effective December 21, 2026

**We collect no data from the Latchpin app. We never will.** We do not operate a collection server or use ads, analytics, automatic crash reports or developer callbacks.

## On your phone

You start monitoring yourself. Latchpin uses motion and power readings, and can use the cameras and microphone you choose. It checks Android’s network status without contacting a test server. Local monitoring works offline. Android handles device authentication. Latchpin never receives your PIN or biometric data.

The event log and delivery records are encrypted on the phone. History is kept indefinitely by default. Automatic expiry is optional. Active monitoring and unresolved alerts can extend retention. Older encrypted histories may remain if you switch histories. Android backup and device transfer exclude database files and private preferences. Clearing storage, uninstalling or losing keys can make history unrecoverable.

Stop clears live previews and incomplete recordings. Completed alert media may remain in memory, in notifications and on recipients’ devices. Latchpin writes camera and recorder status and errors to Android’s system log. These entries contain no images or audio. They can appear in a bug report you share. Latchpin does not send those logs to us.

## When you enable alerts

Remote services receive the information required to handle the options you choose. Matrix sign-in and verification contact the relevant account services. Alerts can include a sensor name, time, measurements, monitoring and connection status, battery level and sensor availability. Enabled destinations also receive lifecycle and signal updates. A storage failure can trigger a text-only warning.

Optional photos and 30-second audio clips can reveal private activity. If enabled, heartbeat attachments can be sent even without an event. Matrix encrypts alert content and attachments end to end. Matrix servers can see metadata such as timing and account identifiers. Your ntfy server can read messages and attachments. Those services have their own policies. Latchpin cannot recall copies already sent.

## Contact

Contact the maintainer through [GitHub Issues](https://github.com/latchpin/latchpin-android/issues). Posts are public. Please leave out personal data, recordings, credentials and raw device logs. See [security reporting](SECURITY.md) for sensitive concerns.
