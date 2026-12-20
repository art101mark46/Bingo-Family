export type ConnectionStatus = "disconnected" | "connecting" | "connected" | "reconnecting";

export interface RoomInfo {
  readonly code: string;
  readonly playerId: string;
  readonly isHost: boolean;
  /** Direct join URL, when the selected transport has one. */
  readonly joinUrl?: string;
}

export interface NetworkMessage<T = unknown> {
  readonly type: string;
  readonly sequence: number;
  readonly senderId: string;
  readonly payload: T;
  readonly timestamp: number;
}

export interface NetworkingProvider {
  readonly status: ConnectionStatus;
  createRoom(playerName: string): Promise<RoomInfo>;
  joinRoom(code: string, playerName: string): Promise<RoomInfo>;
  send<T>(type: string, payload: T): Promise<void>;
  subscribe(handler: (message: NetworkMessage) => void): () => void;
  leaveRoom(): Promise<void>;
}

export * from "./protocol.js";
export * from "./hearth.js";
