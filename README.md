# RefereeSync Lab
Android hockey umpire synchronisation prototype. Source is under `HockeyRefereeSync/`.

The Android two-device workflow builds a debug APK, runs JVM tests, and installs the APK plus a test-only instrumentation APK on two hardware-accelerated Android emulators. It checks Wi-Fi pairing and goal propagation in both directions via the production service. The test does not establish real-world radio range, Bluetooth, camera scanning, or physical-device reliability.

Run locally with JDK 17, Python 3, zip, Android SDK platform 35, build-tools 35.0.0, platform-tools, emulator, an API 35 x86_64 system image and KVM. Set `ANDROID_HOME`. Run `cd HockeyRefereeSync && ./build-apk.sh && ./test-protocol.sh && ./test-wifi-transport.sh`, then from the repository root run `./ci/android-test/build.sh && ./ci/android-test/run-pair.sh`. The CI job creates a disposable debug signing key. Never commit signing keys or pairing codes.

For the Whistle integration boundary and its verified limitations, see [WHISTLE-INTEGRATION.md](WHISTLE-INTEGRATION.md).
