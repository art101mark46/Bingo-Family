# Bingo Family Android host spike

The Android foreground service now owns the native Kotlin Bingo session authority and exposes a small LAN HTTP API. The Android host serves an embedded browser interface to the local network. This is the first end-to-end phone join/play slice; physical-device testing is still required.

## What it currently does

- Runs a foreground Android service.
- Connects as a normal Hearth v1 WebSocket client to an already-running Hearth relay and completes the hello/welcome handshake.
- Owns an in-memory `BingoSessionAuthority` for the lifetime of the service.
- Exposes a LAN HTTP API on port 8091 for room creation, player admission, readiness, game start, manual/automatic number calling, marking, pause/resume, close and authenticated snapshots.
- Returns host snapshots without a ticket, and player snapshots with only that player's private ticket.
- Provides a bounded, sequenced public-event feed to browser clients; browsers apply only contiguous events and fall back to an authenticated snapshot if a sequence gap or expired cursor is detected.
- Serves the embedded host dashboard at `/host` and the player join/game page at `/`.
- Generates QR invitations on the Android host; the QR contains the LAN URL and room code, never the host token.
- Supports browser-based joining, readiness, private ticket display, marking called numbers, manual/automatic calling, pause/resume and host-only or host-and-player modes.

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

## Current limitations

- Browser clients currently poll the local event feed for incremental public updates; they fetch private authenticated snapshots on initial join, after their own ticket changes, and when event history has a gap. This is not a direct browser-to-Hearth WebSocket connection.
- Host sessions remain in memory and are lost if Android kills the host service/process.
- Physical Android-to-Android and Android-to-iOS device testing is still outstanding.


## Run

Open the `android` directory in Android Studio and run the `app` configuration on an Android 8.0+ device. Start the Hearth Android app and its relay first. On the BF host screen, enter the relay address (for example `ws://192.168.4.1:8080`) and optional relay passcode, then start the host service.

After the service reports that Hearth is connected, tap **Open host dashboard** in the Android app. Create a room, choose whether the host also gets a ticket, and show the QR code. Players scan the QR code with their phone camera; the browser page opens on the host phone's LAN address. All devices must be on the same Wi-Fi network or hotspot.

For a manual connectivity check, from another device on the same Wi-Fi/hotspot, open:

```text
http://<android-host-ip>:8091/health
```

A successful relay connection reports `"relayConnected":true`. The host dashboard itself opens at `http://127.0.0.1:8091/host` on the host phone. The QR code uses the host's detected LAN IPv4 address, not localhost. Android hotspot client isolation and firewall behaviour vary by device/vendor and must be tested.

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

The join response contains a player ID and player token. The player then uses `POST /api/rooms/<room-code>/ready` with `playerId`, `playerToken` and `ready`. The host uses `POST /start`, `/draw`, `/pause`, `/resume` or `/close` under the same room path with `hostToken`. Players use `POST /mark` with their player credentials, number and `marked`. To start automatic calling, `POST /auto-call-start` with `hostToken` and optional `intervalMs` (1,000–60,000; default 5,000). Use `POST /auto-call-stop` with `hostToken` to stop it. Automatic calling runs inside the Android foreground host service, skips draws while paused or awaiting a claim, resumes after the host resumes play, and stops when the game is complete or no numbers remain.

Authenticated snapshots are available at `POST /api/rooms/<room-code>/snapshot` with either `{"role":"host","token":"..." }` or `{"role":"player","playerId":"...","token":"..." }`. A player snapshot contains only that player's ticket and marks. Every snapshot includes `eventSequence`, the last host event represented by that snapshot. The browser reads `GET /api/rooms/<room-code>/events?after=<eventSequence>` to receive later public events in order. It applies only the next contiguous sequence and keeps its private ticket/marks separate from public state. The host retains the most recent 256 public events in memory. If the cursor has expired or a sequence gap is detected, the browser replaces its local state from an authenticated snapshot and resumes from that snapshot's `eventSequence`. This incremental feed is local HTTP polling, not a direct browser-to-Hearth WebSocket connection.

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
