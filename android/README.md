# Bingo Family Android host spike

The Android foreground service now owns the native Kotlin Bingo session authority and exposes a small LAN HTTP API. This is an integration milestone, not yet a complete multi-device playable client.

## What it currently does

- Runs a foreground Android service.
- Connects as a normal Hearth v1 WebSocket client to an already-running Hearth relay and completes the hello/welcome handshake.
- Owns an in-memory `BingoSessionAuthority` for the lifetime of the service.
- Exposes a LAN HTTP API on port 8091 for room creation, player admission, readiness, game start, number drawing, marking, pause/resume, close and authenticated snapshots.
- Returns host snapshots without a ticket, and player snapshots with only that player's private ticket.

## Hearth game protocol

The Android host now bridges typed Bingo commands and public game-state events over its session channel. The message envelope is:

- `kind`: `command` or `event`
- `version`: `1`
- `gameId`: `bingo-family`
- `sessionId`: the opaque session ID returned when the room is created
- `eventId`: unique envelope ID
- `payload`: command or event data

A player first joins over the trusted-LAN admission API, then binds their player token to the UUID they use in their Hearth hello frame:

```http
POST /api/rooms/<room-code>/admit
Content-Type: application/json

{"playerId":"<player-id>","playerToken":"<player-token>","deviceId":"<hearth-device-uuid>"}
```

The host device is bound automatically when the room is created. In host-and-player mode, that same device is bound separately to the host role and the host's player role. Commands identify the intended role; the bridge checks the Hearth sender UUID and the matching BF credential binding. Every command also carries an `auth` HMAC-SHA256 signature derived from the role token; the bearer token itself is never sent on the shared channel. The signature is calculated over a compact JSON array in this exact order: `[sessionId,eventId,commandId,actorRole,playerId,action,readyOrNull,numberOrNull,markedOrNull]`. For host commands, `playerId` is an empty string. Use JSON `null` for action fields not used by that command.

Command payloads use `commandId`, `actorRole`, `action`, and (for player actions) `playerId`. Supported actions are player `ready` and `mark`, and host `start`, `draw`, `pause`, and `resume`. Duplicate command IDs are ignored. Accepted commands produce monotonically sequenced public state events.

**Private tickets are never published to the shared Hearth channel.** Players retrieve their own ticket through the authenticated player snapshot endpoint. The shared event contains lobby/game phase, player roster, called numbers, remaining count and winners only.

## What is not implemented yet

- Phone-friendly room creation/join UI, QR code, or served web client.
- A reusable `BingoEventSequenceTracker` now applies contiguous events, ignores duplicates/old events, buffers out-of-order events, and fetches an authenticated snapshot when it detects a sequence gap. After applying the snapshot, it resumes with buffered events newer than the snapshot sequence. The caller supplies the authenticated snapshot request and applies the returned private player snapshot.
- Persistence if Android kills the service/process.
- Automatic number caller.
- Physical-device interoperability testing.
- No phone-friendly room creation/join UI, QR code, or served web client.
- No automatic number caller.
- No event replay or persistence if Android kills the service/process.
- If Android kills the service/process, its in-memory sessions are lost.
- No physical-device interoperability test has yet been completed.

## Run

Open the `android` directory in Android Studio and run the `app` configuration on an Android 8.0+ device. Start the Hearth Android app and its relay first. On the BF host screen, enter the relay address (for example `ws://192.168.4.1:8080`) and optional relay passcode, then start the host service.

From another device on the same Wi-Fi/hotspot, open:

```text
http://<android-host-ip>:8091/health
```

A successful relay connection reports `"relayConnected":true`. Use the host phone's actual LAN address, not `localhost`, on the second device. Android hotspot client isolation and firewall behaviour vary by device/vendor and must be tested.

## Local session API (development only)

The API is available at `http://<android-host-ip>:8091`. It is intended for a trusted local network only. It uses plain HTTP and bearer tokens; do not expose it to the public internet or forward the port.

Create a host-only room:

```bash
curl -X POST http://<host-ip>:8091/api/rooms \
  -H 'Content-Type: application/json' \
  -d '{"hostName":"Caller","participation":"HOST_ONLY"}'
```

Use `"participation":"HOST_AND_PLAYER"` if the host should also receive a private ticket. The response contains a room code and host token. Keep the token private. In host-and-player mode it also contains the host's separate player ID and player token.

Join as a player:

```bash
curl -X POST http://<host-ip>:8091/api/rooms/<room-code>/join \
  -H 'Content-Type: application/json' \
  -d '{"playerName":"Player 1"}'
```

The join response contains a player ID and player token. The player then uses `POST /api/rooms/<room-code>/ready` with `playerId`, `playerToken` and `ready`. The host uses `POST /start`, `/draw`, `/pause`, `/resume` or `/close` under the same room path with `hostToken`. Players use `POST /mark` with their player credentials, number and `marked`.

Authenticated snapshots are available at `POST /api/rooms/<room-code>/snapshot` with either `{"role":"host","token":"..." }` or `{"role":"player","playerId":"...","token":"..." }`. A player snapshot contains only that player's ticket and marks. Every snapshot includes `eventSequence`, the last host event represented by that snapshot. After reconnect, a client should replace its local state from the authenticated snapshot, set its last-applied sequence to `eventSequence`, then accept only subsequent events. If an incoming event sequence skips a number, it should fetch a fresh snapshot.

All request bodies are JSON and are limited to 16 KB. The admission endpoint requires a valid player token before binding a player to a Hearth device UUID. Treat the HTTP API as trusted-LAN-only; it is plain HTTP.

## Security note

This proof of concept is for a trusted local network only. Room creation and initial join are admission steps on the local network; player-to-device binding requires the player token. Host and player actions/snapshots require their respective tokens. Plain `ws://` is used where configured. Do not expose either service to the public internet or forward these ports from a router.

## Build and test

From the `android` directory with Android SDK and Gradle installed:

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

## Native game rules

The Kotlin game engine implements 90-ball ticket generation/validation, player setup, game phases, no-repeat number drawing, ticket marking, pause/resume, and line/two-line/full-house claim validation. The TypeScript implementation in `packages/bingo-engine` remains the behavioural reference. Current Kotlin tests are an initial parity suite, not an exhaustive equivalence proof.
