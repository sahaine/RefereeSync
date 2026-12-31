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
