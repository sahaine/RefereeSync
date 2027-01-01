#!/usr/bin/env bash
set -euo pipefail
ADB="$ANDROID_HOME/platform-tools/adb"
APP=uk.co.refereesync.prototype
TEST=uk.co.refereesync.test/uk.co.refereesync.test.PairTest
OUT="${RUNNER_TEMP:-/tmp}/refsync-captures"
mkdir -p "$OUT"
cleanup(){ "$ADB" shell am force-stop "$APP" >/dev/null 2>&1 || true; "$ADB" shell wm size reset >/dev/null 2>&1 || true; "$ADB" shell wm density reset >/dev/null 2>&1 || true; }
trap cleanup EXIT
"$ADB" install -r HockeyRefereeSync/app/build/outputs/apk/debug/app-debug.apk >/dev/null
"$ADB" install -r ci/android-test/out/test.apk >/dev/null
"$ADB" shell pm grant "$APP" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
capture(){
 local name="$1" size="$2" density="$3" active="$4"
 "$ADB" shell am force-stop "$APP" >/dev/null
 "$ADB" shell pm clear "$APP" >/dev/null
 "$ADB" shell wm size "$size" >/dev/null
 "$ADB" shell wm density "$density" >/dev/null
 sleep 3
 "$ADB" shell am instrument -w -r -e role preview -e active "$active" "$TEST" >"${RUNNER_TEMP:-/tmp}/preview-$name.log" 2>&1 &
 local pid=$! ready=0
 for i in $(seq 1 100); do
   if grep -q 'INSTRUMENTATION_STATUS: previewReady=' "${RUNNER_TEMP:-/tmp}/preview-$name.log"; then ready=1;break;fi
   kill -0 "$pid" 2>/dev/null || break
   sleep 1
 done
 if [[ "$ready" != 1 ]]; then
   grep -E 'INSTRUMENTATION_RESULT: result=' "${RUNNER_TEMP:-/tmp}/preview-$name.log" || true
   echo "Preview failed"; return 1
 fi
 "$ADB" exec-out screencap -p > "$OUT/$name.png"
 wait "$pid"
 grep -q 'result=PASS preview' "${RUNNER_TEMP:-/tmp}/preview-$name.log"
}
capture idle-phone 1080x1920 420 false
capture active-compact 720x1280 320 true
test -s "$OUT/idle-phone.png";test -s "$OUT/active-compact.png"
