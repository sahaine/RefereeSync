// RefereeSync relay: opaque, live-only forwarding. No match payloads are stored.
const WEEK=7*24*60*60*1000;
const hex=(n)=>Array.from(crypto.getRandomValues(new Uint8Array(n)),b=>b.toString(16).padStart(2,'0')).join('').toUpperCase();
const digest=async(s)=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s))),b=>b.toString(16).padStart(2,'0')).join('');
const equal=(a,b)=>{if(!a||!b||a.length!==b.length)return false;let n=0;for(let i=0;i<a.length;i++)n|=a.charCodeAt(i)^b.charCodeAt(i);return n===0;};
const response=(n,s='')=>new Response(s,{status:n,headers:{'Cache-Control':'no-store','Content-Type':'application/json'}});
export default {
  async fetch(req,env){
    const u=new URL(req.url);
    if(u.pathname==='/health'&&req.method==='GET')return response(200,'{"service":"refereesync-relay","version":1}');
    if(u.pathname==='/v1/rooms'&&req.method==='POST'){
      const ip=await digest(req.headers.get('CF-Connecting-IP')||'unknown');
      const gate=await env.RATES.getByName(ip).fetch('https://internal/check');
      if(!gate.ok)return response(429,'{"error":"rate limited"}');
      const room=hex(16),hostKey=hex(32);
      const r=await env.ROOMS.getByName(room).fetch('https://internal/init',{method:'POST',body:await digest(hostKey)});
      if(!r.ok)return response(503,'{"error":"room unavailable"}');
      return response(201,JSON.stringify({room,hostKey}));
    }
    if(u.pathname==='/v1/socket'&&req.method==='GET'&&req.headers.get('Upgrade')?.toLowerCase()==='websocket'){
      const room=req.headers.get('X-Room')||'',key=req.headers.get('Authorization')||'',role=req.headers.get('X-Role')||'';
      if(!/^[A-F0-9]{32}$/.test(room)||!/^Bearer [A-F0-9]{64}$/.test(key)||!['H','C'].includes(role))return response(400);
      return env.ROOMS.getByName(room).fetch(req);
    }
    return response(404);
  }
};
export class RateGate {
  constructor(ctx){this.ctx=ctx;}
  async fetch(){
    const now=Date.now();let s=await this.ctx.storage.get('rate');
    if(!s||now>=s.until)s={count:0,until:now+60000};
    if(s.count>=20)return response(429);
    s.count++;await this.ctx.storage.put('rate',s);await this.ctx.storage.setAlarm(s.until);
    return response(200);
  }
  async alarm(){await this.ctx.storage.deleteAll();}
}
export class Room {
  constructor(ctx){this.ctx=ctx;}
  async fetch(req){
    const path=new URL(req.url).pathname,store=this.ctx.storage;
    if(path==='/init'&&req.method==='POST'){
      if(await store.get('expires'))return response(409);
      const hash=await req.text();
      if(!/^[a-f0-9]{64}$/.test(hash))return response(400);
      const expires=Date.now()+WEEK;
      await store.put({hostHash:hash,expires});await store.setAlarm(expires);
      return response(201);
    }
    const expires=await store.get('expires');
    if(!expires||Date.now()>=expires)return response(410);
    if(req.headers.get('Upgrade')?.toLowerCase()!=='websocket')return response(400);
    const role=req.headers.get('X-Role'),key=(req.headers.get('Authorization')||'').slice(7);
    const hash=await digest(key);
    if(role==='H'){
      if(!equal(hash,await store.get('hostHash')))return response(403);
    }else if(role==='C'){
      let guest=await store.get('guestHash');
      if(!guest){
        // First visitor must still verify the end-to-end linking code on both phones.
        await store.put('guestHash',hash);guest=hash;
      }
      if(!equal(hash,guest))return response(403);
    }else return response(403);
    const other=role==='H'?'C':'H';
    // A replacement invalidates the previous connection and its cryptographic stream.
    for(const old of this.ctx.getWebSockets(role)){try{old.close(4001,'Replaced');}catch{}}
    const pair=new WebSocketPair(),client=pair[0],server=pair[1];
    this.ctx.acceptWebSocket(server,[role]);
    server.serializeAttachment({role});
    const peers=this.ctx.getWebSockets(other);
    if(peers.length){
      try{peers[0].send('paired');server.send('paired');}catch{try{server.close(4002,'Peer unavailable');}catch{}}
    }else server.send('waiting');
    return new Response(null,{status:101,webSocket:client});
  }
  async webSocketMessage(ws,message){
    const expires=await this.ctx.storage.get('expires');
    if(!expires||Date.now()>=expires){try{ws.close(4003,'Expired');}catch{}return;}
    const role=ws.deserializeAttachment()?.role;
    if(!role||typeof message==='string'||message.byteLength>65536||!this.ctx.getWebSockets(role).includes(ws)){
      try{ws.close(1008,'Invalid frame');}catch{}return;
    }
    const peer=this.ctx.getWebSockets(role==='H'?'C':'H')[0];
    if(!peer){try{ws.close(4002,'Peer offline');}catch{}return;}
    try{peer.send(message);}catch{try{ws.close(4002,'Peer unavailable');}catch{}}
  }
  async webSocketClose(ws,code,reason,clean){
    const role=ws.deserializeAttachment()?.role;
    if(role&&!this.ctx.getWebSockets(role).some(x=>x!==ws)){
      for(const peer of this.ctx.getWebSockets(role==='H'?'C':'H')){
        try{peer.close(4002,'Peer disconnected');}catch{}
      }
    }
    try{ws.close(1000,'Closed');}catch{}
  }
  async webSocketError(ws){await this.webSocketClose(ws,1006,'',false);}
  async alarm(){
    for(const ws of this.ctx.getWebSockets()){try{ws.close(4003,'Room expired');}catch{}}
    await this.ctx.storage.deleteAll();
  }
}
