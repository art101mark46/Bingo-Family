import {
  addPlayer, createGame, drawNumber as drawGameNumber, generateTicket, markNumber, pauseGame, resolveClaim,
  resumeGame, setReady, startGame, submitClaim,
} from "@bingo/bingo-engine";
import type { GameState } from "@bingo/bingo-engine";
import {
  GAME_ENVELOPE_VERSION, GAME_ID, NETWORK_PROTOCOL_VERSION, isGameEnvelope,
  type CommandEnvelope, type EventEnvelope, type GameEnvelope, type ServerEvent,
  type SessionPlayer, type SessionSnapshot,
} from "@bingo/networking";

export interface PlayerCredentials {
  readonly roomCode: string;
  readonly sessionId: string;
  readonly channel: string;
  readonly playerId: string;
  readonly playerToken: string;
  readonly isHost: boolean;
}
interface PlayerRecord {
  id: string; name: string; connected: boolean; ready: boolean;
  token: string; deviceId: string | null;
}
interface SessionRecord {
  readonly roomCode: string; readonly sessionId: string; readonly channel: string;
  readonly hostPlayerId: string; readonly players: Map<string, PlayerRecord>;
  readonly tokens: Map<string, string>; readonly processedCommands: Set<string>; readonly processedDraws: Map<string, number>;
  game: GameState; sequence: number; closed: boolean;
}
export interface AuthorityResult {
  readonly accepted: boolean; readonly duplicate?: boolean; readonly reason?: string;
  readonly events: readonly GameEnvelope<EventEnvelope>[];
}
export type EventPublisher = (channel: string, envelope: GameEnvelope<EventEnvelope>) => void | Promise<void>;

function randomToken(bytes = 24): string {
  const data = new Uint8Array(bytes); globalThis.crypto.getRandomValues(data);
  return Array.from(data, (value) => value.toString(16).padStart(2, "0")).join("");
}
function randomCode(): string {
  const data = new Uint32Array(1); globalThis.crypto.getRandomValues(data);
  return (data[0]! % 1_000_000).toString().padStart(6, "0");
}
function id(): string { return globalThis.crypto.randomUUID(); }

export class BingoSessionAuthority {
  private readonly sessions = new Map<string, SessionRecord>();
  constructor(private readonly publish: EventPublisher = () => undefined) {}

  createSession(hostName: string, allowMultipleWinners = true): PlayerCredentials {
    const name = this.cleanName(hostName);
    let roomCode = randomCode();
    while (this.sessions.has(roomCode)) roomCode = randomCode();
    const sessionId = randomToken(16);
    const channel = `bf1.${sessionId}`;
    const hostPlayerId = id();
    const token = randomToken();
    const host: PlayerRecord = { id: hostPlayerId, name, connected: false, ready: false, token, deviceId: null };
    const game = addPlayer(createGame(allowMultipleWinners), {
      id: hostPlayerId, name, ticket: generateTicket(), connected: false,
    });
    this.sessions.set(roomCode, {
      roomCode, sessionId, channel, hostPlayerId,
      players: new Map([[hostPlayerId, host]]), tokens: new Map([[hostPlayerId, token]]),
      processedCommands: new Set(), processedDraws: new Map(), game, sequence: 0, closed: false,
    });
    return { roomCode, sessionId, channel, playerId: hostPlayerId, playerToken: token, isHost: true };
  }

  joinSession(roomCode: string, playerName: string): PlayerCredentials {
    const session = this.requireSession(roomCode);
    if (session.game.phase !== "lobby") throw new Error("This game has already started.");
    const name = this.cleanName(playerName);
    const playerId = id(); const token = randomToken();
    const player: PlayerRecord = { id: playerId, name, connected: false, ready: false, token, deviceId: null };
    session.players.set(playerId, player); session.tokens.set(playerId, token);
    session.game = addPlayer(session.game, { id: playerId, name, ticket: generateTicket(), connected: false });
    this.broadcast(session, [
      this.emit(session, { type: "player.joined", player: this.publicPlayer(player) }),
      this.emit(session, { type: "game.updated", game: session.game }),
    ]);
    return { roomCode: session.roomCode, sessionId: session.sessionId, channel: session.channel, playerId, playerToken: token, isHost: false };
  }

  /** Call only from the private LAN admission endpoint. Never publish player tokens. */
  authenticateDevice(roomCode: string, playerId: string, token: string, deviceId: string): void {
    const session = this.requireSession(roomCode);
    const player = session.players.get(playerId);
    const alreadyBound = [...session.players.values()].some((item) => item.id !== playerId && item.deviceId === deviceId);
    if (!player || session.tokens.get(playerId) !== token || alreadyBound
      || !/^[A-Za-z0-9_.:@-]{1,64}$/.test(deviceId)) {
      throw new Error("Invalid player admission credentials.");
    }
    player.deviceId = deviceId; player.connected = true;
    session.game = { ...session.game, players: session.game.players.map((item) =>
      item.id === playerId ? { ...item, connected: true } : item) };
    this.broadcast(session, [this.emit(session, { type: "player.updated", player: this.publicPlayer(player) })]);
  }

  disconnectDevice(deviceId: string): void {
    for (const session of this.sessions.values()) {
      const player = [...session.players.values()].find((item) => item.deviceId === deviceId);
      if (!player || !player.connected) continue;
      player.connected = false; player.deviceId = null;
      session.game = { ...session.game, players: session.game.players.map((item) =>
        item.id === player.id ? { ...item, connected: false } : item) };
      this.broadcast(session, [this.emit(session, { type: "player.updated", player: this.publicPlayer(player) })]);
    }
  }

  handleEnvelope(deviceId: string | undefined, raw: unknown): AuthorityResult {
    if (!deviceId || !isGameEnvelope(raw)) return { accepted: false, reason: "Malformed or unidentified message.", events: [] };
    const envelope = raw as GameEnvelope;
    const session = [...this.sessions.values()].find((item) => item.sessionId === envelope.sessionId);
    if (!session || session.closed || (envelope.kind !== "command" && envelope.kind !== "snapshot-request")) {
      return { accepted: false, reason: "Unknown or closed session.", events: [] };
    }
    const player = [...session.players.values()].find((item) => item.deviceId === deviceId && item.connected);
    if (!player) return { accepted: false, reason: "This device is not admitted to the session.", events: [] };

    if (envelope.kind === "snapshot-request") {
      const snapshot = { ...this.snapshot(session), eventSequence: session.sequence + 1 };
      const event = this.emit(session, { type: "session.snapshot", snapshot });
      this.broadcast(session, [event]);
      return { accepted: true, events: [event] };
    }

    const commandEnvelope = envelope.payload as CommandEnvelope;
    if (!commandEnvelope || commandEnvelope.protocolVersion !== NETWORK_PROTOCOL_VERSION
      || commandEnvelope.playerId !== player.id || typeof commandEnvelope.commandId !== "string"
      || commandEnvelope.commandId.length < 8 || commandEnvelope.commandId.length > 128
      || !commandEnvelope.command || typeof commandEnvelope.command.type !== "string") {
      return { accepted: false, reason: "Invalid command envelope.", events: [] };
    }
    const commandKey = `${player.id}:${commandEnvelope.commandId}`;
    if (session.processedCommands.has(commandKey)) return { accepted: true, duplicate: true, events: [] };
    try {
      const events = this.applyCommand(session, player, commandEnvelope);
      session.processedCommands.add(commandKey);
      if (session.processedCommands.size > 10_000) {
        const oldest = session.processedCommands.values().next().value as string | undefined;
        if (oldest) session.processedCommands.delete(oldest);
      }
      this.broadcast(session, events);
      return { accepted: true, events };
    } catch (error) {
      return { accepted: false, reason: error instanceof Error ? error.message : "Command rejected.", events: [] };
    }
  }

  closeSession(roomCode: string, reason = "The host ended this game."): AuthorityResult {
    const session = this.requireSession(roomCode);
    session.closed = true;
    const event = this.emit(session, { type: "session.closed", reason });
    this.broadcast(session, [event]);
    for (const player of session.players.values()) { player.connected = false; player.deviceId = null; }
    return { accepted: true, events: [event] };
  }

  getSnapshot(roomCode: string): SessionSnapshot { return this.snapshot(this.requireSession(roomCode)); }
  getSnapshotForPlayer(roomCode: string, playerId: string, token: string): SessionSnapshot {
    const session = this.requireSession(roomCode);
    this.authenticatePlayer(session, playerId, token);
    return this.snapshot(session, playerId);
  }

  setPlayerReady(roomCode: string, playerId: string, token: string, ready: boolean): void {
    const session = this.requireSession(roomCode);
    const player = this.authenticatePlayer(session, playerId, token);
    if (session.game.phase !== "lobby") throw new Error("Readiness can only change in the lobby.");
    player.ready = ready;
    this.broadcast(session, [this.emit(session, { type: "player.updated", player: this.publicPlayer(player) })]);
  }

  startSession(roomCode: string, playerId: string, token: string): void {
    const session = this.requireSession(roomCode);
    const player = this.authenticatePlayer(session, playerId, token);
    if (player.id !== session.hostPlayerId) throw new Error("Only the host can start the game.");
    if (session.game.phase !== "lobby") throw new Error("The game has already started.");
    if (session.players.size < 2) throw new Error("At least two players are needed to start.");
    if ([...session.players.values()].some((item) => !item.ready)) throw new Error("Every player must be ready before starting.");
    session.game = startGame(setReady(session.game));
    this.broadcast(session, [this.emit(session, { type: "game.updated", game: session.game })]);
  }

  drawNextNumber(roomCode: string, playerId: string, token: string, commandId: string): number {
    const session = this.requireSession(roomCode);
    const player = this.authenticatePlayer(session, playerId, token);
    if (player.id !== session.hostPlayerId) throw new Error("Only the host can call numbers.");
    if (typeof commandId !== "string" || commandId.length < 8 || commandId.length > 128) throw new Error("Invalid draw command ID.");
    const key = `${player.id}:${commandId}`;
    const previous = session.processedDraws.get(key);
    if (previous !== undefined) return previous;
    session.game = drawGameNumber(session.game);
    const number = session.game.calledNumbers[session.game.calledNumbers.length - 1]!;
    session.processedDraws.set(key, number);
    if (session.processedDraws.size > 1000) {
      const oldest = session.processedDraws.keys().next().value as string | undefined;
      if (oldest) session.processedDraws.delete(oldest);
    }
    this.broadcast(session, [this.emit(session, { type: "game.updated", game: session.game })]);
    return number;
  }

  markPlayerNumber(roomCode: string, playerId: string, token: string, number: number, marked: boolean): void {
    const session = this.requireSession(roomCode);
    this.authenticatePlayer(session, playerId, token);
    const next = markNumber(session.game, playerId, number, marked);
    if (next === session.game) return;
    session.game = next;
    this.broadcast(session, [this.emit(session, { type: "game.updated", game: session.game })]);
  }

  private authenticatePlayer(session: SessionRecord, playerId: string, token: string): PlayerRecord {
    const player = session.players.get(playerId);
    if (!player || session.tokens.get(playerId) !== token) throw new Error("Invalid player credentials.");
    return player;
  }

  getChannel(roomCode: string): string { return this.requireSession(roomCode).channel; }

  private applyCommand(session: SessionRecord, player: PlayerRecord, envelope: CommandEnvelope): GameEnvelope<EventEnvelope>[] {
    const command = envelope.command;
    if (command.type.startsWith("host.") && player.id !== session.hostPlayerId) throw new Error("Only the host can perform this action.");
    switch (command.type) {
      case "session.request-snapshot": {
        const snapshot = { ...this.snapshot(session), eventSequence: session.sequence + 1 };
        return [this.emit(session, { type: "session.snapshot", snapshot })];
      }
      case "player.set-ready":
        if (session.game.phase !== "lobby") throw new Error("Readiness can only change in the lobby.");
        player.ready = command.ready;
        return [this.emit(session, { type: "player.updated", player: this.publicPlayer(player) })];
      case "host.start-game":
        if ([...session.players.values()].some((item) => !item.ready)) throw new Error("Every player must be ready before starting.");
        session.game = startGame(setReady(session.game));
        return [this.emit(session, { type: "game.updated", game: session.game })];
      case "host.pause-game": session.game = pauseGame(session.game); return [this.emit(session, { type: "game.updated", game: session.game })];
      case "host.resume-game": session.game = resumeGame(session.game); return [this.emit(session, { type: "game.updated", game: session.game })];
      case "host.draw-number": session.game = drawGameNumber(session.game); return [this.emit(session, { type: "game.updated", game: session.game })];
      case "player.submit-claim": session.game = submitClaim(session.game, player.id, command.winType); return [this.emit(session, { type: "game.updated", game: session.game })];
      case "host.resolve-claim": session.game = resolveClaim(session.game, command.accepted); return [this.emit(session, { type: "game.updated", game: session.game })];
      case "player.mark-number":
        session.game = markNumber(session.game, player.id, command.number, command.marked);
        return [this.emit(session, { type: "game.updated", game: session.game })];
      default: throw new Error("Unsupported command.");
    }
  }

  private emit(session: SessionRecord, event: ServerEvent): GameEnvelope<EventEnvelope> {
    session.sequence += 1;
    const safeEvent: ServerEvent = event.type === "game.updated"
      ? { ...event, game: { ...event.game, players: event.game.players.map(({ id: playerId, name, connected }) => ({ id: playerId, name, connected })) } }
      : event;
    return {
      kind: "event", version: GAME_ENVELOPE_VERSION, gameId: GAME_ID,
      sessionId: session.sessionId, eventId: id(),
      payload: { protocolVersion: NETWORK_PROTOCOL_VERSION, sequence: session.sequence, emittedAt: Date.now(), event: safeEvent },
    };
  }
  private broadcast(session: SessionRecord, events: readonly GameEnvelope<EventEnvelope>[]): void {
    for (const event of events) void Promise.resolve(this.publish(session.channel, event)).catch(() => undefined);
  }
  private snapshot(session: SessionRecord, viewerId?: string): SessionSnapshot {
    const gamePlayers = session.game.players.map((player) => ({
      id: player.id, name: player.name, connected: player.connected,
      ...(player.id === viewerId ? { ticket: player.ticket, markedNumbers: player.markedNumbers ?? [] } : {}),
    }));
    return {
      protocolVersion: NETWORK_PROTOCOL_VERSION, roomCode: session.roomCode,
      hostPlayerId: session.hostPlayerId,
      players: [...session.players.values()].map((player) => this.publicPlayer(player)),
      game: { ...session.game, players: gamePlayers }, eventSequence: session.sequence,
    };
  }
  private publicPlayer(player: PlayerRecord): SessionPlayer {
    return { id: player.id, name: player.name, connected: player.connected, ready: player.ready };
  }
  private requireSession(code: string): SessionRecord {
    const session = this.sessions.get(code);
    if (!session || session.closed) throw new Error("Room not found or already closed.");
    return session;
  }
  private cleanName(value: string): string {
    const name = value.trim().replace(/\s+/g, " ").slice(0, 24);
    if (!name) throw new Error("Please enter a player name.");
    return name;
  }
}