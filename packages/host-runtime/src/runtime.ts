import { BingoSessionAuthority, type PlayerCredentials } from "./authority.js";
import { HearthTransportAdapter, type HearthClientLike } from "@bingo/networking";

export type HearthClientFactory = (credentials: PlayerCredentials) => HearthClientLike;

/** Node-side coordinator. Its caller supplies the supported Hearth SDK build and
 * exposes admission methods through a private-LAN HTTP API; this class opens no listener.
 */
export class BingoHostRuntime {
  private readonly adapters = new Map<string, HearthTransportAdapter>();
  private readonly roomChannels = new Map<string, string>();
  private readonly authority: BingoSessionAuthority;

  constructor(private readonly createHearthClient: HearthClientFactory) {
    this.authority = new BingoSessionAuthority((channel, event) => {
      const adapter = this.adapters.get(channel);
      if (adapter) return adapter.publish("event", event.payload);
    });
  }

  async createRoom(hostName: string): Promise<PlayerCredentials> {
    const credentials = this.authority.createSession(hostName);
    const adapter = new HearthTransportAdapter(this.createHearthClient(credentials), credentials.channel, credentials.sessionId);
    adapter.onEnvelope((envelope, senderUuid) => { this.authority.handleEnvelope(senderUuid, envelope); });
    this.adapters.set(credentials.channel, adapter);
    this.roomChannels.set(credentials.roomCode, credentials.channel);
    try {
      await adapter.connect();
      return credentials;
    } catch (error) {
      this.adapters.delete(credentials.channel);
      this.roomChannels.delete(credentials.roomCode);
      this.authority.closeSession(credentials.roomCode, "The host could not connect to Hearth.");
      await adapter.close();
      throw error;
    }
  }

  joinRoom(code: string, playerName: string): PlayerCredentials {
    return this.authority.joinSession(code, playerName);
  }

  /** Invoke only after the private-LAN admission endpoint validates the returned player token. */
  authenticateDevice(code: string, playerId: string, token: string, hearthDeviceUuid: string): void {
    this.authority.authenticateDevice(code, playerId, token, hearthDeviceUuid);
  }

  disconnectDevice(hearthDeviceUuid: string): void { this.authority.disconnectDevice(hearthDeviceUuid); }
  setPlayerReady(code: string, playerId: string, token: string, ready: boolean): void { this.authority.setPlayerReady(code, playerId, token, ready); }
  startRoom(code: string, playerId: string, token: string): void { this.authority.startSession(code, playerId, token); }
  drawNextNumber(code: string, playerId: string, token: string, commandId: string): number { return this.authority.drawNextNumber(code, playerId, token, commandId); }
  markPlayerNumber(code: string, playerId: string, token: string, number: number, marked: boolean): void { this.authority.markPlayerNumber(code, playerId, token, number, marked); }
  getSnapshotForPlayer(code: string, playerId: string, token: string) { return this.authority.getSnapshotForPlayer(code, playerId, token); }

  getSnapshot(code: string) { return this.authority.getSnapshot(code); }

  async closeRoom(code: string): Promise<void> {
    const channel = this.roomChannels.get(code);
    this.authority.closeSession(code);
    const adapter = channel ? this.adapters.get(channel) : undefined;
    if (adapter) await adapter.close();
    if (channel) this.adapters.delete(channel);
    this.roomChannels.delete(code);
  }

  async shutdown(): Promise<void> {
    await Promise.all([...this.adapters.values()].map((adapter) => adapter.close()));
    this.adapters.clear();
    this.roomChannels.clear();
  }
}