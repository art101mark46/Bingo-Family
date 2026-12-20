import { HearthClient } from "@hearth/client";
import { BingoHostRuntime } from "@bingo/host-runtime";
import { createBingoHostHttpServer } from "./server.js";
const hostKey=process.env.BINGO_HOST_KEY??"";if(hostKey.length<24)throw new Error("Set BINGO_HOST_KEY to a random secret of at least 24 characters.");
const hearthHost=process.env.HEARTH_HOST??"127.0.0.1",hearthPort=Number(process.env.HEARTH_PORT??"8080");
if(!Number.isInteger(hearthPort)||hearthPort<1||hearthPort>65535)throw new Error("HEARTH_PORT must be between 1 and 65535.");
const hearthSecure=process.env.HEARTH_SECURE==="true",hearthSecret=process.env.HEARTH_SECRET||undefined;
const runtime=new BingoHostRuntime(()=>new HearthClient({host:hearthHost,port:hearthPort,secure:hearthSecure,...(hearthSecret?{secret:hearthSecret}:{}),name:"Bingo Family host",device:"server",app:"Bingo Family",autoConnect:false}));
const server=createBingoHostHttpServer(runtime,{hostKey}),bindHost=process.env.BINGO_BIND_HOST??"0.0.0.0",port=Number(process.env.BINGO_PORT??"8090");
server.listen(port,bindHost,()=>{const a=server.address(),p=typeof a==="object"&&a?a.port:port;console.log(`Bingo Family host API listening on ${bindHost}:${p}`);console.log(`Hearth relay: ${hearthSecure?"wss":"ws"}://${hearthHost}:${hearthPort}/ws`);});
let stopping=false;async function shutdown(signal:string){if(stopping)return;stopping=true;console.log(`${signal}: shutting down Bingo Family host`);server.close();await runtime.shutdown();process.exit(0);}
process.on("SIGINT",()=>{void shutdown("SIGINT");});process.on("SIGTERM",()=>{void shutdown("SIGTERM");});
