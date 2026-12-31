# RefereeSync internet relay
Cloudflare Worker + SQLite-backed Durable Objects. The relay forwards the encrypted
RefereeSync handshake and frames only; it does not persist match events. A room
and its credential hashes expire seven days after creation, not seven days after
last use. A Durable Object alarm closes sockets and deletes room storage. The
phone's local match log is unaffected. Cloudflare operational logs and account
billing records are subject to Cloudflare retention policies, not this alarm.

Bindings: ROOMS -> Room; RATES -> RateGate. Both use SQLite storage.
Do not log request headers, room codes, keys or match frames. Configure the
Worker's workers.dev route or a custom HTTPS domain. The Android client needs
the HTTPS base URL. Room codes are 128-bit secrets, shared privately; the
operators must also compare the short end-to-end linking code.

## Deployment and usage

The pilot endpoint is https://refereesync.flaretraining.co.uk . The Worker is
named `refereesync-relay`. The application uses this HTTPS origin by default.
Start a match, then choose **Share via internet** while it is not connected.
Show the internet QR or copy its private code. On the second phone choose
**Scan linking QR** or **Link with internet code** and compare the short
linking code on both phones. Both must accept. Internet reconnection is automatic
within the same room while the app service remains alive. Switching between a
live nearby link and the internet relay is not automatic in this prototype.

The relay is not a cloud backup: match events and the authoritative journal stay
on the devices. The room code and credential hashes are removed at the
seven-day deadline; Cloudflare may retain platform-level operational records.
If a room expires, create a new one. Do not publish the linking QR/code.

Run `node --test relay/worker.test.mjs` for expiry and rate-limit checks.
`relay/smoke.py` optionally tests the deployed WebSocket relay (Python
websockets and curl required). `tests/InternetRelayLiveTest.java` exercises
the real Java WebSocket and encrypted handshake against the live relay.
