# Bingo Family Android host spike

The Android foreground service now owns the native Kotlin Bingo session authority and exposes a small LAN HTTP API. This is an integration milestone, not yet a complete multi-device playable client.

## What it currently does

- Runs a foreground Android service.
- Connects as a normal Hearth v1 WebSocket client to an already-running Hearth relay and completes the hello/welcome handshake.
- Owns an in-memory `BingoSessionAuthority` for the lifetime of the service.
- Exposes a LAN HTTP API on port 8091 for room creation, player admission, readiness, game start, number drawing, marking, pause/resume, close and authenticated snapshots.
- Returns host snapshots without a ticket, and player snapshots with only that player's private ticket.

## What is not implemented yet

- The native transport is now capable of subscribing and publishing, and the host subscribes to its session channel when a room is created. Bingo game commands/events are not yet dispatched over that channel; the HTTP API remains the current game-control surface.
- No phone-friendly room creation/join UI, QR code, or served web client.
- No automatic number caller.
- No reconnect recovery, event sequence replay or persistence.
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

Authenticated snapshots are available at `POST /api/rooms/<room-code>/snapshot` with either `{"role":"host","token":"..." }` or `{"role":"player","playerId":"...","token":"..." }`. A player snapshot contains only that player's ticket.

All request bodies are JSON and are limited to 16 KB. The host subscribes to the session's bf1.<sessionId> channel when a room is created. Native pub/sub is now implemented, but typed Bingo game events and commands are not yet bridged to it.

## Security note

This proof of concept is for a trusted local network only. The HTTP API is unauthenticated for room creation/join admission, while host and player actions/snapshots require their respective tokens. Plain `ws://` is used where configured. Do not expose either service to the public internet or forward these ports from a router.

## Build and test

From the `android` directory with Android SDK and Gradle installed:

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

## Native game rules

The Kotlin game engine implements 90-ball ticket generation/validation, player setup, game phases, no-repeat number drawing, ticket marking, pause/resume, and line/two-line/full-house claim validation. The TypeScript implementation in `packages/bingo-engine` remains the behavioural reference. Current Kotlin tests are an initial parity suite, not an exhaustive equivalence proof.
