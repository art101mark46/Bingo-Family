# Local multiplayer architecture

## Decision

Bingo Family is transport-neutral and host-runtime-neutral. Offline LAN play is a first-class mode, not a later fallback. The same 90-ball game engine and client UI are used for local and internet sessions.

The game session is authoritative on one host. Clients submit commands; the host validates them, changes the game state and broadcasts events/snapshots. Clients never independently decide which number was drawn or whether a claim is valid.

## Runtime roles

| Runtime | Can host? | Can join? | Notes |
| --- | --- | --- | --- |
| Node.js on Windows, Linux or macOS | Yes | For development/testing | Suitable for laptops and mini PCs. |
| Hearth Android host runtime | Yes, when the Android host service is installed/running | Yes | Android phone/tablet can be the dedicated host. |
| iOS / iPadOS browser or PWA | No local server process | Yes | Joins the host over the LAN. |
| Desktop or mobile browser | Not by itself | Yes | A browser tab is a client, not a dependable LAN server. |

A host runtime is separate from the web UI. This avoids pretending that an iPhone Safari tab can listen for incoming LAN connections. The Node and Android host runtimes will implement the same host contract through Hearth.

## Network choices

The host and players can use either:

- A travel router / access point with no WAN connection.
- A host device's Wi-Fi hotspot, provided it permits client-to-client traffic.

The game does not require DNS, public internet, cloud authentication or a database in local mode. All devices must be on the same reachable LAN. Some managed Wi-Fi networks enable client isolation; those networks will prevent local multiplayer even if devices show as connected to Wi-Fi.

## Joining and discovery

1. The host starts a local session and obtains a LAN connection address from its Hearth host runtime.
2. Bingo Family displays a QR code containing the direct local join URL, plus a short human-readable room code.
3. Players scan the QR code or enter the address/code using the host's displayed instructions.
4. LAN discovery (for example mDNS where supported) is an optional convenience, never the only join method.

A room code alone cannot magically route a phone to a host on an isolated LAN. The QR/direct address is the reliable fallback and should be the primary offline join path.

## Responsibilities

- `bingo-engine`: 90-ball rules, tickets, number pool, game phases and claim validation. No browser, socket or platform dependencies.
- `networking`: typed commands/events and provider contracts shared by all transports.
- Hearth adapter: maps the shared networking contract to Hearth sessions and messages.
- Host runtime: starts/stops the local Hearth host and reports its LAN join information.
- Web PWA: player and caller interfaces; can join a local session offline after its app shell has been cached.
- Internet provider: separate adapter for remote play. It must not leak cloud assumptions into the engine or local provider.

## Session and recovery rules

- Host owns the canonical game state and monotonically increasing event sequence.
- On connect/reconnect, clients request a full snapshot before applying subsequent events.
- Each player has a stable per-session player ID and a reconnect token stored locally for that session.
- A dropped player is marked disconnected, not immediately deleted; the host can allow rejoin.
- Host shutdown ends the session unless a future explicit host-migration feature is implemented. Do not imply automatic host migration.
- Persisting a session across a host process restart is a later reliability feature; the initial offline implementation keeps state in host memory and supports client reconnects while the host remains running.

## Security and privacy

- Local sessions use random, unguessable session identifiers and per-player reconnect credentials.
- Host-only commands are authorised by the host runtime/session role, not by hiding UI buttons.
- Validate every incoming command and rate-limit abusive or accidental repeated actions.
- No accounts or personal data are needed. Player display names are temporary session data.

## Implementation sequence

1. Stabilise CI and the shared protocol types.
2. Confirm the actual public Hearth SDK and host-runtime APIs before writing the adapter; do not guess SDK method names.
3. Implement a Node host runtime and local LAN provider as the first end-to-end reference host.
4. Connect the web lobby to that provider and test two browser devices on a private LAN.
5. Implement the Android host wrapper against Hearth's Android runtime.
6. Test travel-router and hotspot topologies, including client isolation and reconnect cases.
7. Add the internet provider behind the same provider interface.

## Explicit platform limitation

A PWA is installable but does not gain permission to run a background TCP/WebSocket server simply because it is installed. iOS and Android browser clients can join; hosting requires a supported native or Node host runtime.
