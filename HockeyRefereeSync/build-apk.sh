#!/usr/bin/env bash
set -euo pipefail
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
: "${ANDROID_HOME:?`Set ANDROID_HOME to the Android SDK directory`}"
SDK="$ANDROID_HOME"
BT="$SDK/build-tools/35.0.0"
ANDROID="$SDK/platforms/android-35/android.jar"
test -f "$ANDROID" && test -x "$BT/aapt2" || { echo "Install Android SDK platform 35 and build-tools 35.0.0"; exit 1; }
OUT="$PWD/build/manual"
mkdir -p "$OUT"
rm -rf "$OUT/classes" "$OUT/dex"
mkdir -p "$OUT/classes" "$OUT/dex"
python3 - "$PWD/app/src/main/AndroidManifest.xml" "$OUT/AndroidManifest.xml" <<'PY'
import sys
s=open(sys.argv[1]).read().replace('<manifest ', '<manifest package="uk.co.refereesync.prototype" ',1)
# Relative activity names refer to the namespace, not the application ID.
s=s.replace('android:name=".MainActivity"','android:name="uk.co.refereesync.MainActivity"')
open(sys.argv[2],'w').write(s)
PY
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/resources.zip"
"$BT/aapt2" link -I "$ANDROID" --manifest "$OUT/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --version-code 59 --version-name 5.8-goal-classification -o "$OUT/base.apk" "$OUT/resources.zip"
find app/src/main/java -name '*.java' > "$OUT/sources.txt"
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID:$BT/core-lambda-stubs.jar" -classpath "$PWD/libs/zxing-core-3.5.3.jar" -d "$OUT/classes" @"$OUT/sources.txt"
java -m jdk.jartool/sun.tools.jar.Main cf "$OUT/classes.jar" -C "$OUT/classes" .
"$BT/d8" --lib "$ANDROID" --min-api 26 --output "$OUT/dex" "$OUT/classes.jar" "$PWD/libs/zxing-core-3.5.3.jar"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes*.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KEY="$PWD/build/debug.keystore"
if [ ! -f "$KEY" ]; then
  keytool -genkeypair -keystore "$KEY" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=Referee Sync Lab Debug,O=Prototype,C=GB' >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --key-pass pass:android --out "$PWD/build/RefereeSyncLab-debug.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$PWD/build/RefereeSyncLab-debug.apk"
echo "Built build/RefereeSyncLab-debug.apk"
