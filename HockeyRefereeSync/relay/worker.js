// RefereeSync relay: opaque, live-only forwarding. No match payloads are stored.
const WEEK=7*24*60*60*1000, DISCOVERY_TTL=120000;
const validRoom=s=>typeof s==='string'&&/^[A-F0-9]{32}$/.test(s);
const validKey=s=>typeof s==='string'&&/^[A-F0-9]{64}$/.test(s);
export function validPoint(p){return p&&Number.isFinite(p.lat)&&Number.isFinite(p.lon)&&Math.abs(p.lat)<=90&&Math.abs(p.lon)<=180;}
function xyz(p){
 const a=p.lat*Math.PI/180,b=p.lon*Math.PI/180,r=6371000;
 return [r*Math.cos(a)*Math.cos(b),r*Math.cos(a)*Math.sin(b),r*Math.sin(a)];
}
export function distance(a,b){
 const x=xyz(a),y=xyz(b),chord=Math.hypot(...x.map((v,i)=>v-y[i]));
 return 2*6371000*Math.asin(Math.min(1,chord/(2*6371000)));
}
export function cell(p){return xyz(p).map(v=>Math.floor(v/1000)).join(':');}
export function cells(p){
 const ranges=xyz(p).map(v=>[Math.floor((v-500)/1000),Math.floor((v+500)/1000)]);
 const out=[];
 for(let a=ranges[0][0];a<=ranges[0][1];a++)for(let b=ranges[1][0];b<=ranges[1][1];b++)
 for(let c=ranges[2][0];c<=ranges[2][1];c++)out.push([a,b,c].join(':'));
 return out;
}
async function input(req){
 if(Number(req.headers.get('Content-Length')||0)>2048)throw Error('large');
 const reader=req.body?.getReader();if(!reader)throw Error('missing');
 let chunks=[],size=0;
 while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;
 if(size>2048){await reader.cancel();throw Error('large');}chunks.push(value);}
 const data=new Uint8Array(size);let offset=0;for(const c of chunks){data.set(c,offset);offset+=c.length;}
 return JSON.parse(new TextDecoder().decode(data));
}

const hex=(n)=>Array.from(crypto.getRandomValues(new Uint8Array(n)),b=>b.toString(16).padStart(2,'0')).join('').toUpperCase();
const digest=async(s)=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s))),b=>b.toString(16).padStart(2,'0')).join('');
const equal=(a,b)=>{if(!a||!b||a.length!==b.length)return false;let n=0;for(let i=0;i<a.length;i++)n|=a.charCodeAt(i)^b.charCodeAt(i);return n===0;};
const response=(n,s='')=>new Response(s,{status:n,headers:{'Cache-Control':'no-store','Content-Type':'application/json'}});
export default {
  async fetch(req,env){
    const u=new URL(req.url);
    if(u.pathname==='/health'&&req.method==='GET')return response(200,'{"service":"refereesync-relay","version":1}');
    if(u.pathname.startsWith('/v2/')&&req.method==='POST'){
      if(!['/v2/create','/v2/announce','/v2/find','/v2/lock'].includes(u.pathname))return response(404);
      let p;try{p=await input(req);}catch{return response(400);}
      const ip=await digest(req.headers.get('CF-Connecting-IP')||'unknown');
      const gate=await env.RATES.getByName('v2:'+ip).fetch('https://internal/check-discovery');
      if(!gate.ok)return response(429);
      if(u.pathname==='/v2/find'){
        if(!validPoint(p))return response(400);
        const found=await Promise.all(cells(p).map(async name=>{
          const r=await env.RATES.getByName('geo:'+name).fetch('https://internal/find',{method:'POST',body:JSON.stringify(p)});
          return r.ok?await r.json():[];
        }));
        return response(200,JSON.stringify({rooms:[...new Set(found.flat())].slice(0,30)}));
      }
      if(!validRoom(p.room)||!validKey(p.key))return response(400);
      const stub=env.ROOMS.getByName(p.room),hash=await digest(p.key);
      if(u.pathname==='/v2/create'){
        return stub.fetch('https://internal/init2',{method:'POST',body:hash});
      }
      if(u.pathname==='/v2/lock'){
        if(!validKey(p.guestKey))return response(400);
        return stub.fetch('https://internal/lock',{method:'POST',body:JSON.stringify({hash,guest:await digest(p.guestKey)})});
      }
      if(!validPoint(p))return response(400);
      const allowed=await stub.fetch('https://internal/advertise',{method:'POST',body:hash});
      if(!allowed.ok)return response(403);
      return env.RATES.getByName('geo:'+cell(p)).fetch('https://internal/announce',{method:'POST',
         body:JSON.stringify({room:p.room,lat:p.lat,lon:p.lon})});
    }
    if(u.pathname==='/v1/rooms'&&req.method==='POST'){
      const ip=await digest(req.headers.get('CF-Connecting-IP')||'unknown');
      const gate=await env.RATES.getByName(ip).fetch('https://internal/check-discovery');
      if(!gate.ok)return response(429,'{"error":"rate limited"}');
      const room=hex(16),hostKey=hex(32);
      const r=await env.ROOMS.getByName(room).fetch('https://internal/init',{method:'POST',body:await digest(hostKey)});
      if(!r.ok)return response(503,'{"error":"room unavailable"}');
      return response(201,JSON.stringify({room,hostKey}));
    }
    if(u.pathname==='/v1/socket'&&req.method==='GET'&&req.headers.get('Upgrade')?.toLowerCase()==='websocket'){
      const room=req.headers.get('X-Room')||'',key=req.headers.get('Authorization')||'',role=req.headers.get('X-Role')||'';
      if(!/^[A-F0-9]{32}$/.test(room)||!/^Bearer [A-F0-9]{64}$/.test(key)||!['H','C'].includes(role))return response(400);
      const ip=await digest(req.headers.get('CF-Connecting-IP')||'unknown');
      const allowed=await env.RATES.getByName('socket:'+ip).fetch('https://internal/check');
      if(!allowed.ok)return response(429);
      return env.ROOMS.getByName(room).fetch(req);
    }
    return response(404);
  }
};
export class RateGate {
  constructor(ctx){this.ctx=ctx;}
  async fetch(req){
    const path=req?new URL(req.url).pathname:'/check';
    const now=Date.now();
    if(path==='/announce'||path==='/find'){
      const store=this.ctx.storage,records=(await store.get('rooms')||[]).filter(r=>now<r.until);
      const p=await req.json();
      if(path==='/find')return response(200,JSON.stringify(records.filter(r=>distance(p,r)<=500).map(r=>r.room)));
      const next=records.filter(r=>r.room!==p.room);
      if(next.length>=200)return response(429);
      next.push({...p,until:now+DISCOVERY_TTL});
      await store.put('rooms',next);
      await store.setAlarm(Math.min(...next.map(r=>r.until)));
      return response(200,'{}');
    }
    let s=await this.ctx.storage.get('rate');
    if(!s||now>=s.until)s={count:0,until:now+60000};
    if(s.count>=(path==='/check-discovery'?180:20))return response(429);
    s.count++;await this.ctx.storage.put('rate',s);await this.ctx.storage.setAlarm(s.until);
    return response(200);
  }
  async alarm(){
    const store=this.ctx.storage,rooms=await store.get('rooms');
    if(!rooms){await store.deleteAll();return;}
    const live=rooms.filter(r=>Date.now()<r.until);
    if(!live.length){await store.deleteAll();return;}
    await store.put('rooms',live);await store.setAlarm(Math.min(...live.map(r=>r.until)));
  }
}
export class Room {
  constructor(ctx){this.ctx=ctx;}
  async fetch(req){
    const path=new URL(req.url).pathname,store=this.ctx.storage;
    if((path==='/init'||path==='/init2')&&req.method==='POST'){
      const hash=await req.text();
      if(await store.get('expires')){
        if(path==='/init2'&&equal(hash,await store.get('hostHash'))&&Date.now()<await store.get('expires'))
          return response(200,'{}');
        return response(409);
      }
      if(!/^[a-f0-9]{64}$/.test(hash))return response(400);
      const expires=Date.now()+WEEK;
      await store.put({hostHash:hash,expires,automatic:path==='/init2'});await store.setAlarm(expires);
      return response(201,'{}');
    }
    const expires=await store.get('expires');
    if(!expires||Date.now()>=expires)return response(410);
    if(path==='/advertise'&&req.method==='POST'){
      const hash=await req.text();
      return equal(hash,await store.get('hostHash'))&&!(await store.get('guestHash'))?response(200,'{}'):response(403);
    }
    if(path==='/lock'&&req.method==='POST'){
      const p=await req.json();
      if(!equal(p.hash,await store.get('hostHash'))||!(/^[a-f0-9]{64}$/).test(p.guest))return response(403);
      await store.put('guestHash',p.guest);return response(200,'{}');
    }
    if(req.headers.get('Upgrade')?.toLowerCase()!=='websocket')return response(400);
    const role=req.headers.get('X-Role'),key=(req.headers.get('Authorization')||'').slice(7);
    const hash=await digest(key);
    if(role==='H'){
      if(!equal(hash,await store.get('hostHash')))return response(403);
    }else if(role==='C'){
      let guest=await store.get('guestHash');
      if(!guest){
        if(await store.get('automatic')){
          // Initial candidate is only provisional. No replacing an existing
          // guest; the host locks the resume secret after confirmed ECDH.
          if(this.ctx.getWebSockets('C').length)return response(409);
        }else{await store.put('guestHash',hash);guest=hash;}
      }
      if(guest&&!equal(hash,guest))return response(403);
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
