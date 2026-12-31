#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/protocol-test
SRC=app/src/main/java/uk/co/refereesync
java -m jdk.compiler/com.sun.tools.javac.Main -d build/protocol-test \
  "$SRC/Wire.java" "$SRC/MatchLogExport.java" "$SRC/IncidentDetails.java" "$SRC/CornerDetails.java" "$SRC/MatchState.java" "$SRC/Session.java" "$SRC/Outage.java" "$SRC/LanAuth.java" "$SRC/ScenarioSuite.java" "$SRC/PacketCodec.java" "$SRC/CompactFrames.java" "$SRC/StreamGuard.java" "$SRC/RetryBudget.java" "$SRC/TlsChannel.java" "$SRC/JournalStore.java" "$SRC/BoundedWriter.java" "$SRC/MatchStore.java" \
  tests/ProtocolTest.java tests/TcpIntegrationTest.java tests/ScenarioRunner.java tests/SocketFailureTest.java tests/BandwidthBenchmark.java tests/CodecTest.java tests/HardeningTest.java tests/DurableFaultTest.java tests/SecureChannel.java tests/ArchitectureTest.java tests/TlsIntegrationTest.java tests/TransferBenchmark.java tests/CompactFramesTest.java tests/CompactBenchmark.java tests/SafetyRegressionTest.java
java -cp build/protocol-test SafetyRegressionTest
java -cp build/protocol-test CompactFramesTest
java -cp build/protocol-test ArchitectureTest
if [ ! -f build/protocol-test/tls-test.p12 ]; then
  keytool -genkeypair -alias test -keyalg EC -groupname secp256r1 -storetype PKCS12 -keystore build/protocol-test/tls-test.p12 -storepass testpass -keypass testpass -dname CN=RefereeSyncTest -validity 30 >/dev/null 2>&1
fi
java -cp build/protocol-test TlsIntegrationTest build/protocol-test/tls-test.p12
java -cp build/protocol-test HardeningTest
java -cp build/protocol-test DurableFaultTest
java -cp build/protocol-test ProtocolTest
java -cp build/protocol-test TcpIntegrationTest
java -cp build/protocol-test SocketFailureTest
java -cp build/protocol-test CodecTest
java -cp build/protocol-test ScenarioRunner "${1:-}"
java -cp build/protocol-test BandwidthBenchmark

java -cp build/protocol-test TransferBenchmark

java -cp build/protocol-test CompactBenchmark
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test:libs/zxing-core-3.5.3.jar -d build/protocol-test "$SRC/PairingQr.java" tests/PairingQrTest.java
java -cp build/protocol-test:libs/zxing-core-3.5.3.jar PairingQrTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/PairingInput.java" tests/PairingInputTest.java
java -cp build/protocol-test PairingInputTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/integration/MatchSnapshot.java" "$SRC/integration/WhistleMatchAdapter.java" tests/WhistleAdapterTest.java
java -cp build/protocol-test WhistleAdapterTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/PairingCode.java" "$SRC/PairingGate.java" "$SRC/AutoTls.java" tests/AutoPairTest.java
java -cp build/protocol-test uk.co.refereesync.AutoPairTest build/protocol-test/tls-test.p12
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/TransportPolicy.java" "$SRC/SecureFrames.java" "$SRC/LinkHandshake.java" tests/NearbyProtocolTest.java
java -cp build/protocol-test uk.co.refereesync.NearbyProtocolTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/FieldRun.java" tests/FieldRunTest.java
java -cp build/protocol-test uk.co.refereesync.FieldRunTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/ConnectionRoute.java" tests/ConnectionRouteTest.java
java -cp build/protocol-test uk.co.refereesync.ConnectionRouteTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/GuestClockTest.java
java -cp build/protocol-test GuestClockTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/ClockHistoryTest.java
java -cp build/protocol-test ClockHistoryTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/HockeyMatchTest.java
java -cp build/protocol-test HockeyMatchTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/WirePackingTest.java tests/WireSizeReport.java tests/RadioRecoveryTest.java
java -cp build/protocol-test WirePackingTest
java -cp build/protocol-test uk.co.refereesync.RadioRecoveryTest
java -cp build/protocol-test WireSizeReport
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/FailoverStreamTest.java
java -cp build/protocol-test uk.co.refereesync.FailoverStreamTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/ReconnectTimingTest.java
java -cp build/protocol-test ReconnectTimingTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/PlayerPromptTest.java
java -cp build/protocol-test PlayerPromptTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/MatchLogExportTest.java
java -cp build/protocol-test MatchLogExportTest

java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/ShortCornerTest.java
java -cp build/protocol-test ShortCornerTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/IntervalClockTest.java
java -cp build/protocol-test IntervalClockTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/TimelineCornerTest.java
java -cp build/protocol-test TimelineCornerTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/SharedEndTest.java
java -cp build/protocol-test SharedEndTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/RelayWebSocket.java" tests/RelayProxyTest.java tests/InternetRelayLiveTest.java
java -cp build/protocol-test uk.co.refereesync.RelayProxyTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/GoalClassificationTest.java
java -cp build/protocol-test GoalClassificationTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/MatchAlerts.java" tests/MatchAlertsTest.java
java -cp build/protocol-test uk.co.refereesync.MatchAlertsTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/RapidGoalTest.java
java -cp build/protocol-test RapidGoalTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/PlayerPromptPolicy.java" tests/PlayerPromptPolicyTest.java
java -cp build/protocol-test PlayerPromptPolicyTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/MatchArchive.java" tests/RestartRecoveryTest.java
java -cp build/protocol-test uk.co.refereesync.RestartRecoveryTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/MatchPresentation.java" tests/MatchPresentationTest.java
java -cp build/protocol-test MatchPresentationTest

java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/PenaltyDisplay.java" tests/PenaltyDisplayTest.java
java -cp build/protocol-test PenaltyDisplayTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/WearFrame.java" "$SRC/WearFrames.java" tests/WearFrameTest.java
java -cp build/protocol-test WearFrameTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/WearCommand.java" tests/WearCommandTest.java
java -cp build/protocol-test WearCommandTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/PeriodAlert.java" tests/PeriodAlertTest.java
java -cp build/protocol-test PeriodAlertTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test tests/AdjustTimeTest.java
java -cp build/protocol-test AdjustTimeTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/WearOutbox.java" tests/WearOutboxTest.java
java -cp build/protocol-test uk.co.refereesync.WearOutboxTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/DoubleTapGate.java" tests/DoubleTapGateTest.java
java -cp build/protocol-test DoubleTapGateTest
java -m jdk.compiler/com.sun.tools.javac.Main -cp build/protocol-test -d build/protocol-test "$SRC/TimerAlerts.java" tests/TimerAlertsTest.java
java -cp build/protocol-test TimerAlertsTest
