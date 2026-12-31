# RefereeSync Lab
Android hockey umpire synchronisation prototype. Source is under `HockeyRefereeSync/`.

The Android two-device workflow builds a debug APK, runs JVM tests, and installs the APK plus a test-only instrumentation APK on two hardware-accelerated Android emulators. It checks Wi-Fi pairing and goal propagation in both directions via the production service. The test does not establish real-world radio range, Bluetooth, camera scanning, or physical-device reliability.

Run locally with JDK 17, Python 3, zip, Android SDK platform 35, build-tools 35.0.0, platform-tools, emulator, an API 35 x86_64 system image and KVM. Set `ANDROID_HOME`. Run `cd HockeyRefereeSync && ./build-apk.sh && ./test-protocol.sh && ./test-wifi-transport.sh`, then from the repository root run `./ci/android-test/build.sh && ./ci/android-test/run-pair.sh`. The CI job creates a disposable debug signing key. Never commit signing keys or pairing codes.

For the Whistle integration boundary and its verified limitations, see [WHISTLE-INTEGRATION.md](WHISTLE-INTEGRATION.md).

## 1.5 nearby linking (Android prototype)

On the first phone choose **Start match**. On the second choose **Find nearby
matches**, then select the match. Both phones display a six-digit linking code.
Compare the codes aloud and choose **Codes match** on both phones. Reject if
they differ. No IP address, password or QR entry is required on this path.

This automatic path currently uses Android DNS-SD on a shared reachable Wi-Fi
network. Wi-Fi client isolation can prevent discovery or connections. Bluetooth
and QR/manual Wi-Fi remain under Advanced connection options; automatic BLE
discovery/transport and seamless automatic re-pairing are not implemented yet.
After a dropped automatic connection, rediscover and confirm a fresh code.
The host remains authoritative under the existing edit-lock rules.

The code is a short authentication string derived from the pinned TLS
certificate and fresh nonces, not a password. The host commits to its nonce
before receiving the client's nonce. The certificate advertised by discovery
is not trusted until the operators compare the displayed code. Both approvals
are required before match data is exchanged. Discovery is unauthenticated and
may show untrusted names. Never confirm mismatching codes.

JVM TLS tests exercise acceptance, rejection and pin mismatch. The Android
pairing workflow additionally tests installed apps with a network endpoint
supplied by the test harness; it does not prove DNS-SD discovery across
physical phones. Test discovery on the actual venue network before use.

## 1.6 automatic nearby linking

Start a match on one phone and find nearby matches on the other. When the
six-digit code appears, compare it on both phones and accept on both. The
normal screen does not expose network addresses, ports, passwords or the
selected route. Android may ask for Nearby devices permission and permission
to make the host discoverable. Declining leaves the local-network path
available. On older Android versions, Bluetooth discovery may also require
location permission.

The automatic coordinator discovers local-network and Bluetooth Classic
RFCOMM candidates, prefers a reachable local route and tries the radio route
when needed. Both use the same application-level authenticated, encrypted
handshake and short-code comparison. Bluetooth uses an insecure RFCOMM socket
only as a byte carrier; match data is protected by the application handshake
and AES-GCM, not by assuming the Bluetooth device name is trustworthy.
Subsequent connections prove possession of the in-memory pairing secret and
use fresh traffic keys. The guest backs off failed routes and can reconnect
without a new code while both app sessions remain alive. A new app session
requires a fresh link. Discovery is untrusted; matching codes must be checked.

Android limits discoverability duration, background discovery and permissions.
A fallback can only work if a usable candidate was discovered or remains
discoverable and in range. Physical radio behaviour and venue network
isolation still need field testing. The custom prototype cryptographic
protocol needs an independent security review before production. Legacy
manual paths remain under Advanced connection options for diagnostics.

## 1.7 physical test guide

On each phone open **Diagnostics → Run tests: physical guide**. Use a
throwaway match. Close the guide to operate the match or Android Quick
Settings, then reopen it to continue. The guide records observed local state
and only enables confirmation when its evidence is present. Mark a step
**Not verified** if it cannot be demonstrated. Compare the two phones' scores
and edit ownership yourself before confirming. The guide does not toggle
radios or certify physical conditions.

**Share physical test report** prepares a text attachment containing the
local step results, timestamped state changes and a bounded, redacted excerpt
of protocol/nearby diagnostics since the test began. Android's share sheet
lets the operator choose the destination; **Copy physical test report** can
be pasted into a conversation instead. No report is uploaded automatically.
Export one report from each phone. Restarting the guide replaces its local
report after confirmation.

### Short corners (v2.6)
Use Short corner · Home or Away to record a penalty corner award. It appears
in the match log and shared report, syncs to the other referee and can be
undone. It does not change the score or automatically stop the clock. Record
a goal separately if scored. Both devices must run the same protocol version.

### Period display (v2.7)
The main clock shows time remaining in the current period; total match time
is shown smaller below. Between periods the lab displays a two-minute interval,
or ten minutes at halfway in an even-period format. Advance manually with Next
period; the match clock does not start automatically. Team actions appear in
paired Home (left) and Away (right) buttons. The match log displays local time.

### Match timeline and short corners (v3.2)
The log and shared report use Clock Time (local wall time), Match Time
(total playing time), Period Time (elapsed in that period), and Action.
Older records without a wall timestamp show a dash rather than an invented time.
Short corner awards are logged and show a separate 40-second preparation
countdown below the match clock. Corner taken ends it; Corner re-award records
a re-award without starting another countdown. Match time is controlled
separately by the umpire. The 40-second default reflects FIH outdoor tournament
regulations, which may not apply to every competition.
