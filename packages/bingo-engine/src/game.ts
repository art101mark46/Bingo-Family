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
  return { ...state, players: [...state.players, player] };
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

export function pauseGame(state: GameState): GameState {
  if (state.phase !== "playing") throw new Error("Only a running game can be paused.");
  return { ...state, phase: "paused" };
}

export function resumeGame(state: GameState): GameState {
  if (state.phase !== "paused") throw new Error("The game is not paused.");
  return { ...state, phase: "playing" };
}
