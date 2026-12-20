# Bingo Family Android host spike

This is the first native Android runtime spike. It is deliberately not yet a playable bingo host.

## What it proves

- A native Android foreground service can remain active while the activity is backgrounded.
- The BF app connects as a normal Hearth v1 WebSocket client to an already-running Hearth relay.
- It sends the v1 `hello` frame and waits for a valid `welcome`.
- It exposes a small LAN-reachable `GET /health` endpoint on port 8091.

The status endpoint reports relay connection state, device UUID and last error. It exposes no player credentials or game controls.

## What it does not do yet

- It does not start or bind Hearth's private Android service.
- It does not create a Bingo Family room or implement the BF game authority.
- It does not serve the web UI, admit players, manage tickets or call numbers.
- It does not implement automatic reconnect yet.

## Run

Open the `android` directory in Android Studio and run the `app` configuration on an Android 8.0+ device. Start the Hearth Android app and its relay first. On the BF host screen, enter the relay address (for example `ws://192.168.4.1:8080`) and optional relay passcode, then start the host service.

From another device on the same Wi-Fi/hotspot, open:

```text
http://<android-host-ip>:8091/health
```

A successful relay connection reports `"relayConnected":true`.

Use the host phone's actual LAN address, not `localhost`, on the second device. Android hotspot client isolation and firewall behaviour vary by device/vendor and must be tested.

## Security note

This POC is for a trusted local network only. It uses plain `ws://` where configured and its health endpoint is unauthenticated. Do not expose either service to the public internet or forward these ports from a router.

## Build

From this directory with Android SDK installed:

```bash
gradle :app:assembleDebug
```


## Native game rules foundation

The Android app now contains a platform-independent Kotlin implementation of the 90-ball game rules in `family.bingo.host.game`:

- Ticket generation and validation (three rows, five numbers per row, valid 1–90 columns).
- Lobby/player setup and game phase transitions.
- Number drawing without repeats.
- Player ticket marking with called-number and own-ticket validation.
- Pause/resume.
- Line, two-line and full-house claim validation and resolution.

The TypeScript implementation in `packages/bingo-engine` remains the behavioural reference. The Kotlin unit tests cover shared rule scenarios, but this is an initial parity suite rather than a formal exhaustive equivalence proof.

Run the JVM tests with:

```bash
gradle :app:testDebugUnitTest
```

**Scope boundary:** this adds the native game rules only. It does not yet add Kotlin session authority, room/player credentials, host-only versus host-and-player admission, Hearth publish/subscribe, snapshots, or automatic calling. Those belong in the next implementation slice after this rules layer is validated.
