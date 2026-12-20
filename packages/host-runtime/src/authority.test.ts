import { describe, expect, it } from "vitest";
import { BingoSessionAuthority } from "./authority.js";
import { EventSequenceTracker } from "@bingo/networking";

function command(sessionId: string, playerId: string, commandId: string, value: Record<string, unknown>) {
  return {
    kind: "command" as const, version: 1 as const, gameId: "bingo-family" as const,
    sessionId, eventId: `event-${commandId}`,
    payload: { protocolVersion: 1 as const, commandId, playerId, sentAt: Date.now(), command: value },
  };
}

describe("BingoSessionAuthority", () => {
  it("admits two players and binds each to a device credential", () => {
    const authority = new BingoSessionAuthority();
    const host = authority.createSession("Host");
    const guest = authority.joinSession(host.roomCode, "Guest");
    authority.authenticateDevice(host.roomCode, host.playerId, host.playerToken, "host-device");
    authority.authenticateDevice(guest.roomCode, guest.playerId, guest.playerToken, "guest-device");
    expect(authority.getSnapshot(host.roomCode).players).toHaveLength(2);
    expect(authority.getSnapshot(host.roomCode).players.every((player) => player.connected)).toBe(true);
  });

  it("rejects spoofed host commands and applies duplicate commands only once", () => {
    const authority = new BingoSessionAuthority();
    const host = authority.createSession("Host");
    const guest = authority.joinSession(host.roomCode, "Guest");
    authority.authenticateDevice(host.roomCode, host.playerId, host.playerToken, "host-device");
    authority.authenticateDevice(guest.roomCode, guest.playerId, guest.playerToken, "guest-device");
    const denied = authority.handleEnvelope("guest-device", command(host.sessionId, guest.playerId, "command-guest-1", { type: "host.start-game" }));
    expect(denied.accepted).toBe(false);
    expect(denied.reason).toContain("Only the host");
    const ready = authority.handleEnvelope("host-device", command(host.sessionId, host.playerId, "command-host-1", { type: "player.set-ready", ready: true }));
    expect(ready.accepted).toBe(true);
    const duplicate = authority.handleEnvelope("host-device", command(host.sessionId, host.playerId, "command-host-1", { type: "player.set-ready", ready: true }));
    expect(duplicate.accepted).toBe(true);
    expect(duplicate.duplicate).toBe(true);
    expect(duplicate.events).toHaveLength(0);
  });

  it("rejects messages from devices that were not admitted", () => {
    const authority = new BingoSessionAuthority();
    const host = authority.createSession("Host");
    const result = authority.handleEnvelope("unknown-device", command(host.sessionId, host.playerId, "command-host-2", { type: "host.draw-number" }));
    expect(result.accepted).toBe(false);
  });

  it("detects event gaps and resets after an authoritative snapshot", () => {
    const tracker = new EventSequenceTracker();
    expect(tracker.accept(1)).toBe("next");
    expect(tracker.accept(1)).toBe("duplicate");
    expect(tracker.accept(3)).toBe("gap");
    tracker.reset(3);
    expect(tracker.accept(4)).toBe("next");
  });

  it("closes a session and rejects further joins", () => {
    const authority = new BingoSessionAuthority();
    const host = authority.createSession("Host");
    authority.closeSession(host.roomCode);
    expect(() => authority.joinSession(host.roomCode, "Late player")).toThrow("Room not found");
  });
});
