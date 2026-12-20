import { describe, expect, it } from "vitest";
import { addPlayer, createGame, drawNumber, setReady, startGame } from "./game.js";
import { generateTicket } from "./ticket.js";
import { getWinType, submitClaim, resolveClaim } from "./claims.js";

describe("game lifecycle", () => {
  it("moves from lobby to play and draws each number only once", () => {
    const player = { id: "p1", name: "Alex", ticket: generateTicket("t1"), connected: true };
    const ready = setReady(addPlayer(createGame(), player));
    const playing = startGame(ready);
    const next = drawNumber(playing, 42);
    expect(next.calledNumbers).toContain(42);
    expect(() => drawNumber(next, 42)).toThrow();
  });

  it("recognises and resolves a valid claim", () => {
    const ticket = generateTicket("t1");
    const numbers = ticket.rows[0].filter((value): value is number => value !== null);
    expect(getWinType(ticket, numbers)).toBe("line");

    const player = { id: "p1", name: "Alex", ticket, connected: true };
    let state = startGame(setReady(addPlayer(createGame(false), player)));
    for (const number of numbers) state = drawNumber(state, number);
    state = submitClaim(state, "p1", "line", 1000);
    expect(state.phase).toBe("claim-pending");
    state = resolveClaim(state, true);
    expect(state.phase).toBe("completed");
    expect(state.winnerIds).toContain("p1");
  });
});
