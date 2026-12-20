# Bingo-Family

A mobile-first, multiplayer British 90-ball bingo game for family and friends.

## Project goals

- Play from phones, tablets and desktop browsers without accounts.
- Create a room with a short join code and QR-friendly local join URL.
- Support manual and automatic number calling.
- Provide an animated caller and a separate presentation screen.
- Support one-line, two-line and full-house claims with authoritative validation.
- Make internet-free local multiplayer a first-class mode through [Hearth](https://github.com/art101mark46/Hearth).
- Target multiple host topologies: a Node.js Bingo authority with either a Node or Android Hearth relay; a native Android Bingo authority is a later milestone.
- Let iOS, Android and desktop browsers join as clients.
- Work over either a standalone travel router or a host-device hotspot, without requiring WAN access.
- Deploy as a lightweight Docker stack, suitable for Unraid and a reverse proxy.

## Development status

The project has its 90-ball engine, initial web shell, versioned networking protocol, a source-verified Hearth adapter and the first authoritative session/host coordinator. The implementation is in progress: the private-LAN HTTP admission service, runnable Node bootstrap and lobby UI integration are still outstanding. See [LAN Host Runtime](docs/LAN_HOST_RUNTIME.md) and [Local Multiplayer Architecture](docs/LOCAL_MULTIPLAYER_ARCHITECTURE.md).

## Technology

- React + TypeScript + Vite + PWA
- pnpm workspaces
- Framework-independent TypeScript game engine
- Vitest for tests
- Transport-neutral, versioned multiplayer protocol
- Hearth for local/offline networking
- A separate internet transport adapter for remote play
- Docker for deployment

## Host and client support

| Device | Role |
| --- | --- |
| Windows/Linux/macOS laptop or mini PC with the Bingo Family Node host runtime | Authoritative game host; can also run the Hearth Node relay |
| Android phone/tablet running Hearth | Hearth relay and player client; Bingo authority remains on the Node host in this first milestone |
| iPhone/iPad browser or PWA | Player |
| Desktop browser | Player |

A browser PWA is a client, not a general-purpose LAN server. Hosting is provided by a supported Node.js or native Android runtime. See the architecture document for network requirements and limitations.

## Requirements

- Node.js 22+
- pnpm 9+

## Getting started

```bash
pnpm install
pnpm dev
```

Run tests:

```bash
pnpm test
```

Build:

```bash
pnpm build
```

## Repository layout

```text
apps/
  web/                 React PWA
packages/
  bingo-engine/        Pure 90-ball rules and game state
  networking/          Transport-neutral multiplayer contract and protocol
  networking-mock/     Local development adapter
  host-runtime/        Authoritative Bingo session and Node host coordinator
docs/
  LOCAL_MULTIPLAYER_ARCHITECTURE.md
```

## Architecture principles

1. The game engine contains no UI, browser or networking dependencies.
2. The host is authoritative for draws, game state and claim validation.
3. Local and internet transports implement the same networking contract.
4. Reconnecting clients receive a current snapshot before resuming live events.
5. Local play requires no player accounts, cloud services or database.
6. Local join QR codes contain a direct LAN address; discovery is a convenience, not a dependency.

## Licence

MIT. See [LICENSE](LICENSE).
