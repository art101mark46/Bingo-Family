export type GamePhase = "lobby" | "ready" | "playing" | "claim-pending" | "completed" | "paused";

export type WinType = "line" | "two-lines" | "full-house";

export interface BingoTicket {
  readonly id: string;
  /** Three rows of nine cells. null represents a blank cell. */
  readonly rows: readonly [
    readonly (number | null)[],
    readonly (number | null)[],
    readonly (number | null)[],
  ];
}

export interface Player {
  readonly id: string;
  readonly name: string;
  readonly ticket: BingoTicket;
  readonly connected: boolean;
  /** Numbers the player has marked on their own ticket. */
  readonly markedNumbers?: readonly number[];
}

export interface PendingClaim {
  readonly playerId: string;
  readonly winType: WinType;
  readonly submittedAt: number;
}

export interface GameState {
  readonly phase: GamePhase;
  readonly players: readonly Player[];
  readonly calledNumbers: readonly number[];
  readonly remainingNumbers: readonly number[];
  readonly pendingClaim: PendingClaim | null;
  readonly winnerIds: readonly string[];
  readonly allowMultipleWinners: boolean;
}

export interface ClaimValidation {
  readonly valid: boolean;
  readonly winType: WinType | null;
  readonly reason?: string;
}
