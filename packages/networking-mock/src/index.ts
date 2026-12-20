import type {NetworkMessage,NetworkingProvider,RoomInfo} from "@bingo/networking";
export class MockNetworkingProvider implements NetworkingProvider {
 status:"disconnected"|"connecting"|"connected"|"reconnecting"="disconnected";
 private room:RoomInfo|null=null; private sequence=0; private listeners=new Set<(m:NetworkMessage)=>void>();
 async createRoom(playerName:string):Promise<RoomInfo>{return this.enter(playerName,true);}
 async joinRoom(code:string,playerName:string):Promise<RoomInfo>{
  if(!/^[A-Z0-9]{4,8}$/.test(code)) throw new Error("Room codes must be 4-8 letters or numbers.");
  return this.enter(playerName,false,code);
 }
 async send<T>(type:string,payload:T):Promise<void>{
  if(!this.room||this.status!=="connected") throw new Error("Not connected to a room.");
  const message:NetworkMessage<T>={type,sequence:++this.sequence,senderId:this.room.playerId,payload,timestamp:Date.now()};
  this.listeners.forEach(listener=>listener(message));
 }
 subscribe(handler:(message:NetworkMessage)=>void):()=>void{this.listeners.add(handler);return()=>this.listeners.delete(handler);}
 async leaveRoom():Promise<void>{this.room=null;this.status="disconnected";this.sequence=0;}
 private async enter(name:string,isHost:boolean,code?:string):Promise<RoomInfo>{
  if(!name.trim()) throw new Error("Please enter a player name.");
  this.status="connecting";
  this.room={code:code??Math.random().toString(36).slice(2,8).toUpperCase(),playerId:"local-"+Math.random().toString(36).slice(2,10),isHost};
  this.status="connected"; return this.room;
 }
}
