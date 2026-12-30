#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME}"
SDK="$ANDROID_HOME"; BT="$SDK/build-tools/35.0.0"; AND="$SDK/platforms/android-35/android.jar"
OUT="$PWD/out"; mkdir -p "$OUT/classes" "$OUT/dex"
"$BT/aapt2" link -I "$AND" --manifest AndroidManifest.xml -o "$OUT/base.apk"
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -bootclasspath "$AND:$BT/core-lambda-stubs.jar" -d "$OUT/classes" src/uk/co/refereesync/test/PairTest.java
java -m jdk.jartool/sun.tools.jar.Main cf "$OUT/classes.jar" -C "$OUT/classes" .
"$BT/d8" --lib "$AND" --min-api 26 --output "$OUT/dex" "$OUT/classes.jar"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes*.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks ../../HockeyRefereeSync/build/debug.keystore --ks-pass pass:android --key-pass pass:android --out "$OUT/test.apk" "$OUT/aligned.apk"
