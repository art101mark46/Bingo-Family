# Hearth integration contract

**Status:** Bingo Family application-side integration contract, aligned with Hearth v1 guidance and SDK source at Hearth main commit `9f745b04822d9322e7a390b896eda4e8837a1f6b`.
**Scope:** Bingo Family's use of Hearth as a LAN message relay. This document does not change Hearth's wire protocol or define Hearth-owned APIs.
**Ownership:** Bingo Family owns this document, its adapter and game-host runtime. Hearth-owned changes must be agreed with and implemented by the Hearth maintainer.

## 1. Verified Hearth v1 baseline

Hearth v1 provides:

- WebSocket JSON pub/sub at `/ws` (default TCP port `8080)).
- Named channels and per-connection subscriptions.
- Per-device, per-channel presence and `hereNow`.
- Heartbeat-based dead-connection detection.
- SDK reconnection and automatic subscription restoration.
- Optional shared-passcode admission.
- Node.js and native Android relay implementations.

The SDK exposes `connect`, `disconnect`, `reconnect`, `subscribe`, `unsubscribe`, `publish`, `hereNow`, `ping`, `addListener` and `removeListener`. Message events contain `channel`, `message`, optional `meta`, `from`, `timetoken` and `ts`. Status events include `connected`, `reconnected`, `reconnecting`, `disconnected` and `error`.

The current repository source identifies `@hearth/client` and `@hearth/protocol` as package version `0.1.0`. That package version is not the Hearth wire protocol version. Do not assume a registry release exists: Bingo Family must pin a tested package release or repository commit once the distribution route is confirmed.

Hearth is a relay, not a game server. It does not provide application rooms, player accounts/roles, authoritative game state, durable message history, replay, exactly-once delivery or application command deduplication.

## 2. Responsibility boundary

**Hearth provides:** LAN WebSocket transport, pub/sub channels, device presence, shared-passcode admission, timetokens, SDK reconnection and subscription restoration.

**Bingo Family provides:** room codes and membership, player identity and reconnect credentials, host authority, command authorization, game state, event sequencing, command deduplication, snapshots, claim validation and game lifecycle.

The authoritative Bingo session runs in a Bingo Family application host process/runtime. A Node Hearth server is not itself a Bingo host. The Android Hearth app runs the relay and does not provide the Bingo game authority. A browser-hosted authority is a separate design with foreground/background reliability limitations; iOS/iPadOS PWA clients are joiners, not dependable listening-server hosts.

## 3. Channel convention

For the MVP, use **one Hearth channel per Bingo Family session**:

`bf1.<opaque-session-id>`

- `bf1` identifies Bingo Family's channel naming convention, not the Hearth wire protocol version.
- The opaque session ID must be cryptographically random, channel-safe and 16–32 characters.
- Do not use the short human-readable room code as the channel name or as authorization.
- Do not put player names, reconnect credentials or secrets in channel names.
- Hearth channel names permit 1–128 characters from `A-Z a-z 0-9 . _ : ~ -`.
- The room code resolves through the Bingo Family join flow to relay connection details, the opaque session ID and an application admission credential.
- A channel name is a routing identifier, not authorization. Anyone who knows it can subscribe unless Bingo Family admission checks reject them.

Separate lobby/events/presence channels are deliberately deferred. Revisit only if a concrete scale, audience-separation or traffic-isolation requirement justifies the added complexity.

## 4. Application message envelope

Every Bingo Family message published as Hearth's `message` uses the generic application envelope recommended by Hearth:

```ts
type GameEnvelope<T> = {
  kind: 'command' | 'event' | 'snapshot-request' | 'snapshot';
  version: 1;             // Bingo Family application-envelope schema version
  gameId: 'bingo-family';
  sessionId: string;       // opaque Bingo Family session ID
  eventId: string;         // unique ID for this published envelope
  payload: T;              // typed Bingo Family payload
};
```

This is an application-level convention, not a built-in Hearth type. The `kind` identifies the message category; the `payload` contains the existing typed Bingo Family protocol object appropriate to that category.

For commands, the payload retains Bingo Family's `CommandEnvelope` including its unique `commandId`, `playerId`, `sentAt` and typed command. For events, the payload retains Bingo Family's `EventEnvelope` including host-assigned `sequence`, `emittedAt` and typed event. Snapshot request and snapshot payloads use the corresponding networking types. `eventId` is a transport-envelope identifier; it does not replace `commandId` or the host event sequence.

Publish the complete envelope as Hearth's `message`. Hearth `meta` is optional diagnostics only; do not split required game semantics between `message` and `meta`.

Reject envelopes with an unexpected `gameId`, `version`, `sessionId`, unsupported `kind`, duplicate/invalid identifiers or malformed payload. Keep payloads JSON-serializable and comfortably below Hearth's default 65,536-byte WebSocket message limit.

Keep these version concepts distinct:

- **Hearth wire protocol version:** currently `1`, negotiated in the Hearth `hello`/`welcome` handshake.
- **Hearth package version:** currently `0.1.0` in repository source; distribution/release availability must be confirmed.
- **Bingo Family application-envelope version:** `GameEnvelope.version`, currently `1`.
- **Bingo Family domain protocol version:** the version already represented by the typed networking payloads; evolve it deliberately with the application protocol.

Do not infer wire compatibility from a package version. Check the negotiated Hearth protocol and the pinned/tested release or commit.

## 5. Commands, authority and identity

The existing Bingo Family types in `packages/networking/src/protocol.ts` remain the domain contract:

- Client commands include snapshot requests, ready changes, host start/pause/resume/draw/resolve actions, player mark actions and player claim submissions.
- Host events include session snapshots, player joined/updated/left, game updates and session closure.
- `CommandEnvelope` carries `protocolVersion`, `commandId`, `playerId`, `sentAt` and the typed command.
- `EventEnvelope` carries `protocolVersion`, `sequence`, `emittedAt` and the typed event.

The adapter must not grant authority based on a client-supplied `playerId`, `isHost` flag, Hearth device UUID, display name or hidden UI controls. The authoritative host validates a per-session admission/reconnect credential and maps it to a server-side player record. Host-only commands are rejected unless the authenticated session role is host.

Hearth's optional shared secret is a server-wide passcode, not per-player identity or role-based authorization. It does not replace Bingo Family authorization. Never expose a shared passcode in a public URL or source control.

Hearth's `from.uuid` and presence identify transport devices, not authenticated Bingo players. Multiple connections using one UUID count as one Hearth occupant. Bingo Family player presence is derived from authenticated player/session state.

## 6. Ordering, delivery and duplicate protection

Hearth v1 provides FIFO processing/writes per connection and opaque monotonically increasing server timetokens. It does not guarantee a total order across publishers/connections, durable history, replay, exactly-once delivery or at-least-once delivery. A publish acknowledgement means the relay accepted the publish; it does not mean the Bingo host accepted or applied the command.

- The authoritative Bingo host serializes state changes and assigns monotonically increasing event sequence values.
- Clients apply host events in sequence, ignore duplicates and request a fresh snapshot if a sequence gap is detected.
- Every command has a unique `commandId`. The host records processed command IDs for the session and never applies a duplicate command twice.
- Every published envelope has a unique `eventId`; it is not a substitute for command deduplication or the host event sequence.
- Do not infer global ordering from relay arrival order across different publishers.
- If a connection drops around a publish, the sender may not know whether the relay accepted it. Retrying can create a duplicate, so the host must deduplicate state-changing commands.

## 7. Reconnect and snapshot recovery

- Treat `reconnecting`/`disconnected` as transport state, not proof that a Bingo player has left.
- Hearth automatically restores remembered subscriptions after a successful reconnect.
- After reconnect, Bingo Family must request a fresh authoritative snapshot. Hearth v1 does not retain or replay messages published while a client was away.
- The host responds with a full session snapshot including current game state and latest event sequence. The client replaces its local state from the snapshot, then applies subsequent host events.
- Use Bingo Family's reconnect credential to resume a player identity. A Hearth UUID is not proof of entitlement to rejoin.
- If the host process is gone, the session ends in the initial implementation. Host migration and durable host restart recovery are out of scope.

**Verified readiness behaviour:** In `@hearth/client` 0.1.0 at Hearth commit `9f745b04822d9322e7a390b896eda4e8837a1f6b`, `onWelcome()` starts asynchronous subscription restoration via `syncSubscriptions()` and then immediately emits `reconnected`. Therefore `reconnected` does **not** mean the channel subscription has been acknowledged. Bingo Family's adapter calls and awaits `subscribe(channel)` in its `reconnected` handler; the SDK's remembered subscription waiter resolves when the server acknowledges the subscription. This behaviour is source-verified and covered by an adapter unit test; live Node/Android interoperability remains to be tested.

## 8. Presence and lifecycle

Use Hearth presence/`hereNow` as an advisory view of connected devices only. The Bingo host owns player connected/disconnected state and its grace-period policy.

The host explicitly publishes player-joined, player-updated and player-left application events. Do not translate every raw Hearth presence frame directly into a Bingo player event: Hearth's per-device identity, multiple connections and reconnect grace period differ from Bingo's player identity and lifecycle.

## 9. Security and network boundary

**Hearth v1 is for trusted local networks only.**

- The current WebSocket transport is plain `ws://` JSON; the current server implementations do not provide TLS.
- The optional shared passcode is server-wide admission, not per-player authentication or fine-grained authorization.
- UDP discovery is unauthenticated. Browser clients cannot perform UDP discovery and need a known host/IP and port (or the supported Node-hosted page/location flow).
- Do not expose the plain Hearth WebSocket service directly to the public internet.
- Do not assume that putting the current service behind a reverse proxy makes the protocol secure.
- Keep local sessions on a trusted LAN/hotspot, keep the passcode private and do not put secrets in channel names or published game messages.

Internet multiplayer is a separate future transport/security design. It requires an explicitly designed secure gateway/transport with TLS, authentication, authorization and rate limiting; it must not be achieved by exposing the current plain WebSocket endpoint.

## 10. Compatibility matrix

| Capability | Hearth v1 behaviour | Bingo Family requirement | Result |
| --- | --- | --- | --- |
| WebSocket pub/sub | Channels, JSON messages, publish/subscribe | Session command/event transport | Compatible via application envelope |
| Channel model | Named channels; no managed rooms | One channel per session for MVP | Bingo Family owns room semantics |
| Presence | Device UUID per channel; grace period | Player connected state | Advisory only; app maps identity |
| Reconnect | SDK reconnects and restores subscriptions; `reconnected` precedes the subscription ack | Await `subscribe(channel)`, then request snapshot | Adapter explicitly waits for subscription acknowledgement |
| Ordering | FIFO per connection; opaque timetokens | Authoritative event sequence | Bingo host supplies sequence |
| History/replay | Not implemented | Recover missed state | Snapshot required |
| Per-player auth/roles | Shared server passcode only | Player and host authorization | Bingo Family implements |
| Idempotency | No application command dedupe | Prevent duplicate game actions | Bingo Family host implements |
| Browser discovery | No browser UDP | Direct join details | QR/direct address required |
| Internet security | Plain WebSocket; no TLS in current servers | Secure remote play | Not compatible; separate secure transport required |

## 11. Adapter acceptance tests

1. Connect to Node and Android Hearth servers using the same adapter configuration shape.
2. Join a session channel and receive a message published by another client.
3. Ignore envelopes with the wrong `gameId`, application `version` or `sessionId`.
4. Reject malformed payloads and unknown message kinds safely.
5. Verify reconnect, subscription restoration and snapshot recovery; `reconnected` must not be treated as ready until `subscribe(channel)` resolves.
6. Deliver a duplicate command and verify the host applies it once.
7. Simulate an event sequence gap and verify the client requests a snapshot.
8. Verify a client cannot issue host-only commands by changing its UI or spoofing `playerId`.
9. Verify Hearth presence timeout does not remove a Bingo player before Bingo Family's own grace period expires.
10. Verify a missing host/ended session is reported clearly; do not imply host migration.
11. Verify the documented local setup works without WAN access and that no public plain-WebSocket endpoint is required.

## 12. Open coordination items

1. Confirm the intended distribution path and release/tag policy for `@hearth/client` and `@hearth/protocol`; no published npm release or supported Git dependency install route has been verified.
2. Confirm whether the TypeScript SDK public API and event shapes are considered stable for external integrations at this milestone.
3. Confirm the supported-version/compatibility policy for Hearth wire protocol v1 and Android/Node implementations.
4. Confirm any additional deployment guidance for the trusted-LAN security boundary.

The reconnect timing above is now source-verified. No Hearth source changes are required from Bingo Family.
