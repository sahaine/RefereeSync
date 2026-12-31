#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/wifi-transport-test
SRC=app/src/main/java/uk/co/refereesync
OUT=build/wifi-transport-test
if [ ! -f "$OUT/test.p12" ]; then
 keytool -genkeypair -alias test -keyalg EC -groupname secp256r1 -storetype PKCS12 -keystore "$OUT/test.p12" -storepass testpass -keypass testpass -dname CN=RefereeSyncTest -validity 30 >/dev/null 2>&1
fi
find tests/transport-stubs -name '*.java' > "$OUT/sources.txt"
for f in Wire IncidentDetails CornerDetails MatchState Session PacketCodec CompactFrames StreamGuard BoundedWriter LanAuth TlsChannel PairingCode PairingGate AutoTls MatchTransport WifiLink; do echo "$SRC/$f.java" >> "$OUT/sources.txt"; done
echo tests/WifiTransportIntegrationTest.java >> "$OUT/sources.txt"
java -m jdk.compiler/com.sun.tools.javac.Main -d "$OUT" @"$OUT/sources.txt"
java -Dtest.keystore="$OUT/test.p12" -cp "$OUT" WifiTransportIntegrationTest
