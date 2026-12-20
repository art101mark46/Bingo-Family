import { describe, expect, it } from "vitest";
import { HearthTransportAdapter, type HearthClientLike, type HearthListener } from "./hearth.js";

class FakeHearthClient implements HearthClientLike {
  readonly uuid = "test-device";
  connected = false;
  readonly channels: string[] = [];
  readonly listeners = new Set<HearthListener>();
  nextSubscribe: Promise<void> | null = null;
  async connect(): Promise<void> {
    this.connected = true;
    for (const listener of this.listeners) listener.status?.({ category: "connected" });
  }
  async subscribe(input: string | string[]): Promise<void> {
    const values = typeof input === "string" ? [input] : input;
    this.channels.push(...values);
    if (this.nextSubscribe) await this.nextSubscribe;
  }
  async unsubscribe(): Promise<void> {}
  async publish(): Promise<{ channel: string; timetoken: string }> { return { channel: "bf1.test", timetoken: "1" }; }
  addListener(listener: HearthListener): { remove(): void } {
    this.listeners.add(listener);
    return { remove: () => this.listeners.delete(listener) };
  }
  disconnect(): void { this.connected = false; }
  emitReconnected(): void {
    for (const listener of this.listeners) listener.status?.({ category: "reconnected" });
  }
}

describe("HearthTransportAdapter", () => {
  it("waits for the initial subscription before reporting connected", async () => {
    const client = new FakeHearthClient();
    const adapter = new HearthTransportAdapter(client, "bf1.session", "session");
    await adapter.connect();
    expect(client.channels).toContain("bf1.session");
    expect(adapter.status).toBe("connected");
    await adapter.close();
  });

  it("does not report ready on reconnected until subscription acknowledgement resolves", async () => {
    const client = new FakeHearthClient();
    const adapter = new HearthTransportAdapter(client, "bf1.session", "session");
    await adapter.connect();
    let finish!: () => void;
    client.nextSubscribe = new Promise<void>((resolve) => { finish = resolve; });
    client.emitReconnected();
    await Promise.resolve();
    expect(adapter.status).toBe("reconnecting");
    finish();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(adapter.status).toBe("connected");
    await adapter.close();
  });
});
