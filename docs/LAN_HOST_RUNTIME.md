# Bingo Family LAN host runtime

## Implemented first slice

- `@bingo/host-runtime` owns six-digit room codes, opaque session/channel IDs, player admission tokens, device binding, host-only authorization, authoritative 90-ball game state, command deduplication and monotonically increasing host event sequences.
- `@bingo/networking` includes a Hearth adapter based on the verified `@hearth/client` 0.1.0 public API.
- Every message uses the agreed `GameEnvelope` (`kind`, `version`, `gameId`, `sessionId`, `eventId`, `payload`) and one `bf1.<opaque-session-id>` channel per session.
- The adapter exposes the sender's Hearth device UUID to the host authority. The authority only trusts it after the separate admission operation binds a valid player token to that UUID.
- The adapter handles Hearth 0.1.0 reconnect readiness correctly: the SDK emits `reconnected` before automatic subscription acknowledgement, so the adapter explicitly awaits `subscribe(channel)` before notifying consumers that it is ready.
- Snapshot requests produce a complete authoritative snapshot with the corresponding host event sequence. Client-side `EventSequenceTracker` detects duplicates and gaps.

## Node service boundary

`BingoHostRuntime` coordinates one authoritative session process with an injected Hearth SDK client factory. It exposes room creation, joining, device admission, snapshot retrieval and shutdown for a Node service to call. It deliberately does not open an HTTP listener or expose a public endpoint.

The repository inspection confirms the Hearth client API and current source package version (`@hearth/client` 0.1.0), but does not establish a published npm release or a supported Git dependency install path (the client package depends on the sibling `@hearth/protocol` workspace package). Bingo Family therefore avoids an unverified dependency. The actual Node bootstrap must inject a supported SDK build after the Hearth maintainer confirms its distribution route.

## Security and deployment

Hearth v1 is trusted-LAN only. Never expose its plain WebSocket endpoint directly to the public internet. The Node host's join/admission API must bind only to the private LAN, rate-limit attempts, validate player tokens and keep tokens out of channel messages, QR URLs and logs. Internet play requires a separate secure transport.

## Remaining validation

- Run CI typecheck, tests and build on this branch.
- Add the private-LAN HTTP join/admission listener and deployment container once the SDK distribution route is confirmed.
- Test the adapter against Node and Android Hearth servers.
- Test two real browser devices on a travel router or hotspot with WAN disconnected.

## Development checks

From the repository root:

```bash
pnpm --filter @bingo/networking test
pnpm --filter @bingo/host-runtime test
pnpm typecheck
pnpm test
pnpm build
```

The tests use an in-memory Hearth client to verify reconnect readiness; they do not replace a live integration test against the Node and Android relay implementations.
