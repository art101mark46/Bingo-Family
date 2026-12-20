import type { BingoTicket, ClaimValidation, GameState, WinType } from "./types.js";

export function getCompletedRows(ticket: BingoTicket, calledNumbers: readonly number[]): number[] {
  const called = new Set(calledNumbers);
  return ticket.rows
    .map((row, index) => ({ index, complete: row.every((number) => number === null || called.has(number)) }))
    .filter((row) => row.complete)
    .map((row) => row.index);
}

export function getWinType(ticket: BingoTicket, calledNumbers: readonly number[]): WinType | null {
  const completedRows = getCompletedRows(ticket, calledNumbers).length;
  const allNumbers = ticket.rows.flat().filter((number): number is number => number !== null);
  const completedNumbers = allNumbers.every((number) => calledNumbers.includes(number));

  if (completedNumbers) return "full-house";
  if (completedRows >= 2) return "two-lines";
  if (completedRows >= 1) return "line";
  return null;
}

export function validateClaim(state: GameState, playerId: string, requested: WinType): ClaimValidation {
  const player = state.players.find((candidate) => candidate.id === playerId);
  if (!player) return { valid: false, winType: null, reason: "Player not found." };

  const actual = getWinType(player.ticket, state.calledNumbers);
  if (!actual) return { valid: false, winType: null, reason: "The ticket has not completed a winning pattern." };

  const rank: Record<WinType, number> = { line: 1, "two-lines": 2, "full-house": 3 };
  if (rank[actual] < rank[requested]) {
    return { valid: false, winType: actual, reason: "That winning pattern has not been completed." };
  }

  return { valid: true, winType: actual };
}

export function submitClaim(state: GameState, playerId: string, winType: WinType, submittedAt = Date.now()): GameState {
  if (state.phase !== "playing") throw new Error("Claims can only be submitted during play.");
  const validation = validateClaim(state, playerId, winType);
  if (!validation.valid) throw new Error(validation.reason ?? "Invalid claim.");
  return {
    ...state,
    phase: "claim-pending",
    pendingClaim: { playerId, winType: validation.winType!, submittedAt },
  };
}

export function resolveClaim(state: GameState, accepted: boolean): GameState {
  if (state.phase !== "claim-pending" || !state.pendingClaim) {
    throw new Error("There is no claim awaiting a decision.");
  }
  if (!accepted) {
    return { ...state, phase: "playing", pendingClaim: null };
  }
  const winnerIds = state.winnerIds.includes(state.pendingClaim.playerId)
    ? state.winnerIds
    : [...state.winnerIds, state.pendingClaim.playerId];
  return {
    ...state,
    phase: state.allowMultipleWinners ? "playing" : "completed",
    pendingClaim: null,
    winnerIds,
  };
}
