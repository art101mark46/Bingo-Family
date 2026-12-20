# Android host proof of concept

**Status:** Active proof of concept; see implementation progress below. Acceptance criteria remain outstanding until verified on physical devices.

## Goal

Prove that one Android phone can run a complete Bingo Family (BF) session without internet access, while other phones and tablets join over a local Wi-Fi network or the host's hotspot.

Hearth remains the independent networking layer. This work is entirely within Bingo Family and must not require changes to the Hearth repository.

## Existing BF foundation

The current `main` branch already contains:

- A transport-neutral TypeScript 90-ball game engine.
- A Bingo Family authoritative session coordinator.
- A Hearth TypeScript adapter.
- A Node HTTP host service and browser UI.
- Player-specific ticket snapshots and host-authoritative number drawing/marking.

The current `BingoSessionAuthority.createSession()` creates a host player record and generates a ticket for that host. The host is therefore already represented as a player in the game model. The current UI and host flow still need to expose this cleanly as an explicit host participation choice.

The current host service is Node-based. The Android Hearth relay is not, by itself, a Node runtime and does not execute the BF host service. This is the gap the proof of concept must address.

## Host participation requirement

A person hosting the session must be able to choose:

1. **Host only:** controls the room and caller, but does not participate as a bingo player.
2. **Host and player:** controls the room and caller and receives a private player ticket.

The host's player identity and host authority must remain separate concepts. Host authority grants caller/session controls; player membership grants a ticket and the ability to mark that ticket. The host must only receive their own ticket, just like every other player.

The host may choose manual or automatic number calling. Automatic calling runs on the authoritative host runtime, not on each player's device. It must draw each number once, publish the authoritative state update, and stop when the game is paused, ended, or has no further numbers. Timer scheduling must not be delegated to a backgrounded browser tab.

## Android runtime options to investigate

Do not select a runtime solely because it can display the existing web UI. The host must reliably run the BF authority, connect to the supported Hearth Android relay, expose a local HTTP/API and serve the web client while the internet is unavailable.

Evaluate these approaches against the same acceptance tests:

- **Embedded Node.js:** potentially reuses the existing Node host service and TypeScript packages, but requires a supported Android embedding/runtime strategy and careful lifecycle management.
- **Native Kotlin host service:** integrates naturally with Android lifecycle, local HTTP and the Hearth Android implementation, but may require porting or wrapping BF authority logic.
- **Embedded JavaScript engine with Kotlin platform services:** may reuse the TypeScript game engine/authority while Kotlin owns Android networking, service lifecycle and HTTP hosting. Verify compatibility of the existing TypeScript packages and Hearth SDK; do not assume the Node-oriented host service can run unchanged.

Before implementation, inspect the actual Hearth Android public API and the dependencies used by BF's engine, authority, networking adapter and HTTP service. No unsupported Hearth API or unverified Android runtime should be assumed.

## Implementation progress (December 2026)

The following Android slices are now present on `main`:

- A foreground service connects to an already-running Hearth Android relay using the v1 WebSocket protocol, including hello/welcome, subscribe/unsubscribe acknowledgements, publish acknowledgements, incoming messages and subscription restoration after reconnect.
- A native Kotlin 90-ball engine and unit tests provide the initial game-rules implementation.
- A Kotlin `BingoSessionAuthority` implements host-only and host-and-player participation, room codes, player credentials, readiness, game controls and player-scoped tickets.
- The Android foreground service now owns that authority and starts a trusted-LAN HTTP API on port 8091. The API supports room creation/join, readiness, start, draw, pause/resume, mark, close and authenticated snapshots.
- When a room is created, the Android host subscribes to its `bf1.<sessionId>` Hearth channel.
- A BF-owned command bridge now validates the message envelope, session ID, command ID, actor role and Hearth sender UUID before invoking the Kotlin session authority.
- Player admission binds a valid player token to the player's Hearth device UUID. Host control is bound to the host device; host-and-player mode keeps the two roles separate on that same device.
- Accepted commands are deduplicated and produce monotonically sequenced public state events. Shared events contain no ticket or player-private marking data; tickets remain available only through authenticated player snapshots.

This remains a development integration slice. There is no phone-friendly join UI, QR code, persistence or multi-device physical test report yet. Reconnect restores the Hearth subscription. The sequenced event tracker is present and tested, but still needs wiring into a player-facing client to recover missed events. Automatic number calling is available through the trusted-LAN API and runs in the Android foreground host service. It pauses while the game is paused or awaiting a claim, resumes with play, and stops when the game is complete or no numbers remain. The service's in-memory rooms are lost if Android kills the service/process.

## Proof-of-concept acceptance criteria

The first implementation slice should demonstrate:

1. The BF host runtime starts on a supported Android device with no WAN/internet access.
2. The host connects to the installed/running Hearth Android relay using its documented public API.
3. The Android host exposes a LAN-reachable BF endpoint and serves the BF web client locally.
4. A second device on the same travel-router network can join; repeat using a phone hotspot where Android permits peer access.
5. At least two player devices can join and receive distinct private tickets.
6. The host can choose host-only or host-and-player before the game starts.
7. In host-and-player mode, the host receives only their own ticket and can mark called numbers.
8. The host can use manual calling and automatic calling. Automatic calling is authoritative, pause/resume aware, never duplicates a draw and stops at game completion.
9. An iPhone/iPad browser can join as a player.
10. A player can temporarily disconnect, reconnect and recover their own ticket and the latest game state while the host remains active.
11. The same test succeeds with internet access disabled throughout.
12. The Android host can be kept awake during an active game using an appropriate foreground service/notification and documented battery settings; the app must report clearly if Android stops the host service.

## Non-goals for this proof of concept

- No game launcher.
- No GitHub update/download client.
- No changes to the Hearth repository or its protocol.
- No public-internet hosting or exposure of plain `ws://` services.
- No host migration or restoration after the host process is killed.
- No assumption that an iOS PWA can host a background server.

## Delivery sequence

1. Inspect and document the supported Hearth Android integration surface and BF runtime dependencies.
2. Build the smallest Android spike that starts the BF authority and reaches the Hearth relay.
3. Add local HTTP serving and join flow.
4. Add host participation selection and caller mode.
5. Run multi-device, WAN-off tests and record device/OS versions and results.
6. Only then promote the Android host to a supported BF deployment target.

## Definition of done

A reproducible test report demonstrates one Android host and at least two client devices playing a complete 90-ball game on an isolated local network with no internet connection. The host can participate with their own ticket when selected, and can run automatic calling without needing a separate caller device.


## Verified Android integration findings

The source inspection at the current Hearth and BF main branches establishes the following:

- Hearth's Android server is implemented in Kotlin. Its server core is pure JVM code, and the Android app wraps it in a foreground `ServerService` that acquires wake/Wi-Fi locks while active.
- The Hearth Android service is private to the Hearth app (`android:exported="false"`) and is not currently exposed as a reusable Android library module. BF cannot simply import or start that service from a separate app without a supported integration surface from Hearth.
- The Hearth Android server implements the v1 WebSocket relay and UDP discovery. The relay protocol is specified in `packages/protocol`; a native BF client can implement the documented WebSocket frames without changing Hearth.
- The Hearth JavaScript SDK accepts an injected WebSocket implementation, but the existing BF host service uses Node HTTP/crypto modules and the Node-side SDK entry point. That service is not an Android runtime.
- BF's bingo engine has no runtime dependencies beyond platform JavaScript APIs. The authority uses `globalThis.crypto.getRandomValues()` and `crypto.randomUUID()`; these are available in modern Android WebView JavaScript, but this alone does not make the Node HTTP host service portable.
- The Android Hearth app's existing HTTP endpoint is a status/discovery surface, not a host for BF's web app or API.

## Consequence for the proof of concept

The supported boundary available today is two separate responsibilities:

1. Hearth's installed Android app runs its own foreground relay service.
2. A BF Android host app runs the authoritative game session and connects to that relay as a normal Hearth client.

The BF app must not try to call Hearth's private service directly or duplicate Hearth's server implementation. Its integration should use the documented v1 WebSocket protocol and keep all game authority, admission, tickets, commands, snapshots and caller scheduling inside BF.

For the first Android spike, prefer a native Kotlin BF foreground service and local HTTP/API, with the Hearth client implemented against the documented v1 WebSocket protocol. This avoids introducing an unverified embedded Node runtime. The TypeScript engine/authority remain the behavioural reference; the Kotlin implementation must have parity tests against shared scenarios before it is treated as production-ready.

This is a runtime direction for the spike, not a claim that the Android implementation is already complete. The next code slice should prove: Kotlin host connects to an already-running Hearth Android relay, creates a BF room, serves a local health/status endpoint, and survives the app UI moving to the background while the foreground service remains active.
