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
- The phone uses a green triangle, yellow square and red circle for each team,
  in one compact row with accessible labels.
- Tap the watch screen to add a card. Choose team, colour, reason, player number
  and (for green/yellow) duration. Player number is required; reason defaults
  to Not specified. Red has no countdown.
- The phone validates the match ID and records the card through the normal
  match engine. The watch shows confirmation only after the phone records it.
  Requests have stable IDs, so retrying does not duplicate a card. If the
  response is uncertain, check the phone before discarding. An old request
  cannot be applied to a different match.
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
and messages for card requests/acknowledgements. Data Layer may route through
Google's cloud as well as Bluetooth. A snapshot is sent on changes and at
30-second intervals while the phone match service runs. The watch marks old
snapshots stale; card entry requires a fresh phone link. No independent
watch-to-watch editing is provided. Physical watch/phone pairing, battery
behaviour and actual delivery still require device testing.

The phone has four equally spaced header controls: undo last event, start/pause,
add 10 seconds, and remove 10 seconds. Clock adjustments preserve the running
state, are limited to the current period, use the normal edit lock and are
recorded in the match log.
