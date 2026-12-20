# Bingo Family LAN host runtime

## Implemented foundation

- The host runtime owns room codes, opaque session/channel IDs, player admission tokens, device binding, host-only authorization, authoritative game state, command deduplication and event sequencing.
- The networking package includes the adapter for the reviewed Hearth 0.1.0 SDK API and waits for subscription acknowledgement after reconnect.

## Node LAN host service

The initial runnable HTTP service is in `apps/host`. It connects to an existing Hearth relay and exposes:

| Endpoint | Purpose |
|---|---|
| `GET /health` | Health check |
| `POST /api/rooms` | Create a room; requires `Authorization: Bearer BINGO_HOST_KEY` |
| `POST /api/rooms/:code/join` | Join with a player name; returns player admission credentials |
| `POST /api/rooms/:code/ready` | Set the authenticated player ready state |
| `POST /api/rooms/:code/start` | Start game; host only, minimum two players, everyone ready |
| `POST /api/rooms/:code/admit` | Bind a valid player token to the client's Hearth device UUID |
| `GET /api/rooms/:code/snapshot` | Read the session snapshot; requires player ID header and bearer token |
| `POST /api/rooms/:code/close` | Close a room; requires the host key |

The join response contains a bearer-style player token. Keep it in device memory; never put it in a QR code, URL, logs or Hearth channel messages. Snapshot access requires the player ID and token because snapshots contain private ticket data. The first browser lobby uses HTTP polling for snapshots and ready/start actions; browser Hearth subscriptions are not yet wired.

Room creation/closure require a random host key of at least 24 characters. Join/admission attempts are rate-limited per client IP. CORS is open for a separately served browser UI; the API uses no cookies. The service binds to all interfaces by default, so firewall it to the private LAN. Do not expose this API or the plain `ws://` Hearth relay to the public internet.

### Run locally

Node.js 22+ and the recursive Hearth submodule are required. Start the Hearth relay separately, then:

```bash
pnpm install
export BINGO_HOST_KEY="$(openssl rand -hex 32)"
export HEARTH_HOST="127.0.0.1"
export HEARTH_PORT="8080"
export BINGO_PORT="8090"
pnpm --filter @bingo/host-service dev
```

For phones/tablets, set `HEARTH_HOST` to the relay's LAN IPv4 address, not localhost.

Environment: `BINGO_HOST_KEY` (required); `BINGO_BIND_HOST` (default `0.0.0.0`); `BINGO_PORT` (8090); `HEARTH_HOST` (127.0.0.1); `HEARTH_PORT` (8080); `HEARTH_SECURE` (false); optional `HEARTH_SECRET`.

## Limitations still to address

- Sessions and command caches are in memory; process restart loses active games.
- The lobby currently refreshes by HTTP polling rather than browser Hearth subscriptions.
- Node is the authority; phone-hosted authority is not implemented.
- The invite link can be copied, but QR generation and automatic LAN address discovery are not implemented.
- Browser UI wiring, live Node/Android Hearth interoperability and two-device WAN-off testing remain outstanding.
- `player.mark-number` still needs authoritative game-model implementation before a complete playable game.

## Validation

CI typecheck, tests and build are required; they do not replace real LAN/device interoperability testing.
