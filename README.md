# Bingo-Family

A mobile-first, multiplayer British 90-ball bingo game for family and friends.

## Project goals

- Play from phones, tablets and desktop browsers without accounts.
- Create a room with a short join code and QR-friendly URL.
- Support manual and automatic number calling.
- Provide an animated caller and a separate presentation screen.
- Support one-line, two-line and full-house claims with authoritative validation.
- Start with internet multiplayer; add local/offline multiplayer through [Hearth](https://github.com/art101mark46/Hearth) behind the same networking interface.
- Deploy as a lightweight Docker stack, suitable for Unraid and a reverse proxy.

## Development status

The repository is at the foundation stage. The first milestone establishes the monorepo, a framework-independent bingo engine, core tests, a mobile-first web shell and a mock networking adapter. Features will be added incrementally.

## Technology

- React + TypeScript + Vite + PWA
- pnpm workspaces
- Framework-independent TypeScript game engine
- Vitest for tests
- Networking adapters: mock first, PubNub next, Hearth later
- Docker for deployment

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
  networking/          Transport-neutral multiplayer contract
  networking-mock/     Local development adapter
```

## Architecture principles

1. The game engine contains no UI, browser or networking dependencies.
2. The host is authoritative for draws, game state and claim validation.
3. Clients communicate through typed game events and a transport-neutral interface.
4. Reconnecting clients will receive a current snapshot before resuming live events.
5. No player accounts or database are required for the initial family-play experience.

## Licence

MIT. See [LICENSE](LICENSE).
