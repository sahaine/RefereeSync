import test from 'node:test';
import assert from 'node:assert/strict';
import {Room,RateGate} from './worker.js';
class Storage {
  constructor(){this.data=new Map();this.alarm=null;}
  async get(k){return this.data.get(k);}
  async put(k,v){if(typeof k==='string')this.data.set(k,v);else for(const [a,b] of Object.entries(k))this.data.set(a,b);}
  async setAlarm(t){this.alarm=t;}
  async deleteAll(){this.data.clear();}
}
test('room expires seven days after creation and alarm clears all stored metadata',async()=>{
  const storage=new Storage(),ctx={storage,getWebSockets:()=>[]},room=new Room(ctx);
  const before=Date.now();
  let res=await room.fetch(new Request('https://internal/init',{method:'POST',body:'a'.repeat(64)}));
  assert.equal(res.status,201);
  const expiry=await storage.get('expires');
  assert.ok(expiry>=before+604800000&&expiry<=Date.now()+604800000);
  assert.equal(storage.alarm,expiry);
  await storage.put('guestHash','b'.repeat(64));
  await room.alarm();assert.equal(storage.data.size,0);
  res=await room.fetch(new Request('https://internal/v1/socket'));
  assert.equal(res.status,410);
});
test('creation rate limit and cleanup',async()=>{
  const storage=new Storage(),gate=new RateGate({storage});
  for(let i=0;i<20;i++)assert.equal((await gate.fetch()).status,200);
  assert.equal((await gate.fetch()).status,429);
  await gate.alarm();assert.equal(storage.data.size,0);
});
test('malformed room initialisation rejected',async()=>{
  const storage=new Storage(),room=new Room({storage});
  assert.equal((await room.fetch(new Request('https://internal/init',{method:'POST',body:'bad'}))).status,400);
  assert.equal(storage.data.size,0);
});

import {distance,cell,cells,validPoint} from './worker.js';
test('500 metre discovery includes candidates across cells and rejects distant matches',async()=>{
  const origin={lat:53.46,lon:-1.46};
  const close={lat:53.464,lon:-1.46},far={lat:53.465,lon:-1.46};
  assert.ok(distance(origin,close)<500);
  assert.ok(distance(origin,far)>500);
  assert.ok(cells(origin).includes(cell(close)));
  const storage=new Storage(),gate=new RateGate({storage});
  for(const p of [close,far])await gate.fetch(new Request('https://internal/announce',{method:'POST',
      body:JSON.stringify({...p,room:p===close?'near':'far'})}));
  let r=await gate.fetch(new Request('https://internal/find',{method:'POST',body:JSON.stringify(origin)}));
  assert.deepEqual(await r.json(),['near']);
  const expired=(await storage.get('rooms')).map(r=>({...r,until:Date.now()-1}));
  await storage.put('rooms',expired);await gate.alarm();
  assert.equal(storage.data.size,0);
});
test('geometry handles date line and high latitude',()=>{
  const a={lat:89.99,lon:179.99},b={lat:89.99,lon:-179.99};
  assert.ok(distance(a,b)<500);assert.ok(cells(a).includes(cell(b)));
  assert.equal(validPoint({lat:100,lon:0}),false);
});
test('automatic room creation is idempotent only for authenticated host',async()=>{
  const storage=new Storage(),room=new Room({storage});
  const req=key=>new Request('https://internal/init2',{method:'POST',body:key});
  assert.equal((await room.fetch(req('a'.repeat(64)))).status,201);
  const expiry=await storage.get('expires');
  assert.equal((await room.fetch(req('a'.repeat(64)))).status,200);
  assert.equal(await storage.get('expires'),expiry);
  assert.equal((await room.fetch(req('b'.repeat(64)))).status,409);
  const lock=await room.fetch(new Request('https://internal/lock',{method:'POST',
    body:JSON.stringify({hash:'a'.repeat(64),guest:'c'.repeat(64)})}));
  assert.equal(lock.status,200);
  assert.equal((await room.fetch(new Request('https://internal/advertise',{method:'POST',body:'a'.repeat(64)}))).status,403);
});
