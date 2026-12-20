import { describe, expect, it } from "vitest";
import { addPlayer, createGame, drawNumber, generateTicket, markNumber, setReady, startGame } from "../src/index.js";

describe("authoritative ticket marking", () => {
  it("marks only a called number on the player's own ticket", () => {
    const hostTicket = generateTicket("host-ticket");
    const guestTicket = generateTicket("guest-ticket");
    const hostNumber = hostTicket.rows.flat().find((value): value is number => value !== null)!;
    const hostNumbers = new Set(hostTicket.rows.flat().filter((value): value is number => value !== null));
    const guestNumber = guestTicket.rows.flat().find((value): value is number => value !== null && !hostNumbers.has(value))!;
    let game = createGame();
    game = addPlayer(game, { id: "host", name: "Host", ticket: hostTicket, connected: true });
    game = addPlayer(game, { id: "guest", name: "Guest", ticket: guestTicket, connected: true });
    game = startGame(setReady(game));

    expect(() => markNumber(game, "host", hostNumber, true)).toThrow("after it has been called");
    expect(() => markNumber(game, "host", guestNumber, true)).toThrow("not on your ticket");

    game = drawNumber(game, hostNumber);
    game = markNumber(game, "host", hostNumber, true);
    expect(game.players.find((player) => player.id === "host")?.markedNumbers).toEqual([hostNumber]);
    expect(game.players.find((player) => player.id === "guest")?.markedNumbers).toEqual([]);

    game = markNumber(game, "host", hostNumber, false);
    expect(game.players.find((player) => player.id === "host")?.markedNumbers).toEqual([]);
  });

  it("does not allow ticket marking outside active play", () => {
    const ticket = generateTicket("host-ticket");
    const number = ticket.rows.flat().find((value): value is number => value !== null)!;
    const game = addPlayer(createGame(), { id: "host", name: "Host", ticket, connected: true });
    expect(() => markNumber(game, "host", number, true)).toThrow("during play");
  });
});
