# Wear OS companion prototype

This is an original RefereeSync interface, not a copy of Whistle. It is a
paired Android/Wear OS companion, not a standalone watch or iPhone app.

## Screen and controls

- Period countdown and score are prominent. A once-per-period warning occurs
  at 2:00 remaining on the phone and on a connected watch. The only connection indicator is
  the phone link.
- Home's next-ending penalty is on the left; Away's is on the right. Active
  penalties take priority over recently ended penalties. An ended penalty is
  retained for two minutes. Long-press for the full penalty list.
- Tap the phone's Home or Away penalty area to open its Add card picker.
  It shows a green triangle, yellow square and red circle with accessible
  labels; the close control cancels without recording a card. Empty penalty
  areas show a grey hand-and-card icon on the phone and watch.
- Tap the left penalty area for a Home card or the right for an Away card,
  even if the area is empty. Tap elsewhere to add a goal or card. Choose the team, optional goal
  scorer, or card colour, required player number, optional reason and
  (for green/yellow) duration. Red has no countdown.
- The phone validates the match ID and records events through the normal match
  engine. The watch persists its outbox and last snapshot. Offline scores and
  penalties are provisional; the clock is an estimate and may drift if the
  phone pauses or changes time. Reconnection retries queued events with stable
  IDs, preserving their estimated match and wall times. The phone may reject
  a time ahead of its clock or a different match for manual review. Long-press
  for queued events, retry or discard after checking the phone. Acknowledgement
  alone does not remove the provisional overlay until the phone snapshot
  includes the event ID. The outbox holds up to 64 entries.
- Reasons are selected from the same short list on phone and watch and appear
  in the exported match log. Existing events without a reason still load.

## Install and limitations

Download **both** APKs from the same successful Wear OS companion workflow
artifact. Install the Phone-Wear APK on the paired Android phone and the
Watch APK on the Wear OS watch. Both have the same application ID and signing
certificate; Google Play services requires both to match. Do not use the
separately built standalone phone APK for watch integration.

The debug signing key is generated per CI run. If Android rejects an update
because its signature differs, preserve/export any match data before
uninstalling the old debug app and installing the matching pair. These are
prototype debug builds, not production-signed releases.

The bridge uses Google Play services Data Layer for a compact phone snapshot
and messages for event requests/acknowledgements. Data Layer may route through
Google's cloud as well as Bluetooth. A snapshot is sent on changes and at
30-second intervals while the phone match service runs. The watch retains its
last snapshot and marks an offline clock as an estimate. Goals and cards can
be queued without the phone and are provisionally reflected on the watch.
Background retry is subject to Android scheduling. No independent
watch-to-watch editing is provided. Physical watch/phone pairing, battery
behaviour and actual delivery still require device testing.

The phone has four equally spaced header controls: undo last event, start/pause,
add 10 seconds, and remove 10 seconds. Clock adjustments preserve the running
state, are limited to the current period, use the normal edit lock and are
recorded in the match log.
