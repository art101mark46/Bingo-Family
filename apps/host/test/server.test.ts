import { afterEach,describe,expect,it } from "vitest";
import type { HearthClientLike,HearthListener } from "@bingo/networking";
import { BingoHostRuntime } from "@bingo/host-runtime";
import { createBingoHostHttpServer } from "../src/server.js";
import type { Server } from "node:http";
class FakeClient implements HearthClientLike {
 readonly uuid=crypto.randomUUID();connected=false;private listeners:HearthListener[]=[];
 async connect(){this.connected=true;}async subscribe(){}async unsubscribe(){}
 async publish({channel}:{channel:string;message:unknown}){return{channel,timetoken:"1"};}
 addListener(l:HearthListener){this.listeners.push(l);return{remove:()=>{this.listeners=this.listeners.filter(x=>x!==l);}};}
 disconnect(){this.connected=false;}
}
describe("LAN host HTTP API",()=>{
 let server:Server|undefined;afterEach(async()=>{if(server?.listening)await new Promise<void>(r=>server!.close(()=>r()));server=undefined;});
 async function start(){const runtime=new BingoHostRuntime(()=>new FakeClient());server=createBingoHostHttpServer(runtime,{hostKey:"test-host-key-that-is-long-enough-123"});await new Promise<void>(r=>server!.listen(0,"127.0.0.1",r));const a=server.address();if(!a||typeof a==="string")throw Error("No test address");return{runtime,base:`http://127.0.0.1:${a.port}`};}
 it("protects room creation and admits a player with their token",async()=>{
  const{runtime,base}=await start();
  const denied=await fetch(`${base}/api/rooms`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({hostName:"Host"})});expect(denied.status).toBe(401);
  const created=await fetch(`${base}/api/rooms`,{method:"POST",headers:{"Content-Type":"application/json",Authorization:"Bearer test-host-key-that-is-long-enough-123"},body:JSON.stringify({hostName:"Host"})});expect(created.status).toBe(201);
  const{credentials:host}=await created.json() as {credentials:{roomCode:string;playerToken:string}};
  const joined=await fetch(`${base}/api/rooms/${host.roomCode}/join`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({playerName:"Guest"})});expect(joined.status).toBe(201);
  const{credentials:player}=await joined.json() as {credentials:{playerId:string;playerToken:string}};
  const admitted=await fetch(`${base}/api/rooms/${host.roomCode}/admit`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({playerId:player.playerId,playerToken:player.playerToken,deviceId:"guest-device-1"})});expect(admitted.status).toBe(200);
  const payload=await admitted.json() as {admitted:boolean;snapshot:{players:Array<{id:string;connected:boolean}>}};expect(payload.admitted).toBe(true);expect(payload.snapshot.players.find(p=>p.id===player.playerId)?.connected).toBe(true);
  const snapshot=await fetch(`${base}/api/rooms/${host.roomCode}/snapshot`);expect(snapshot.status).toBe(400);expect(await snapshot.text()).not.toContain(host.playerToken);await runtime.shutdown();
 });

 it("allows admitted players to set ready and only the host to start",async()=>{
  const {runtime,base}=await start();
  const created=await fetch(`${base}/api/rooms`,{method:"POST",headers:{"Content-Type":"application/json",Authorization:"Bearer test-host-key-that-is-long-enough-123"},body:JSON.stringify({hostName:"Host"})});
  const {credentials:host}=await created.json() as {credentials:{roomCode:string;playerId:string;playerToken:string}};
  const joined=await fetch(`${base}/api/rooms/${host.roomCode}/join`,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({playerName:"Guest"})});
  const {credentials:guest}=await joined.json() as {credentials:{playerId:string;playerToken:string}};
  const headers={"Content-Type":"application/json"};
  const ready=async(playerId:string,playerToken:string)=>fetch(`${base}/api/rooms/${host.roomCode}/ready`,{method:"POST",headers,body:JSON.stringify({playerId,playerToken,ready:true})});
  expect((await ready(host.playerId,host.playerToken)).status).toBe(200);
  expect((await ready(guest.playerId,guest.playerToken)).status).toBe(200);
  const startRoomRequest=async(playerId:string,playerToken:string)=>fetch(`${base}/api/rooms/${host.roomCode}/start`,{method:"POST",headers,body:JSON.stringify({playerId,playerToken})});
  expect((await startRoomRequest(host.playerId,host.playerToken)).status).toBe(200);
  expect((await startRoomRequest(guest.playerId,guest.playerToken)).status).toBe(409);
  await runtime.shutdown();
 });
 it("returns 404 for malformed room paths",async()=>{const{base}=await start();const r=await fetch(`${base}/api/rooms/not-a-code/join`,{method:"POST"});expect(r.status).toBe(404);});

 it("draws once per command ID and returns only the requesting player's ticket",async()=>{
  const {runtime,base}=await start();
  const hostKey="test-host-key-that-is-long-enough-123";
  const headers={"Content-Type":"application/json"};
  const created=await fetch(`${base}/api/rooms`,{method:"POST",headers:{...headers,Authorization:`Bearer ${hostKey}`},body:JSON.stringify({hostName:"Host"})});
  const {credentials:host}=await created.json() as {credentials:{roomCode:string;playerId:string;playerToken:string}};
  const joined=await fetch(`${base}/api/rooms/${host.roomCode}/join`,{method:"POST",headers,body:JSON.stringify({playerName:"Guest"})});
  const {credentials:guest}=await joined.json() as {credentials:{playerId:string;playerToken:string}};
  for(const player of [host,guest]){
   const response=await fetch(`${base}/api/rooms/${host.roomCode}/ready`,{method:"POST",headers,body:JSON.stringify({playerId:player.playerId,playerToken:player.playerToken,ready:true})});
   expect(response.status).toBe(200);
  }
  const started=await fetch(`${base}/api/rooms/${host.roomCode}/start`,{method:"POST",headers,body:JSON.stringify({playerId:host.playerId,playerToken:host.playerToken})});
  expect(started.status).toBe(200);
  const guestBefore=runtime.getSnapshotForPlayer(host.roomCode,guest.playerId,guest.playerToken);
  const guestTicket=guestBefore.game.players.find(p=>p.id===guest.playerId)?.ticket;
  expect(guestTicket).toBeDefined();
  const commandId="draw-command-0001";
  const drawBody=JSON.stringify({playerId:host.playerId,playerToken:host.playerToken,commandId});
  const draw=()=>fetch(`${base}/api/rooms/${host.roomCode}/draw`,{method:"POST",headers,body:drawBody});
  const first=await draw(),second=await draw();
  expect(first.status).toBe(200);expect(second.status).toBe(200);
  const firstData=await first.json() as {snapshot:{game:{calledNumbers:number[]}}};
  const secondData=await second.json() as {snapshot:{game:{calledNumbers:number[]}}};
  expect(firstData.snapshot.game.calledNumbers).toEqual(secondData.snapshot.game.calledNumbers);
  expect(secondData.snapshot.game.calledNumbers).toHaveLength(1);
  expect((await fetch(`${base}/api/rooms/${host.roomCode}/draw`,{method:"POST",headers,body:JSON.stringify({playerId:guest.playerId,playerToken:guest.playerToken,commandId:"guest-draw-command"})})).status).toBe(409);
  const target=guestTicket!.rows.flat().find((n):n is number=>n!==null)!;
  let guard=0;
  while(!runtime.getSnapshot(host.roomCode).game.calledNumbers.includes(target)&&guard<90){
   runtime.drawNextNumber(host.roomCode,host.playerId,host.playerToken,`host-draw-command-${guard++}`);
  }
  expect(runtime.getSnapshot(host.roomCode).game.calledNumbers).toContain(target);
  const marked=await fetch(`${base}/api/rooms/${host.roomCode}/mark`,{method:"POST",headers,body:JSON.stringify({playerId:guest.playerId,playerToken:guest.playerToken,number:target,marked:true})});
  expect(marked.status).toBe(200);
  const guestData=await marked.json() as {snapshot:{game:{players:Array<{id:string;ticket?:unknown;markedNumbers?:number[]}>}}};
  expect(guestData.snapshot.game.players.find(p=>p.id===guest.playerId)?.markedNumbers).toContain(target);
  expect(guestData.snapshot.game.players.find(p=>p.id===host.playerId)?.ticket).toBeUndefined();
  const hostSnapshot=runtime.getSnapshotForPlayer(host.roomCode,host.playerId,host.playerToken);
  expect(hostSnapshot.game.players.find(p=>p.id===host.playerId)?.ticket).toBeDefined();
  expect(hostSnapshot.game.players.find(p=>p.id===guest.playerId)?.ticket).toBeUndefined();
  await runtime.shutdown();
 });
});
