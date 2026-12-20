import { createHash, timingSafeEqual } from "node:crypto";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { BingoHostRuntime } from "@bingo/host-runtime";
export interface HostHttpOptions { hostKey: string; rateLimit?: number; rateWindowMs?: number; }
const JSON_LIMIT = 16 * 1024;
function send(res: ServerResponse, status: number, value: unknown): void {
 const body=Buffer.from(JSON.stringify(value)); res.writeHead(status,{"Content-Type":"application/json; charset=utf-8","Content-Length":body.length,"Cache-Control":"no-store","Access-Control-Allow-Origin":"*","Access-Control-Allow-Methods":"GET, POST, OPTIONS","Access-Control-Allow-Headers":"Content-Type, Authorization"}); res.end(body);
}
function equalSecret(provided:string,expected:string):boolean { const a=createHash("sha256").update(provided).digest(),b=createHash("sha256").update(expected).digest(); return timingSafeEqual(a,b); }
function bearer(req:IncomingMessage):string { const v=req.headers.authorization??""; return v.startsWith("Bearer ")?v.slice(7):""; }
async function readBody(req:IncomingMessage):Promise<Record<string,unknown>> {
 let size=0; const chunks:Buffer[]=[]; for await(const chunk of req){const part=Buffer.isBuffer(chunk)?chunk:Buffer.from(chunk);size+=part.length;if(size>JSON_LIMIT)throw new Error("Request body is too large.");chunks.push(part);}
 if(!size)return {}; const parsed:unknown=JSON.parse(Buffer.concat(chunks).toString("utf8")); if(!parsed||typeof parsed!=="object"||Array.isArray(parsed))throw new Error("Request body must be a JSON object.");return parsed as Record<string,unknown>;
}
function textField(body:Record<string,unknown>,key:string,max=128):string {const v=body[key];if(typeof v!=="string"||!v.trim()||v.length>max)throw new Error(`Invalid ${key}.`);return v.trim();}
export function createBingoHostHttpServer(runtime:BingoHostRuntime,options:HostHttpOptions):Server {
 if(!options.hostKey||options.hostKey.length<24)throw new Error("BINGO_HOST_KEY must be at least 24 characters.");
 const attempts=new Map<string,number[]>(),limit=options.rateLimit??30,windowMs=options.rateWindowMs??60_000;
 return createServer(async(req,res)=>{
  if(req.method==="OPTIONS"){res.writeHead(204,{"Access-Control-Allow-Origin":"*","Access-Control-Allow-Methods":"GET, POST, OPTIONS","Access-Control-Allow-Headers":"Content-Type, Authorization","Access-Control-Max-Age":"600"});res.end();return;}
  let url:URL;try{url=new URL(req.url??"/","http://localhost");}catch{send(res,400,{error:"Invalid URL."});return;}
  if(req.method==="GET"&&url.pathname==="/health"){send(res,200,{ok:true,service:"bingo-family-host"});return;}
  const route=url.pathname.match(/^\/api\/rooms\/([0-9]{6})(?:\/(join|admit|snapshot|close|ready|start|draw|mark))?$/);
  const ip=req.socket.remoteAddress??"unknown";
  const limited=()=>{const now=Date.now(),recent=(attempts.get(ip)??[]).filter(t=>now-t<windowMs);if(recent.length>=limit){attempts.set(ip,recent);return true;}recent.push(now);attempts.set(ip,recent);return false;};
  const requireHostKey=()=>{if(equalSecret(bearer(req),options.hostKey))return true;send(res,401,{error:"Host authorization required."});return false;};
  try{
   if(req.method==="POST"&&url.pathname==="/api/rooms"){if(!requireHostKey())return;const body=await readBody(req),credentials=await runtime.createRoom(textField(body,"hostName",24));send(res,201,{credentials});return;}
   if(!route){send(res,404,{error:"Not found."});return;}
   const code=route[1]!,action=route[2];
   if(req.method==="GET"&&action==="snapshot"){const playerId=textField({"playerId":req.headers["x-player-id"]},"playerId",64);send(res,200,{snapshot:runtime.getSnapshotForPlayer(code,playerId,bearer(req))});return;}
   if(req.method==="POST"&&action==="join"){if(limited()){send(res,429,{error:"Too many attempts. Please wait and try again."});return;}const body=await readBody(req),credentials=runtime.joinRoom(code,textField(body,"playerName",24));send(res,201,{credentials});return;}
   if(req.method==="POST"&&(action==="ready"||action==="start"||action==="draw"||action==="mark")){if(limited()){send(res,429,{error:"Too many attempts. Please wait and try again."});return;}const body=await readBody(req),playerId=textField(body,"playerId",64),playerToken=textField(body,"playerToken",128);if(action==="ready"){if(typeof body.ready!=="boolean")throw new Error("Invalid ready state.");runtime.setPlayerReady(code,playerId,playerToken,body.ready);}else if(action==="start"){runtime.startRoom(code,playerId,playerToken);}else if(action==="draw"){runtime.drawNextNumber(code,playerId,playerToken,textField(body,"commandId",128));}else{if(!Number.isInteger(body.number)||typeof body.marked!=="boolean")throw new Error("Invalid ticket mark.");runtime.markPlayerNumber(code,playerId,playerToken,body.number as number,body.marked);}send(res,200,{ok:true,snapshot:runtime.getSnapshotForPlayer(code,playerId,playerToken)});return;}
   if(req.method==="POST"&&action==="admit"){if(limited()){send(res,429,{error:"Too many attempts. Please wait and try again."});return;}const body=await readBody(req);runtime.authenticateDevice(code,textField(body,"playerId",64),textField(body,"playerToken",128),textField(body,"deviceId",64));send(res,200,{admitted:true,snapshot:runtime.getSnapshotForPlayer(code,textField(body,"playerId",64),textField(body,"playerToken",128))});return;}
   if(req.method==="POST"&&action==="close"){if(!requireHostKey())return;await runtime.closeRoom(code);send(res,200,{closed:true});return;}
   send(res,404,{error:"Not found."});
  }catch(error){const message=error instanceof Error?error.message:"Request failed.";const status=/not found|already started/i.test(message)?404:/invalid|please enter|must be|too large|json/i.test(message)?400:409;send(res,status,{error:message});}
 });
}
