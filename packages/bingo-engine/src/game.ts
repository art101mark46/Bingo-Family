import type { GameState, Player } from "./types.js";
import { MAX_NUMBER, MIN_NUMBER } from "./ticket.js";

export function createGame(allowMultipleWinners = true): GameState {
  return {
    phase: "lobby",
    players: [],
    calledNumbers: [],
    remainingNumbers: Array.from(
      { length: MAX_NUMBER - MIN_NUMBER + 1 },
      (_, index) => index + MIN_NUMBER,
    ),
    pendingClaim: null,
    winnerIds: [],
    allowMultipleWinners,
  };
}

export function addPlayer(state: GameState, player: Player): GameState {
  if (state.phase !== "lobby") throw new Error("Players can only join in the lobby.");
  if (state.players.some((existing) => existing.id === player.id)) {
    throw new Error("That player is already in this game.");
  }
  return {
    ...state,
    players: [...state.players, { ...player, markedNumbers: player.markedNumbers ?? [] }],
  };
}

export function setReady(state: GameState): GameState {
  if (state.phase !== "lobby" && state.phase !== "ready") {
    throw new Error("The game cannot be made ready in its current phase.");
  }
  if (state.players.length === 0) throw new Error("At least one player is required.");
  return { ...state, phase: "ready" };
}

export function startGame(state: GameState): GameState {
  if (state.phase !== "ready") throw new Error("The game is not ready to start.");
  return { ...state, phase: "playing" };
}

export function drawNumber(state: GameState, number?: number): GameState {
  if (state.phase !== "playing") throw new Error("Numbers can only be called during play.");
  if (state.remainingNumbers.length === 0) throw new Error("All numbers have been called.");

  const selected = number ?? state.remainingNumbers[Math.floor(Math.random() * state.remainingNumbers.length)]!;
  if (!Number.isInteger(selected) || !state.remainingNumbers.includes(selected)) {
    throw new Error("That number is invalid or has already been called.");
  }

  return {
    ...state,
    calledNumbers: [...state.calledNumbers, selected],
    remainingNumbers: state.remainingNumbers.filter((candidate) => candidate !== selected),
  };
}

/** Apply a player's ticket mark on the authoritative game state. */
export function markNumber(state: GameState, playerId: string, number: number, marked: boolean): GameState {
  if (state.phase !== "playing") throw new Error("Tickets can only be marked during play.");
  if (!Number.isInteger(number) || number < MIN_NUMBER || number > MAX_NUMBER) {
    throw new Error("Bingo numbers must be integers from 1 to 90.");
  }
  const player = state.players.find((candidate) => candidate.id === playerId);
  if (!player) throw new Error("Player not found.");
  if (!player.ticket.rows.some((row) => row.includes(number))) {
    throw new Error("That number is not on your ticket.");
  }
  if (marked && !state.calledNumbers.includes(number)) {
    throw new Error("You can only mark a number after it has been called.");
  }
  const current = player.markedNumbers ?? [];
  const next = marked
    ? (current.includes(number) ? current : [...current, number])
    : current.filter((value) => value !== number);
  if (next === current) return state;
  return {
    ...state,
    players: state.players.map((candidate) =>
      candidate.id === playerId ? { ...candidate, markedNumbers: next } : candidate),
  };
}

export function pauseGame(state: GameState): GameState {
  if (state.phase !== "playing") throw new Error("Only a running game can be paused.");
  return { ...state, phase: "paused" };
}

export function resumeGame(state: GameState): GameState {
  if (state.phase !== "paused") throw new Error("The game is not paused.");
  return { ...state, phase: "playing" };
}
