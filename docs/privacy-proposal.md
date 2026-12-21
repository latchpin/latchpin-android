# First run and privacy in 0.9.2-dev

First launch after installation or upgrade shows a short notice. Continue opens the dashboard without starting monitoring. Existing settings and deliveries survive an upgrade. Review saved destinations before starting. The privacy policy and bundled licenses are available offline in Settings.

To start, first configure an Android screen lock. Both Stop actions and retention changes use Android authentication. Latchpin never receives a PIN. Android and safety shutdowns can still end monitoring.

SQLCipher encrypts the local event history and delivery queue. Retention defaults to forever. Choose 24 hours, 7, 30, 90 or 365 days to expire older entries automatically at startup, on change and hourly while monitoring. The current session is protected until it ends. Pending and failed deliveries can preserve their events and closing markers indefinitely. History and shared preferences are excluded from Android backup and device transfer. Starting a new history after key loss leaves old encrypted files in place, with separate pending jobs. Readable histories tracked by 0.9.2 are subject to retention. Inaccessible histories cannot be pruned. Key loss, uninstall or clearing storage can permanently remove access.

## Privacy policy summary

**We collect no data from the Latchpin app. We never will.** Latchpin does not phone home. We do not operate a collection server, track usage, serve ads or receive automatic crash reports.

**On your phone.** Latchpin processes the inputs you enable and stores an event history and delivery information locally. Local monitoring works without an account or an internet connection. Latchpin reads Android’s network status without contacting a test server.

**When you choose to share.** Matrix sign-in, verification and remote alerts contact the services you select. Alerts can include your sensor name, timestamps, device status and, if you enable them, photos and audio. Matrix encrypts alert content end to end. Its servers can still see metadata such as timing and account identifiers. Your ntfy server can read the messages and files you send. Those services have their own policies.

**Storage problems.** When armed, Latchpin attempts a text-only stop warning to each configured alert destination if local logging fails. Remote warnings use the configured transport and never contain attachments.

**Copies.** Stopping monitoring ends capture. Completed attachments may remain in memory or notifications. Copies already delivered to a server or recipient cannot be recalled by Latchpin.

See the [public privacy policy](../PRIVACY.md) and [security contact](../SECURITY.md). Verify the no-callback commitment against the production build and dependencies before 1.0.
