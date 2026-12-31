# Whistle integration handoff

## Boundary

RefereeSync is independently written. It is not a Whistle plug-in, does not
contain Whistle code, and does not contact Whistle servers. The public Android
prototype is a transport and edit-lock demonstration. A cooperating Whistle
maintainer can reuse the integration classes in
`uk.co.refereesync.integration` and the match/transport logic, while keeping
Whistle's own models, authentication, watch protocol and server serializers.

The user-supplied 4.2.305 XAPK was inspected statically, not executed. The
phone DEX's Retrofit annotations identify the following interface metadata:

| Observed Whistle method | Observed form endpoint | Observed field names |
|---|---|---|
| linkDevice | POST match/v3/link | deviceid, matchcode |
| shareMatch | POST match/v3/create | deviceid, matchdata |
| updateMatch | POST match/v2/update | deviceid, matchcode, matchdata, action |
| updateMatchState | POST match/v3/updatestate | deviceid, matchcode, matchdata, matchstate, action |

The package also contains `WearToMobileListenerService` and the strings
`/whistle-wear-messages` and `/whistle-mobile-messages`. These establish
names, not the message payload schema or delivery guarantees. No server code,
watch APK, signing key, authorization scheme, action values, or serialized
`matchdata` / `matchstate` schema was available. Do not guess them from this
prototype. Confirm the contracts with the Whistle maintainer.

## Reuse points

* `MatchSnapshot` is an immutable, app-owned projection of the canonical
  match ID, revision, lock epoch, clock and event log. Event IDs and REMOVE
  targets are preserved. It is **not** a Whistle DTO.
* `MatchService.observeAuthoritative` attaches an optional in-process
  observer. It emits host-authoritative snapshots after committed state
  changes, not guest speculative edits. Its callback runs on the serial
  match engine: enqueue only, never do I/O there. Passing null detaches.
* `WhistleMatchAdapter.Gateway` is the vendor-owned seam. Implement its
  `linkDevice`, `shareMatch`, `updateMatch` and `updateMatchState` methods
  with Whistle's existing authenticated client. The adapter does not
  invent HTTP requests or action values. Link/share explicitly before
  sending updates. For an existing match use
  `linkDevice(localMatchId, matchCode)`; for a new one use
  `shareMatch(snapshot)`. The gateway owns the vendor ID/code mapping.
* Call `updateMatchState(snapshot, vendorAction)` on a serial background
  worker. It suppresses duplicate/older revisions for the current match
  in memory and retries remain possible after a failed call. The vendor
  integration must persist its own outbox, mappings, acknowledgement and
  idempotency across process restarts. A timeout is not proof of failure.
* A trusted, validated watch-message handler can translate a vendor message
  to `MatchService.submitWatchIntent(kind, team, target)`. This goes through
  the existing edit-lock arbitration. Do not bypass it or forward unknown
  messages. Verify watch identity, match association, event semantics and
  duplicate handling in the owning app. Sending updates back to the watch
  remains the vendor's responsibility.

## Suggested handoff sequence

1. Confirm actual DTOs, action values, authentication, clock semantics and
   watch message envelopes with the Whistle team.
2. Implement the gateway and explicit local-ID to Whistle match-code mapping.
3. Attach the observer to a durable, serial outbox. Coalesce only replaceable
   clock snapshots, never distinct incidents or removals.
4. Feed validated watch intents through the lock and mirror only confirmed
   state to each watch. Test disconnects, duplicate delivery and rejoin.
5. Keep the existing Whistle phone/watch signing and release process. This
   project cannot produce a drop-in signed Whistle update.

The adapter has JVM tests and the service hook is exercised by the Android
emulator integration test. No live Whistle account or API is called.

## Match-workflow comparison (lab 2.1)

The following is an independent implementation, not a claim of full Whistle parity.
The supplied 4.2.305 package exposes period, score, card, substitution, extra-timer
and watch-message concepts in its static metadata. This does not establish every
screen, rule or server contract.

| Area | Lab behaviour | Remaining gap |
|---|---|---|
| Score and cards | Quick entry, player-number entry, undo, shared event log | Custom score/card types and full in-place editing |
| Substitutions | Record off/on shirt numbers, sync and undo | Squad roster and substitution rules |
| Periods | Configurable count and minutes, automatic end, next period | Separate interval/injury/extra-time timers and shootouts |
| Penalties | Optional per-card countdown in match time; pauses with clock | Sport-specific suspension rules, early release and alerts |
| Clock | Exclusive master handover, start/pause/resume history with pause duration | Whistle's exact clock and period semantics need confirmation |
| Watch and cloud | Validated watch-intent seam and vendor gateway | No actual Wear OS app, Whistle authentication or live server integration |

Set the format before starting the clock. Default is four 15-minute periods;
change it to suit the competition. The host stops the clock at the boundary.
Advance with **Next period**, then start the clock. The player-incident form
accepts a penalty duration in seconds; zero means no countdown. Quick card
buttons do not assign a timed penalty.

Bluetooth recovery watches Android adapter state, reopens the host RFCOMM
listener when Bluetooth returns, and restarts guest discovery. A short bounded
discovery window after Wi-Fi linking helps cache Bluetooth candidates before
fallback. Android permissions, discoverability, device behaviour and radio range
still determine whether a candidate can be found. Test with Wi-Fi off on both
phones, then switch Bluetooth off/on on the joining phone. Compare the active
Bluetooth badges and record a new goal on both phones after recovery. If no
candidate was discovered while the host was discoverable, use Android pairing
or start a new nearby link; the prototype cannot bypass Android restrictions.

## Wire format and recovery checks (lab 2.2)

Protocol 13 packs incident kind, team and target shape in a single byte.
Player numbers, penalty lengths, substitutions, period counts and durations
use bounded unsigned integers rather than UTF-8 strings. Clock and ownership
flags are packed into integers. The host's wall-clock pause timestamp stays
local; only the elapsed pause duration is sent. UUIDs, revisions and lock
epochs remain intact for deduplication and safe handover.

Run `./HockeyRefereeSync/test-protocol.sh` for round-trip, truncation,
bounded-value, simulated radio lifecycle and encrypted stream replacement
checks. `WireSizeReport` prints application-frame sizes. These are not
Bluetooth airtime measurements: AES-GCM adds a 16-byte tag and this lab's
stream framing adds 4 bytes per record, before OS/radio overhead.

Bluetooth adapter off/on handling reopens the host listener and restarts
guest discovery; a Wi-Fi-linked guest keeps a bounded discovery window to
cache radio candidates. The tests exercise the policy and real encrypted
socket replacement, not physical Bluetooth hardware. Verify on two phones
with Wi-Fi disabled, Bluetooth enabled, then toggle Bluetooth off/on on the
guest. Check for the Bluetooth badge, a fresh goal and matching scores.
Also test Wi-Fi-to-Bluetooth fallback after discovery. Android permissions,
discoverability and radio range can still prevent discovery.

## Fast reconnect target (lab 2.4)

Guest heartbeat: 1.5 s; silent-link timeout: 4.5 s (engine checks every
250 ms). A reconnect is attempted immediately after loss when a known route
exists, then checked every 750 ms. Failed routes cool down for 1.5 s.
Authenticated Wi-Fi endpoints are retained in memory for fast retry. Initial
pairing still allows time for operator confirmation. Android discovery,
radio availability and OS scheduling can exceed the target; this is not a
five-second guarantee. Faster heartbeats increase idle traffic versus 2.2.

## Player prompts (lab 2.5)

Quick goal and card taps record the incident immediately. A goal scorer
prompt closes after five seconds; a valid entered number is saved on expiry.
Card prompts do not time out: enter the player and penalty duration, or
explicitly undo the card. Unresolved cards are remembered on the initiating
phone and prompted again if the screen is recreated. Player attribution is a
separate audited, synchronised annotation, not a second goal or card.
