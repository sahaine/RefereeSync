#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Set ANDROID_HOME}"
ADB="$ANDROID_HOME/platform-tools/adb"
EMU="$ANDROID_HOME/emulator/emulator"
AVDMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
export ANDROID_AVD_HOME="${RUNNER_TEMP:-/tmp}/refereesync-avds"
mkdir -p "$ANDROID_AVD_HOME"
TMP=$(mktemp -d "${RUNNER_TEMP:-/tmp}/refereesync-test.XXXXXX")
pa=""; pb=""; host=""; cutout_overlay=""
cleanup() {
  local rc=$?
  if [[ $rc -ne 0 ]]; then
    echo "Instrumentation failure summary (pairing secrets withheld):"
    for f in host guest ah ag nh ng field seed reset; do
      if [[ -f "$TMP/$f" ]]; then
        echo "--- $f"
        grep -E '^INSTRUMENTATION_RESULT: result=|^INSTRUMENTATION_STATUS: (stage|fieldStage|bindError)=' "$TMP/$f" | cut -c1-500 || true
      fi
    done
  fi
  if [[ -n "$cutout_overlay" ]]; then
    "$ADB" -s emulator-5556 shell cmd overlay disable --user 0 "$cutout_overlay" >/dev/null 2>&1 || true
  fi
  [[ -z "$host" ]] || kill "$host" 2>/dev/null || true
  [[ -z "$pa" ]] || kill "$pa" 2>/dev/null || true
  [[ -z "$pb" ]] || kill "$pb" 2>/dev/null || true
  rm -rf -- "$TMP"
}
trap cleanup EXIT
for name in RefA RefB; do
  echo no | "$AVDMANAGER" create avd --force --name "$name" --package "system-images;android-35;default;x86_64"
done
"$ADB" start-server
"$EMU" -avd RefA -port 5554 -accel on -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader -memory 2048 > "$TMP/a.log" 2>&1 & pa=$!
"$EMU" -avd RefB -port 5556 -accel on -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -gpu swiftshader -memory 2048 > "$TMP/b.log" 2>&1 & pb=$!
boot() {
 local dev=$1
 timeout 600 "$ADB" -s "$dev" wait-for-device
 for i in $(seq 1 120); do
  if [[ $("$ADB" -s "$dev" shell getprop sys.boot_completed | tr -d '\r') == 1 ]] &&
     "$ADB" -s "$dev" shell pm path android 2>/dev/null | grep -q '^package:'; then
   "$ADB" -s "$dev" shell input keyevent 82
   return 0
  fi
  sleep 5
 done
 echo "Boot timeout: $dev" >&2; return 1
}
boot emulator-5554
boot emulator-5556
for dev in emulator-5554 emulator-5556; do
 "$ADB" -s "$dev" install -r HockeyRefereeSync/build/RefereeSyncLab-debug.apk
 "$ADB" -s "$dev" install -r ci/android-test/out/test.apk
 "$ADB" -s "$dev" shell pm grant uk.co.refereesync.prototype android.permission.POST_NOTIFICATIONS || true
done
# Android may report boot completed before the virtual Wi-Fi interface has
# obtained its address. Wait for it instead of racing the network service.
ip=""
"$ADB" -s emulator-5554 shell svc wifi enable >/dev/null 2>&1 || true
for i in $(seq 1 45); do
 ip=$("$ADB" -s emulator-5554 shell ip -4 addr show wlan0 2>/dev/null | sed -n 's/.*inet \([0-9.]*\)\/.*/\1/p' | tr -d '\r' | head -1 || true)
 [[ "$ip" =~ ^[0-9.]+$ ]] && break
 sleep 2
done
[[ "$ip" =~ ^[0-9.]+$ ]] || { echo "Host Wi-Fi address unavailable after network readiness wait"; exit 1; }
"$ADB" -s emulator-5554 shell am instrument -w -r -e role host uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/host" 2>&1 & host=$!
code=""
for i in $(seq 1 120); do
 code=$(sed -n 's/^INSTRUMENTATION_STATUS: pairCode=\([0-9A-F]*\).*/\1/p' "$TMP/host" | tr -d '\r' | head -1)
 [[ ${#code} == 64 ]] && break
 if ! kill -0 "$host" 2>/dev/null; then echo "Host instrumentation ended before listening"; exit 1; fi
 sleep 2
done
[[ ${#code} == 64 ]] || { echo "Host did not start listening"; exit 1; }
echo "Emulator Wi-Fi addresses and routes:"
for dev in emulator-5554 emulator-5556; do
 echo "$dev"
 "$ADB" -s "$dev" shell ip -4 addr show wlan0 || true
 "$ADB" -s "$dev" shell ip route get "$ip" || true
done
if timeout 8 "$ADB" -s emulator-5556 shell "echo | nc -w 3 $ip 38942" >/dev/null 2>&1; then
 echo "Direct virtual Wi-Fi TCP probe succeeded"
else
 echo "Direct virtual Wi-Fi TCP probe failed; testing emulator port redirection"
 "$ADB" -s emulator-5554 emu redir add tcp:38942:38942
 ip=10.0.2.2
fi
# Never print or upload the ephemeral pairing secret.
timeout 240 "$ADB" -s emulator-5556 shell am instrument -w -r -e role guest -e code "$code" -e ip "$ip" uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/guest" 2>&1 || {
 unset code
 for dev in emulator-5554 emulator-5556; do
  echo "Android runtime errors on $dev:"
  "$ADB" -s "$dev" logcat -d -s AndroidRuntime:E | tail -70 || true
 done
 echo "Guest instrumentation timed out or failed"; exit 1;
}
unset code
# Kill the actual guest app process; host must lose the live match link.
"$ADB" -s emulator-5556 shell am force-stop uk.co.refereesync.prototype
wait "$host" || true
grep -E 'INSTRUMENTATION_(RESULT|CODE):| WIFI ' "$TMP/host" "$TMP/guest" | tr -d '\r' || true
grep -q 'result=PASS host' "$TMP/host" && grep -q 'result=PASS guest' "$TMP/guest" || { echo "Two-device test failed"; exit 1; }
echo "PASS: installed Android services paired and exchanged goals in both directions"
# Isolate independent test scenarios without changing production recovery.
for dev in emulator-5554 emulator-5556; do "$ADB" -s "$dev" shell pm clear uk.co.refereesync.prototype >/dev/null; done
# Exercise the new short-code protocol on the installed apps. The emulator
# networks may be isolated, so reuse the same verified TCP redirection.
"$ADB" -s emulator-5554 shell am instrument -w -r -e role autohost uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/ah" 2>&1 & host=$!
pin=""
for i in $(seq 1 120); do
 pin=$(sed -n 's/^INSTRUMENTATION_STATUS: publicPin=\([0-9A-F]*\).*/\1/p' "$TMP/ah" | tr -d '\r' | head -1)
 [[ ${#pin} == 32 ]] && break
 if ! kill -0 "$host" 2>/dev/null; then echo "Automatic host failed"; exit 1; fi
 sleep 2
done
[[ ${#pin} == 32 ]] || { echo "Automatic host timed out"; exit 1; }
timeout 240 "$ADB" -s emulator-5556 shell am instrument -w -r -e role autoguest -e pin "$pin" -e ip "$ip" uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/ag" 2>&1
wait "$host" || true
a=$(sed -n 's/^INSTRUMENTATION_STATUS: linkCode=\([0-9]*\).*/\1/p' "$TMP/ah" | tr -d '\r' | head -1)
b=$(sed -n 's/^INSTRUMENTATION_STATUS: linkCode=\([0-9]*\).*/\1/p' "$TMP/ag" | tr -d '\r' | head -1)
[[ ${#a} == 6 && "$a" == "$b" ]] || { echo "Link codes did not match"; exit 1; }
grep -q 'result=PASS autohost' "$TMP/ah" && grep -q 'result=PASS autoguest' "$TMP/ag" || { echo "Automatic pairing failed"; exit 1; }
unset pin a b
echo "PASS: installed apps confirmed matching short codes and exchanged goals"
for dev in emulator-5554 emulator-5556; do "$ADB" -s "$dev" shell pm clear uk.co.refereesync.prototype >/dev/null; done
# Transport-independent handshake on the installed apps. The test injects a
# loopback route because the two emulator radios do not share a real LAN.
"$ADB" -s emulator-5554 shell am instrument -w -r -e role nearhost uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/nh" 2>&1 & host=$!
nearid=""
for i in $(seq 1 120); do
 nearid=$(sed -n 's/^INSTRUMENTATION_STATUS: nearId=\([0-9A-F]*\).*/\1/p' "$TMP/nh" | tr -d '\r' | head -1)
 [[ ${#nearid} == 32 ]] && break
 if ! kill -0 "$host" 2>/dev/null; then echo "Nearby host failed"; exit 1; fi
 sleep 2
done
[[ ${#nearid} == 32 ]] || { echo "Nearby host timed out"; exit 1; }
nearip="$ip"
if [[ "$nearip" == "10.0.2.2" ]] || ! timeout 8 "$ADB" -s emulator-5556 shell "echo | nc -w 3 $nearip 38943" >/dev/null 2>&1; then
 "$ADB" -s emulator-5554 emu redir add tcp:38943:38943
 nearip=10.0.2.2
fi
timeout 150 "$ADB" -s emulator-5556 shell am instrument -w -r -e role nearguest -e id "$nearid" -e ip "$nearip" uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/ng" 2>&1 || {
 grep -E '^INSTRUMENTATION_(RESULT: result=|STATUS: fieldStage=)' "$TMP/nh" "$TMP/ng" | cut -c1-350 || true
 echo "Nearby guest instrumentation timed out"; exit 1;
}
wait "$host" || true
a=$(sed -n 's/^INSTRUMENTATION_STATUS: nearCode=\([0-9]*\).*/\1/p' "$TMP/nh" | tr -d '\r' | head -1)
b=$(sed -n 's/^INSTRUMENTATION_STATUS: nearCode=\([0-9]*\).*/\1/p' "$TMP/ng" | tr -d '\r' | head -1)
[[ ${#a} == 6 && "$a" == "$b" ]] || {
 grep -E '^INSTRUMENTATION_(RESULT: result=|STATUS: fieldStage=)' "$TMP/nh" "$TMP/ng" | cut -c1-350 || true
 echo "Nearby codes missing or differ (values withheld)"; exit 1;
}
grep -q 'result=PASS nearhost' "$TMP/nh" && grep -q 'result=PASS nearguest' "$TMP/ng" || {
 grep -E '^INSTRUMENTATION_RESULT: result=' "$TMP/nh" "$TMP/ng" | cut -c1-350 || true
 grep -E '^INSTRUMENTATION_STATUS: fieldStage=' "$TMP/nh" "$TMP/ng" | cut -c1-350 || true
 echo "Nearby test failed"; exit 1;
}
unset nearid a b
echo "PASS: nearby link, same operator code and bidirectional goals"
# Verify diagnostic controls are hidden from the operator screen.
"$ADB" -s emulator-5554 shell am force-stop uk.co.refereesync.prototype
"$ADB" -s emulator-5554 shell pm clear uk.co.refereesync.prototype >/dev/null
timeout 60 "$ADB" -s emulator-5554 shell am instrument -w -r -e role field uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/field" 2>&1 || {
 grep -E '^INSTRUMENTATION_RESULT: result=' "$TMP/field" | cut -c1-350 || true
 echo "Diagnostics visibility test timed out"; exit 1;
}
grep -q 'result=PASS field' "$TMP/field" || {
 grep -E '^INSTRUMENTATION_RESULT: result=' "$TMP/field" | cut -c1-350 || true
 echo "Diagnostics visibility test failed"; exit 1;
}
echo "PASS: diagnostics controls hidden"
# Seed a durable match on the host before testing actual process recovery.
"$ADB" -s emulator-5554 shell am instrument -w -r -e role seed-recovery uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/seed" 2>&1
grep -q 'result=PASS seed-recovery' "$TMP/seed" || { echo "Recovery seed failed"; exit 1; }
for dev in emulator-5554 emulator-5556; do
 "$ADB" -s "$dev" shell am force-stop uk.co.refereesync.prototype
 timeout 55 "$ADB" -s "$dev" shell am instrument -w -r -e role reset uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/reset" 2>&1 || {
  grep -E '^INSTRUMENTATION_(RESULT: result=|STATUS: bindError=)' "$TMP/reset" | cut -c1-350 || true
  echo "Cold-start instrumentation timed out or failed on $dev"; exit 1;
 }
 grep -q 'result=PASS reset' "$TMP/reset" || {
  grep -E '^INSTRUMENTATION_(RESULT: result=|STATUS: bindError=)' "$TMP/reset" | cut -c1-350 || true
  echo "Cold-start reset failed on $dev"; exit 1;
 }
 echo "PASS cold-start recovery $dev"
done

# Test pinned-header insets with an emulated camera hole when the system image
# provides the AOSP overlay. Do not treat an unavailable overlay as a pass.
overlay=com.android.internal.display.cutout.emulation.hole
if "$ADB" -s emulator-5556 shell cmd overlay list --user 0 | tr -d '\r' | grep -Fq "$overlay"; then
 cutout_overlay="$overlay"
 "$ADB" -s emulator-5556 shell cmd overlay enable --user 0 "$overlay"
 sleep 5
 "$ADB" -s emulator-5556 shell am force-stop uk.co.refereesync.prototype
 timeout 70 "$ADB" -s emulator-5556 shell am instrument -w -r -e role safearea -e requireCutout true uk.co.refereesync.test/uk.co.refereesync.test.PairTest > "$TMP/safearea" 2>&1 || {
  grep -E '^INSTRUMENTATION_RESULT: result=' "$TMP/safearea" | cut -c1-350 || true
  echo "Cutout instrumentation timed out"; exit 1;
 }
 grep -q 'result=PASS safearea' "$TMP/safearea" || {
  grep -E '^INSTRUMENTATION_RESULT: result=' "$TMP/safearea" | cut -c1-350 || true
  echo "Cutout safe-area test failed"; exit 1;
 }
 echo "PASS: pinned header respects emulated camera cutout"
else
 echo "SKIP: camera cutout overlay unavailable on emulator"
fi
