# Referee Sync Lab 1.2 diagnostics
Install the same APK on both phones. Use Start new host match (Wi-Fi) on A, then Show Wi-Fi QR; on B use Scan Wi-Fi QR. If B is a host, switch to join another host first. Both must be on a reachable Wi-Fi LAN.

Diagnostics > Open live diagnostics now offers Copy and Share text, avoiding the document picker. Paste into a private chat or share to yourself. The last 45,000 characters are included. No pairing secrets are intentionally logged. After a failed attempt, copy from both phones. The status line now identifies network selection, socket binding, TCP or TLS failures.

## Verification
./test-wifi-transport.sh runs two production WifiLink instances and production TLS, framing and Session code over real OS TCP loopback sockets. It checks wrong-secret rejection, handshake, bidirectional goals, edit lock and reconnect. Android network binding, Handler and Keystore are substituted with JVM test adapters. This is NOT a physical Android test or a Wi-Fi radio test.
./test-protocol.sh and the APK build also pass. The user-requested cold service start clears saved match data; diagnostics remain. Prototype only.
