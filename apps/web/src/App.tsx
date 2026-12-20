import {useState} from "react";
import {ArrowRight,CircleHelp,Users,Volume2} from "lucide-react";
type Screen="home"|"join";
export default function App(){
 const [screen,setScreen]=useState<Screen>("home"); const [name,setName]=useState(""); const [roomCode,setRoomCode]=useState("");
 return <main className="app-shell">
  <header className="topbar"><div className="brand-mark">B</div><span>Bingo Family</span><button className="icon-button" aria-label="How to play"><CircleHelp size={21}/></button></header>
  <section className="hero"><div className="eyebrow">90-BALL FAMILY BINGO</div><h1>Eyes down.<br/><span>Good luck!</span></h1><p>Bring everyone together for a proper game of bingo.</p><div className="ball-row" aria-hidden="true">{[7,22,46,68,83].map((n,i)=><div className={`bingo-ball ball-${i+1}`} key={n}>{n}</div>)}</div></section>
  {screen==="home"?<section className="action-panel">
   <button className="primary-action" onClick={()=>setScreen("join")}><span><strong>Join a game</strong><small>Enter a room code from your host</small></span><ArrowRight/></button>
   <button className="secondary-action" onClick={()=>setScreen("join")}><Users size={20}/><span><strong>Host a new game</strong><small>Start a room and invite everyone</small></span><ArrowRight/></button>
   <div className="feature-note"><Volume2 size={17}/> Caller voice and animated bingo balls coming soon</div>
  </section>:<section className="action-panel join-panel">
   <button className="back-link" onClick={()=>setScreen("home")}>← Back</button><h2>Let's get you playing</h2>
   <label htmlFor="player-name">Your name</label><input id="player-name" value={name} onChange={e=>setName(e.target.value)} placeholder="e.g. Grandma" maxLength={20}/>
   <label htmlFor="room-code">Room code</label><input id="room-code" value={roomCode} onChange={e=>setRoomCode(e.target.value.toUpperCase())} placeholder="Enter host's code" maxLength={8}/>
   <button className="primary-action" disabled={!name.trim()||!roomCode.trim()}><span><strong>Join game</strong><small>Game rooms are being wired up next</small></span><ArrowRight/></button>
  </section>}
  <footer>Made for family game nights <span>♥</span></footer>
 </main>;
}
