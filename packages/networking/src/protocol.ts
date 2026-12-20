import type { BingoTicket, GameState, WinType } from "@bingo/bingo-engine";

/** Increment when the typed Bingo Family command/event payloads change incompatibly. */
export const NETWORK_PROTOCOL_VERSION = 1 as const;
export const GAME_ID = "bingo-family" as const;
export const GAME_ENVELOPE_VERSION = 1 as const;

export interface GameEnvelope<TPayload = unknown> {
  readonly kind: "command" | "event" | "snapshot-request" | "snapshot";
  readonly version: typeof GAME_ENVELOPE_VERSION;
  readonly gameId: typeof GAME_ID;
  readonly sessionId: string;
  readonly eventId: string;
  readonly payload: TPayload;
}

export interface SessionPlayer {
  readonly id: string;
  readonly name: string;
  readonly connected: boolean;
  readonly ready: boolean;
}

/** Per-viewer game player data. A ticket is sent only to its owner. */
export interface SessionGamePlayer {
  readonly id: string;
  readonly name: string;
  readonly connected: boolean;
  readonly ticket?: BingoTicket;
  readonly markedNumbers?: readonly number[];
}

export type PublicGameState = Omit<GameState, "players"> & { readonly players: readonly Omit<SessionGamePlayer, "ticket" | "markedNumbers">[] };

export interface SessionSnapshot {
  readonly protocolVersion: typeof NETWORK_PROTOCOL_VERSION;
  readonly roomCode: string;
  readonly hostPlayerId: string;
  readonly players: readonly SessionPlayer[];
  readonly game: Omit<GameState, "players"> & { readonly players: readonly SessionGamePlayer[] };
  readonly eventSequence: number;
}

export interface CommandEnvelope<TCommand extends ClientCommand = ClientCommand> {
  readonly protocolVersion: typeof NETWORK_PROTOCOL_VERSION;
  readonly commandId: string;
  readonly playerId: string;
  readonly sentAt: number;
  readonly command: TCommand;
}

/** Commands sent by a player to the authoritative host. */
export type ClientCommand =
  | { readonly type: "session.request-snapshot" }
  | { readonly type: "player.set-ready"; readonly ready: boolean }
  | { readonly type: "host.start-game" }
  | { readonly type: "host.pause-game" }
  | { readonly type: "host.resume-game" }
  | { readonly type: "host.draw-number" }
  | { readonly type: "player.mark-number"; readonly number: number; readonly marked: boolean }
  | { readonly type: "player.submit-claim"; readonly winType: WinType }
  | { readonly type: "host.resolve-claim"; readonly accepted: boolean };

/** Events broadcast by the authoritative host to every connected client. */
export type ServerEvent =
  | { readonly type: "session.snapshot"; readonly snapshot: SessionSnapshot }
  | { readonly type: "player.joined"; readonly player: SessionPlayer }
  | { readonly type: "player.updated"; readonly player: SessionPlayer }
  | { readonly type: "player.left"; readonly playerId: string }
  | { readonly type: "game.updated"; readonly game: PublicGameState }
  | { readonly type: "session.closed"; readonly reason: string };

export interface EventEnvelope<TEvent extends ServerEvent = ServerEvent> {
  readonly protocolVersion: typeof NETWORK_PROTOCOL_VERSION;
  readonly sequence: number;
  readonly emittedAt: number;
  readonly event: TEvent;
}

/** Validate the common domain envelope before attempting to process a wire message. */
export function isProtocolEnvelope(value: unknown): value is { readonly protocolVersion: number } {
  return typeof value === "object"
    && value !== null
    && "protocolVersion" in value
    && typeof value.protocolVersion === "number";
}

/** Validate the common game envelope before dispatching its payload. */
export function isGameEnvelope(value: unknown): value is GameEnvelope {
  if (typeof value !== "object" || value === null) return false;
  const item = value as Record<string, unknown>;
  return (item.kind === "command" || item.kind === "event" || item.kind === "snapshot-request" || item.kind === "snapshot")
    && item.version === GAME_ENVELOPE_VERSION
    && item.gameId === GAME_ID
    && typeof item.sessionId === "string"
    && typeof item.eventId === "string"
    && item.eventId.length > 0
    && "payload" in item;
}

/** Tracks host-assigned event sequence numbers and detects missed events. */
export class EventSequenceTracker {
  private current = 0;
  get lastSequence(): number { return this.current; }
  reset(sequence: number): void {
    if (!Number.isSafeInteger(sequence) || sequence < 0) throw new Error("Invalid snapshot sequence.");
    this.current = sequence;
  }
  accept(sequence: number): "next" | "duplicate" | "gap" {
    if (!Number.isSafeInteger(sequence) || sequence < 1) return "gap";
    if (sequence <= this.current) return "duplicate";
    if (sequence !== this.current + 1) return "gap";
    this.current = sequence;
    return "next";
  }
}
