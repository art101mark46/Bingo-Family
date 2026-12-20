# Local multiplayer architecture

## Decision

Bingo Family is transport-neutral and host-runtime-neutral. Offline LAN play is a first-class mode, not a later fallback. The same 90-ball game engine and client UI are used for local and internet sessions.

The game session is authoritative in a Bingo Family application host process/runtime. Hearth is the LAN messaging relay; it is not the game engine, room manager, or authoritative game host. Clients submit commands to the application host, which validates them, changes game state and broadcasts events/snapshots.

See [HEARTH_INTEGRATION.md](./HEARTH_INTEGRATION.md) for the source-checked integration contract, application envelope and compatibility matrix.

## Runtime roles

| Runtime | Can run Hearth relay? | Can run Bingo authority? | Can join as client? | Notes |
| --- | --- | --- | --- | --- |
| Android phone/tablet | Yes, native Hearth app | Not provided by Hearth; Bingo Family runtime still required | Yes | The Android Hearth app currently runs the relay service. |
| Node.js on Windows, Linux or macOS | Yes, Node reference server | Not provided by Hearth; Bingo Family host process must be implemented | Yes | Node Hearth can optionally serve static files, but does not execute Bingo game logic. |
| iOS / iPadOS browser or PWA | No | No dependable background server process | Yes | Joins a reachable LAN host. |
| Desktop or mobile browser | No general-purpose listening server | Only as a foreground browser-host design, if explicitly implemented | Yes | A browser-hosted authority must remain open and active; background throttling can interrupt it. |

The Android Hearth app does not currently host arbitrary game files. The Node server can serve static game files, but static hosting is not the same as running the authoritative game session. The first dependable reference host should be a separate Bingo Family Node process, or a deliberately foreground browser host with clearly documented limitations.

## Network choices

The host and players can use either:

- A travel router / access point with no WAN connection.
- A host device's Wi-Fi hotspot, provided it permits clients to reach the device running the Hearth relay.

The game does not require DNS, public internet, cloud authentication or a database in local mode. All devices must be on a network where they can reach the relay. Some managed Wi-Fi networks enable client isolation; those networks will prevent local multiplayer even if devices show as connected to Wi-Fi.

## Joining and discovery

1. The host starts a Hearth relay and a Bingo Family authoritative session host.
2. Bingo Family obtains the relay's direct LAN WebSocket address and creates an opaque session/channel identifier.
3. Bingo Family displays a QR code containing the direct local join details, plus a short human-readable room code.
4. Players scan the QR code or enter the address/code using the host's displayed instructions.
5. LAN discovery (for example mDNS/UDP where supported) is an optional convenience, never the only join method. Browser clients cannot send UDP discovery probes and need a direct host/IP address.

A room code alone cannot magically route a phone to a host on an isolated LAN. The QR/direct address is the reliable fallback and should be the primary offline join path. For the MVP, each session uses one opaque Hearth channel; the human room code is resolved by Bingo Family and is never itself a channel credential.

## Responsibilities

- bingo-engine: 90-ball rules, tickets, number pool, game phases and claim validation. No browser, socket or platform dependencies.
- networking: typed commands/events and provider contracts shared by all transports.
- Hearth adapter: maps the shared networking contract to Hearth SDK pub/sub and presence using the versioned Bingo Family application envelope.
- Bingo Family host runtime: owns rooms, player authorization, game state, command validation, snapshots, sequence numbers and reconnect credentials.
- Hearth relay: forwards messages and reports device presence; it does not validate Bingo commands or retain history.
- Web PWA: player and caller interfaces; can join a local session offline after its app shell has been cached.
- Internet provider: separate adapter for remote play. It must not leak cloud assumptions into the engine or local provider.

## Session and recovery rules

- The Bingo Family host owns canonical game state and monotonically increasing application event sequence.
- On connect/reconnect, clients request a full snapshot before applying subsequent events. Hearth v1 does not retain or replay missed messages.
- Each Bingo player has a stable per-session player ID and an application-level reconnect credential stored locally for that session. Hearth's device UUID is not player authentication.
- A dropped device is treated as a transport event; Bingo Family applies its own player reconnect grace period.
- Host shutdown ends the session unless a future explicit host-migration feature is implemented. Do not imply automatic host migration.
- Persisting a session across a host process restart is a later reliability feature; the initial offline implementation keeps state in host memory and supports client reconnects while the host remains running.
- Hearth SDK 0.1.0 emits `reconnected` before its automatic subscription acknowledgement. The Bingo Family adapter explicitly awaits `subscribe(channel)` before reporting ready, then the client requests a fresh snapshot.

## Security and privacy

- Hearth v1 is designed for trusted local networks: current WebSocket traffic is plain `ws://` and the current server implementations do not provide TLS.
- Do not expose the plain Hearth WebSocket service directly to the public internet. A reverse proxy alone does not make this transport secure.
- Internet multiplayer requires a separately designed secure gateway/transport with TLS, authentication, authorization and rate limiting.
- Local sessions use random, unguessable session identifiers and per-player reconnect credentials.
- Host-only commands are authorized by the Bingo Family host using server-side session roles, not by Hearth presence, a client-supplied player ID, or hidden UI buttons.
- Hearth's optional shared passcode protects the relay as a whole; it is not per-player authentication or authorization.
- Validate every incoming command and rate-limit abusive or accidental repeated actions.
- No accounts or personal data are needed. Player display names are temporary session data.

## Implementation sequence

1. Stabilise CI and the shared Bingo Family protocol types.
2. Implement the Hearth adapter against the source-verified `@hearth/client` 0.1.0 API and generic application envelope (complete; live interoperability tests remain).
3. Implement the authoritative session core and Node-side coordinator (first slice complete; private-LAN HTTP admission listener and runnable service bootstrap remain).
4. Confirm the supported SDK distribution/release route with the Hearth maintainer before pinning an installable dependency.
5. Connect the web lobby to the provider and test two browser devices on a private LAN using both Node and Android Hearth relays.
6. Test travel-router and hotspot topologies, including client isolation and reconnect cases.
7. Add the internet provider behind the same provider interface, with a separately secured transport.

## Explicit platform limitation

A PWA is installable but does not gain permission to run a background TCP/WebSocket server simply because it is installed. iOS and Android browser clients can join; hosting requires a supported native or Node application runtime, or a foreground browser-host design with its reliability limitations made explicit.
