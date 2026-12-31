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
