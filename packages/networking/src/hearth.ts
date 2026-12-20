import { GAME_ENVELOPE_VERSION, GAME_ID, isGameEnvelope, type GameEnvelope } from "./protocol.js";

export interface HearthStatus {
  readonly category: "connected" | "reconnected" | "reconnecting" | "disconnected" | "error";
  readonly error?: Error;
}
export interface HearthMessage {
  readonly channel: string;
  readonly message: unknown;
  readonly from?: { readonly uuid: string };
}
export interface HearthListener {
  status?(event: HearthStatus): void;
  message?(event: HearthMessage): void;
}

/** Structural subset of the verified @hearth/client 0.1.0 API. */
export interface HearthClientLike {
  readonly uuid: string;
  readonly connected: boolean;
  connect(): Promise<void>;
  subscribe(input: string | string[]): Promise<void>;
  unsubscribe(input: string | string[]): Promise<void>;
  publish(params: { channel: string; message: unknown; meta?: unknown }): Promise<{ channel: string; timetoken: string }>;
  addListener(listener: HearthListener): { remove(): void };
  disconnect(): void;
}

export type AdapterStatus = "disconnected" | "connecting" | "connected" | "reconnecting";

export class HearthTransportAdapter {
  readonly deviceId: string;
  private state: AdapterStatus = "disconnected";
  private readonly messageHandlers = new Set<(envelope: GameEnvelope, senderUuid: string | undefined) => void>();
  private readonly readyHandlers = new Set<() => void>();
  private readonly statusHandlers = new Set<(status: AdapterStatus) => void>();
  private readonly listener: { remove(): void };

  constructor(
    private readonly client: HearthClientLike,
    readonly channel: string,
    readonly sessionId: string,
  ) {
    this.deviceId = client.uuid;
    this.listener = client.addListener({
      status: (event) => { void this.onHearthStatus(event); },
      message: (event) => {
        if (event.channel !== this.channel || !isGameEnvelope(event.message)) return;
        if (event.message.gameId !== GAME_ID || event.message.sessionId !== this.sessionId) return;
        for (const handler of this.messageHandlers) handler(event.message, event.from?.uuid);
      },
    });
  }

  get status(): AdapterStatus { return this.state; }

  async connect(): Promise<void> {
    this.setStatus("connecting");
    await this.client.connect();
    await this.client.subscribe(this.channel);
    this.setStatus("connected");
    this.notifyReady();
  }

  onEnvelope(handler: (envelope: GameEnvelope, senderUuid: string | undefined) => void): () => void {
    this.messageHandlers.add(handler);
    return () => this.messageHandlers.delete(handler);
  }

  onReady(handler: () => void): () => void {
    this.readyHandlers.add(handler);
    return () => this.readyHandlers.delete(handler);
  }

  onStatus(handler: (status: AdapterStatus) => void): () => void {
    this.statusHandlers.add(handler);
    return () => this.statusHandlers.delete(handler);
  }

  async publish<T>(kind: GameEnvelope["kind"], payload: T): Promise<void> {
    if (this.state !== "connected") throw new Error("Hearth transport is not ready.");
    const envelope: GameEnvelope<T> = {
      kind, version: GAME_ENVELOPE_VERSION, gameId: GAME_ID,
      sessionId: this.sessionId, eventId: globalThis.crypto.randomUUID(), payload,
    };
    await this.client.publish({ channel: this.channel, message: envelope });
  }

  async requestSnapshot(payload: unknown = {}): Promise<void> {
    await this.publish("snapshot-request", payload);
  }

  async close(): Promise<void> {
    this.listener.remove();
    try { await this.client.unsubscribe(this.channel); } catch { /* connection may already be down */ }
    this.client.disconnect();
    this.setStatus("disconnected");
    this.messageHandlers.clear();
    this.readyHandlers.clear();
    this.statusHandlers.clear();
  }

  private async onHearthStatus(event: HearthStatus): Promise<void> {
    if (event.category === "reconnecting" || event.category === "disconnected") {
      this.setStatus(event.category === "reconnecting" ? "reconnecting" : "disconnected");
      return;
    }
    if (event.category === "connected") return;
    if (event.category === "reconnected") {
      // Hearth 0.1.0 emits reconnected before its automatic subscription ack.
      // subscribe() joins the SDK's pending waiter and resolves only after ack.
      this.setStatus("reconnecting");
      try {
        await this.client.subscribe(this.channel);
        this.setStatus("connected");
        this.notifyReady();
      } catch {
        this.setStatus("reconnecting");
      }
    }
    if (event.category === "error") this.setStatus("reconnecting");
  }

  private setStatus(status: AdapterStatus): void {
    this.state = status;
    for (const handler of this.statusHandlers) handler(status);
  }
  private notifyReady(): void {
    for (const handler of this.readyHandlers) handler();
  }
}
