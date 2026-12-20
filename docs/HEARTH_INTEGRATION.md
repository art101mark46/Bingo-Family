# Hearth integration contract

**Status:** Draft application-side contract based on the public Hearth source inspected on 20 December 2026.
**Scope:** Bingo Family's use of Hearth as a LAN message relay. This does not change Hearth's wire protocol.
**Ownership:** Bingo Family owns this document and its adapter. Hearth-owned changes must be agreed with and implemented by the Hearth maintainer.

## 1. Verified baseline

The inspected Hearth source currently documents and implements:

- Hearth wire protocol v1 (magic value hearth/1), JSON text frames over WebSocket at /ws.
- TypeScript SDK package @hearth/client version 0.1.0, depending on @hearth/protocol 0.1.0.
- SDK methods: connect, disconnect, reconnect, subscribe, unsubscribe, publish, hereNow, ping, addListener and removeListener.
- Message events expose channel, message, optional meta, from, timetoken and ts. Status events include connected, reconnected, reconnecting, disconnected and error.
- Subscriptions are restored by the SDK after reconnect. Presence is per device UUID per channel, with a configurable grace period (default 5 seconds).
- Android and Node servers implement the same relay protocol. Android does not currently serve arbitrary game files; Node can serve static files.
- Hearth v1 has no rooms, message history/replay, per-player accounts, per-player authorization or application-level command deduplication.

The SDK packages are currently version 0.1.0 in source. Do not assume a public registry release exists; pin a tested release or Git commit once the distribution method is agreed.

## 2. Responsibility boundary

**Hearth provides:** LAN WebSocket transport, pub/sub channels, device presence, shared-passcode admission, timetokens, SDK reconnection and subscription restoration.

**Bingo Family provides:** game rooms, player identities, reconnect credentials, host authority, authorization of every game command, game state, event sequence numbers, duplicate-command protection, snapshots, claim validation and game lifecycle.

Hearth is a relay, not the Bingo game host. The authoritative Bingo session must run in an application-controlled host process/runtime. A Node Hearth server is not itself a Bingo host. An Android Hearth server is not itself a Bingo host. If authority runs in a browser, that browser must remain active and reachable; this is a Bingo runtime decision, not a Hearth feature.

## 3. Channel convention

Use one channel per Bingo Family room: bf1.<opaque-session-id>

- bf1 identifies the Bingo Family channel convention, not the Hearth wire protocol version.
- opaque-session-id is a cryptographically random, channel-safe identifier of 16–32 characters.
- Do not use a human-readable room code as the channel name or as a credential.
- Do not put player names, reconnect tokens or personal/secrets data in channel names.
- Hearth channel names allow 1–128 characters from A-Z a-z 0-9 . _ : ~ -.
- The room code resolves to connection details and a session credential through the Bingo Family join flow. Hearth does not resolve room codes.
- A channel name is a routing identifier, not authorization. Anyone who knows it can subscribe unless the application adds admission controls.

## 4. Application message envelope

Every Bingo Family payload published as Hearth's message uses this logical envelope:

- app: "bingo-family"
- appProtocol: 1
- sessionId: opaque session identifier
- messageId: unique random message identifier
- kind: "command" | "event" | "snapshot-request" | "snapshot"
- payload: typed Bingo Family payload

Publish the envelope as Hearth's message. Use Hearth meta only for optional diagnostics; do not split required game semantics between message and meta.

Reject messages with an unexpected app, appProtocol, sessionId, kind, malformed payload or unsupported version. Keep payloads JSON-serializable and comfortably below Hearth's default 65,536-byte WebSocket message limit.

The Hearth from.uuid value is transport/device metadata, not a trusted Bingo player identity. The Bingo Family application protocol version is independent of Hearth protocol version 1. Breaking changes to this envelope must be versioned in Bingo Family.

## 5. Commands, authority and identity

The existing Bingo Family application types in packages/networking/src/protocol.ts remain authoritative:

- Client commands include session.request-snapshot, player.set-ready, host start/pause/resume/draw/resolve actions, player mark actions and player claim submissions.
- Host events include session snapshots, player joined/updated/left, game updates and session closure.
- CommandEnvelope carries protocolVersion, commandId, playerId, sentAt and the typed command.
- EventEnvelope carries protocolVersion, sequence, emittedAt and the typed event.

The adapter must not grant authority based on a client-supplied playerId, isHost flag, device UUID, display name or hidden UI controls. The authoritative host validates a per-session reconnect/admission credential and maps it to a server-side player record. Host-only commands are rejected unless the authenticated session role is host.

Hearth's optional shared secret is a server-wide passcode, not per-player identity or role-based authorization. It may protect a trusted family LAN, but it does not replace Bingo Family authorization. Do not expose a shared passcode in a public URL or source control.

Hearth presence is per device UUID, not per Bingo player. Multiple tabs sharing one UUID count as one Hearth occupant. Bingo Family player presence must be derived from authenticated player/session state; Hearth presence is only a transport signal.

## 6. Ordering, delivery and duplicate protection

Hearth v1 provides FIFO writes per connection and monotonically increasing opaque decimal timetokens. It does not provide durable history or replay. A Hearth timetoken is not a Bingo game sequence.

- The authoritative host assigns monotonically increasing EventEnvelope.sequence values to accepted state-changing events.
- Clients apply events in sequence. Ignore duplicates. If a sequence gap is detected, stop applying later events and request a fresh snapshot.
- Every command has a unique commandId. The host records processed command IDs for the session and must not apply a duplicate command twice.
- Do not infer global ordering from arrival order across different publishers. The host is the serialization point for game state.
- A successful Hearth publish acknowledgement means the relay accepted the publish; it does not mean the game host accepted or applied the command.

## 7. Reconnect and snapshot recovery

- Treat Hearth reconnecting/disconnected as transport state, not proof that a Bingo player has left.
- Hearth restores subscriptions after reconnect. On reconnected, Bingo Family requests a fresh authoritative snapshot.
- A client must not assume it received messages published while disconnected: Hearth v1 has no replay.
- The host responds with a full SessionSnapshot including current game state and latest eventSequence. The client replaces local state from the snapshot, then applies subsequent events.
- Use Bingo Family's reconnect credential to resume a player identity. A new Hearth UUID is not proof of entitlement to rejoin.
- If the host process is gone, the session ends in the initial implementation. Host migration and durable host restart recovery are out of scope.

The exact point at which the SDK emits reconnected relative to completion of automatic resubscription must be confirmed with the Hearth maintainer before relying on it.

## 8. Presence and lifecycle

Subscribe each admitted client to the room channel. Use Hearth presence/hereNow as an advisory view of connected devices only. The host owns player connected/disconnected state and its grace-period policy.

The host explicitly publishes player.joined, player.updated and player.left application events. Do not translate every raw Hearth presence frame directly into a Bingo player event: reconnect grace, multiple tabs and device/player identity differ.

## 9. Errors and limits

Normalize SDK errors while preserving their Hearth error code for diagnostics. Documented codes include AUTH_FAILED, BAD_FRAME, NOT_HELLO, UNKNOWN_TYPE, INVALID_CHANNEL, TOO_MANY_CHANNELS, PROTOCOL_MISMATCH, TOO_LARGE, CONNECTION_CLOSED, NOT_CONNECTED, REQUEST_TIMEOUT and SERVER_ERROR.

- Do not blindly retry a failed publish unless the application message has a stable messageId and the host deduplicates commandId.
- Surface a recoverable reconnecting state in the UI.
- Validate received JSON at the adapter boundary; TypeScript types do not validate runtime data.
- Do not rely on UDP discovery from a browser. Browser clients need the relay host/IP and port, or a page served by the Node Hearth server so Hearth.fromLocation() can be used. Android relay address can be entered or encoded in the join QR code.

## 10. Compatibility matrix

| Capability | Hearth v0.1.0 source | Bingo Family requirement | Result |
| --- | --- | --- | --- |
| WebSocket pub/sub | Channels, JSON messages, publish/subscribe | Room-scoped command/event transport | Compatible with app envelope |
| Presence | Device UUID per channel; grace period | Player connected state | Advisory only; app maps identity |
| Reconnect | SDK reconnects and resubscribes | Snapshot after reconnect | Compatible; confirm event timing |
| Ordering | FIFO per connection; opaque timetokens | Authoritative event sequence | App supplies sequence |
| History/replay | Not implemented | Recover missed state | Snapshot required |
| Rooms | Not implemented | Room code and membership | Bingo Family implements rooms |
| Per-player auth/roles | Shared server passcode only | Player and host authorization | Bingo Family implements |
| Idempotency | No application command dedupe | Prevent duplicate game actions | Bingo Family host implements |
| Browser discovery | No browser UDP | Direct join URL | QR/direct address required |
| Android game hosting | Android app runs relay only; no static game hosting | Separate game authority/UI | Separate app runtime required |
| Node game hosting | Node server is relay; can optionally serve static files | Separate game authority | Bingo Family implements host process |

## 11. Adapter acceptance tests

1. Connect to Node and Android Hearth servers using the same adapter configuration shape.
2. Join a room channel and receive a message published by another client.
3. Ignore messages with wrong app protocol or session ID.
4. Reject malformed payloads and unknown message kinds safely.
5. Drop the connection, allow SDK reconnect/resubscribe, and verify the adapter requests and applies a fresh snapshot.
6. Deliver a duplicate command and verify the host applies it once.
7. Simulate an event sequence gap and verify the client requests a snapshot.
8. Verify a client cannot issue host-only commands by changing its UI or spoofing playerId.
9. Verify Hearth presence timeout does not remove a Bingo player before Bingo Family's own grace period expires.
10. Verify a missing host/ended session is reported clearly; do not imply host migration.

## 12. Open coordination items for Hearth

These are questions for the Hearth maintainer, not unilateral change requests:

1. Confirm intended SDK distribution path and release/tag policy for @hearth/client and @hearth/protocol (source currently says 0.1.0).
2. Confirm whether the TypeScript SDK public API and event shapes are considered stable for external integrations at this milestone.
3. Confirm compatibility policy for Hearth wire protocol v1 and the Android/Node cross-implementation test.
4. Confirm whether SDK reconnected fires only after automatic resubscription completes, or whether consumers should wait for another readiness signal.
5. Confirm whether Android passcode and browser-origin behaviour are intentionally designed for trusted LAN use only.

No Hearth source changes are requested here. Resolve these items with the Hearth maintainer before treating this draft as a jointly approved contract.
