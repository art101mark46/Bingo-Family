# Roadmap

## Milestone 1 — Foundation
- [x] Public repository and pnpm monorepo
- [x] Framework-independent 90-ball bingo engine
- [x] Ticket generation and validation
- [x] Game lifecycle, number drawing and claim validation
- [x] Networking provider contract and mock adapter
- [x] Versioned client/host command and event protocol
- [x] Initial mobile-first web shell
- [x] Docker deployment foundation
- [ ] Confirm CI is green

## Milestone 2 — Hearth local host and LAN sessions
- [x] Pin Hearth source as a Git submodule at a reviewed commit
- [x] Confirm the Hearth SDK public API shape and reconnect subscription-ack timing from source
- [x] Implement the transport-neutral Hearth adapter boundary
- [x] Implement authoritative session core, random player credentials, host authorization and event sequencing
- [x] Implement command deduplication and snapshot response
- [x] Add Node-side host coordinator with injected Hearth SDK client factory
- [ ] Confirm supported SDK package distribution and pin an installable release
- [x] Add initial private-LAN HTTP join/admission API and runnable Node service bootstrap (device testing pending)
- [ ] Add QR join URL containing a direct LAN address
- [ ] Complete travel-router and hotspot support and real-device testing
- [ ] LAN discovery as an optional convenience, with direct-address fallback
- [x] Client snapshot and ordered event foundations; complete reconnect flow in the UI

## Milestone 3 — Lobby and first playable cross-device session
- [x] Create-room and join-room UI
- [x] Player list, names, ready state and host start control
- [x] Polling-based room updates over the host HTTP API
- [x] Authoritative host-controlled number drawing
- [x] Player ticket marking validated against the player's own ticket and called numbers
- [x] Per-player ticket snapshots; other players' tickets are redacted from snapshots and broadcasts
- [x] Idempotent number-draw requests
- [ ] QR invite link with direct LAN address
- [ ] Test one host and at least two browser clients on a private LAN
- iOS/Android/desktop browser clients
- Clear handling of networks that block device-to-device traffic

## Milestone 4 — Complete 90-ball game
- [x] Initial ticket display and marking
- [x] Manual host-controlled number calling
- [ ] Automatic calling
- Caller history and remaining-number display
- Claim submission, host verification and winner flow

## Milestone 5 — Presentation and reliability
- Full-screen caller display and separate spectator link
- Animated numbered ball draw and spoken announcements
- Client reconnect and state resynchronisation
- Graceful host shutdown and recovery messaging
- PWA installability and offline application shell
- Unraid deployment documentation

## Milestone 6 — Internet multiplayer
- Separate internet transport adapter using the shared protocol
- Remote room joining and secure session handling
- Optional cross-network play without changing the bingo engine

## Milestone 7 — Hearth developer integration
- Reusable adapter package and examples
- Documented host/client integration patterns
- Publish supported host runtime matrix and LAN troubleshooting guide
