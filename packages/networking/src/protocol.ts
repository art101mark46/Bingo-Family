import type { GameState, WinType } from "@bingo/bingo-engine";

/** Increment when wire-level message shapes change incompatibly. */
export const NETWORK_PROTOCOL_VERSION = 1 as const;

export interface SessionPlayer {
  readonly id: string;
  readonly name: string;
  readonly connected: boolean;
  readonly ready: boolean;
}

export interface SessionSnapshot {
  readonly protocolVersion: typeof NETWORK_PROTOCOL_VERSION;
  readonly roomCode: string;
  readonly hostPlayerId: string;
  readonly players: readonly SessionPlayer[];
  readonly game: GameState;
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
  | { readonly type: "game.updated"; readonly game: GameState }
  | { readonly type: "session.closed"; readonly reason: string };

export interface EventEnvelope<TEvent extends ServerEvent = ServerEvent> {
  readonly protocolVersion: typeof NETWORK_PROTOCOL_VERSION;
  readonly sequence: number;
  readonly emittedAt: number;
  readonly event: TEvent;
}

/** Validate the common envelope before attempting to process a wire message. */
export function isProtocolEnvelope(value: unknown): value is {
  readonly protocolVersion: number;
} {
  return typeof value === "object"
    && value !== null
    && "protocolVersion" in value
    && typeof value.protocolVersion === "number";
}
