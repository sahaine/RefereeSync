#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Set ANDROID_HOME}"
ADB="$ANDROID_HOME/platform-tools/adb"; EMU="$ANDROID_HOME/emulator/emulator"
AVD="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
export ANDROID_AVD_HOME="${RUNNER_TEMP:-/tmp}/refereesync-qr-avds"
mkdir -p "$ANDROID_AVD_HOME"
TMP=$(mktemp -d "${RUNNER_TEMP:-/tmp}/refereesync-qr.XXXXXX")
pa="";pb="";host=""
cleanup(){
 for pid in "$host" "$pa" "$pb"; do [[ -z "$pid" ]] || kill "$pid" 2>/dev/null || true; done
 rm -rf -- "$TMP"
}
trap cleanup EXIT
for n in QrA QrB; do echo no | "$AVD" create avd --force --name "$n" --package "system-images;android-35;default;x86_64"; done
"$ADB" start-server
boot(){
 local dev=$1
 timeout 600 "$ADB" -s "$dev" wait-for-device
 for i in $(seq 1 120); do
  if [[ $("$ADB" -s "$dev" shell getprop sys.boot_completed | tr -d '\r') == 1 ]] &&
    "$ADB" -s "$dev" shell pm path android 2>/dev/null | grep -q '^package:'; then
    "$ADB" -s "$dev" shell input keyevent 82
    "$ADB" -s "$dev" shell svc wifi enable
    for w in $(seq 1 60); do
     if "$ADB" -s "$dev" shell ip -4 addr show wlan0 | grep -q 'inet '; then break; fi
     sleep 2
    done
    "$ADB" -s "$dev" install -r HockeyRefereeSync/build/RefereeSyncLab-debug.apk
    "$ADB" -s "$dev" install -r ci/android-test/out/test.apk
    return 0
  fi
  sleep 5
 done
 echo "Boot timeout $dev"; return 1
}
"$EMU" -avd QrA -port 5558 -accel on -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader -memory 2048 > "$TMP/a.log" 2>&1 & pa=$!
boot emulator-5558
ip=""
for i in $(seq 1 60); do
 ip=$("$ADB" -s emulator-5558 shell ip -4 addr show wlan0 | sed -n 's/.*inet \([0-9.]*\)\/.*/\1/p' | tr -d '\r' | head -1)
 [[ "$ip" =~ ^[0-9.]+$ ]] && break
 sleep 2
done
[[ "$ip" =~ ^[0-9.]+$ ]] || { echo "Host Wi-Fi address unavailable after waiting"; exit 1; }
"$ADB" -s emulator-5558 shell am instrument -w -r -e role qrhost uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/host" 2>&1 & host=$!
code=""
for i in $(seq 1 120); do
 code=$(sed -n 's/^INSTRUMENTATION_STATUS: pairCode=\([0-9A-F]*\).*/\1/p' "$TMP/host" | tr -d '\r' | head -1)
 [[ ${#code} == 64 ]] && break
 kill -0 "$host" 2>/dev/null || { echo "QR host failed before listening"; exit 1; }
 sleep 2
done
[[ ${#code} == 64 ]] || { echo "QR host timeout"; exit 1; }
# Produce the production QR payload, without printing its secret.
mkdir -p "$TMP/classes"
CP="HockeyRefereeSync/build/protocol-test:HockeyRefereeSync/libs/zxing-core-3.5.3.jar"
java -m jdk.compiler/com.sun.tools.javac.Main -cp "$CP" -d "$TMP/classes" ci/android-test/MakeQr.java
image_code="$code"
if [[ "${QR_CALIBRATION:-0}" == 1 ]]; then image_code=$(printf '0%.0s' $(seq 1 64)); fi
PAIR_IP="$ip" PAIR_CODE="$image_code" java -Djava.awt.headless=true -cp "$TMP/classes:$CP" MakeQr "$TMP/pair.png"
unset code image_code
"$EMU" -avd QrB -port 5560 -accel on -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader -memory 2048 -camera-back "imagefile:$TMP/pair.png" > "$TMP/b.log" 2>&1 & pb=$!
boot emulator-5560
# The guest opens the actual camera intent, captures and confirms the photo.
if [[ "${QR_CALIBRATION:-0}" == 1 ]]; then
 timeout 180 "$ADB" -s emulator-5560 shell am instrument -w -r -e role qrcal uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/cal" 2>&1 || true
 grep -E 'INSTRUMENTATION_(RESULT|CODE):|cameraStage=| QR ' "$TMP/cal" | tr -d '\r' || true
 "$ADB" -s emulator-5560 pull /sdcard/Android/data/uk.co.refereesync.prototype/files/qr-calibration.jpg ci/android-test/out/qr-calibration.jpg || true
 exit 0
fi
rc=0
timeout 180 "$ADB" -s emulator-5560 shell am instrument -w -r -e role qrguest uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/guest" 2>&1 || rc=$?
grep -E 'INSTRUMENTATION_(RESULT|CODE):|cameraStage=| QR ' "$TMP/guest" | tr -d '\r' || true
if [[ "$rc" != 0 ]]; then echo "Camera instrumentation exited $rc"; exit 1; fi
wait "$host" || true
grep -E 'INSTRUMENTATION_(RESULT|CODE):|cameraStage=' "$TMP/host" "$TMP/guest" | tr -d '\r' || true
grep -q 'result=PASS qrhost' "$TMP/host" && grep -q 'result=PASS qrguest' "$TMP/guest" || { echo "Camera QR pairing test failed"; exit 1; }
echo "PASS: camera capture, QR decode, Wi-Fi pairing and bidirectional goals"
