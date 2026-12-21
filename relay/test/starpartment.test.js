import test from 'node:test';
import assert from 'node:assert/strict';
import { createApartment, updateApartment, restoreApartment, emptyHistories, appendTurn, characterContext, requestCharacterReply } from '../src/starpartment.js';
const change = (s, a) => updateApartment(s, a, s.revision);

test('both characters start at distinct stations; selection does not move them', () => {
  const initial = createApartment(0);
  const next = change(initial, {type:'select', character:'nova'});
  assert.equal(next.selected, 'nova');
  assert.deepEqual(next.actors, initial.actors);
  assert.notEqual(initial.actors.star.station, initial.actors.nova.station);
  assert.equal(initial.selected, 'star');
});
test('movement validates stations, actors, occupancy, and revision', () => {
  const s = createApartment(0);
  assert.throws(() => change(s, {type:'move', character:'star', station:'bookshelf'}), /occupied/);
  assert.throws(() => change(s, {type:'move', character:'star', station:'unknown'}), /Unknown station/);
  assert.throws(() => change(s, {type:'move', character:'__proto__', station:'easel'}), /Unknown character/);
  assert.throws(() => updateApartment(s, {type:'select',character:'nova'}, 1), /Stale/);
  const next=change(s,{type:'move',character:'star',station:'easel'});
  assert.equal(next.actors.star.activity,'painting');
  assert.equal(next.actors.nova.station,'bookshelf');
});
test('dormant mode holds position; ambient handles long absence without backlog', () => {
  let s=createApartment(0);
  s=change(s,{type:'tick',now:86400000});
  assert.equal(s.actors.star.station,'couch');
  s=change(s,{type:'mode',mode:'ambient',now:86400000});
  const later=change(s,{type:'tick',now:86400000*365});
  assert.equal(later.events.length,1);
  assert.notEqual(later.actors.star.station,later.actors.nova.station);
  assert.deepEqual(later, JSON.parse(JSON.stringify(later)));
  assert.throws(()=>change(later,{type:'tick',now:0}),/Invalid time/);
});
test('ambient stations do not collide over consecutive ticks; log stays bounded', () => {
  let s=change(createApartment(0), {type:'mode',mode:'ambient',now:0});
  for(let i=1;i<100;i++) {
    s=change(s,{type:'tick',now:i*900000});
    assert.notEqual(s.actors.star.station,s.actors.nova.station);
  }
  assert.equal(s.events.length,40);
});
test('private histories do not leak across characters or into the apartment state', () => {
  const s=createApartment(0);
  let h=appendTurn(emptyHistories(),'star','user','private star note');
  h=appendTurn(h,'nova','user','nova question');
  const nova=characterContext(s,h,'nova');
  assert.equal(nova.profile.provider,'openai');
  assert.deepEqual(nova.history,[{role:'user',text:'nova question'}]);
  assert.ok(!JSON.stringify(s).includes('private star note'));
  nova.history[0].text='changed';
  assert.equal(h.nova[0].text,'nova question');
  for(let i=0;i<40;i++) h=appendTurn(h,'star','user',String(i));
  assert.equal(h.star.length,24);
});
test('provider calls are explicit, opt-in, and isolated; failed requests do not mutate history', async () => {
  const s=createApartment(0), h=emptyHistories(); let calls=0;
  const adapter=async ctx=>{calls++;assert.equal(ctx.profile.provider,'openai');return 'Mock response';};
  await assert.rejects(requestCharacterReply({state:s,histories:h,character:'nova',prompt:'Hello',adapter}),/authorized/);
  assert.equal(calls,0);
  const result=await requestCharacterReply({state:s,histories:h,character:'nova',prompt:'Hello',adapter,cloudAllowed:true});
  assert.equal(calls,1); assert.equal(result.reply,'Mock response');
  assert.equal(result.histories.nova.length,2); assert.deepEqual(result.histories.star,[]);
  await assert.rejects(requestCharacterReply({state:s,histories:h,character:'star',prompt:'Hello',adapter:async()=>{throw new Error('offline');},cloudAllowed:true}),/offline/);
  assert.deepEqual(h,emptyHistories());
});
test('snapshot restores versioned world state and rejects collisions or unknown schema', () => {
  const s=change(createApartment(0), {type:'move',character:'star',station:'easel'});
  assert.deepEqual(restoreApartment(JSON.stringify(s)),s);
  assert.throws(()=>restoreApartment(JSON.stringify({...s,version:9})),/Invalid snapshot/);
  assert.throws(()=>restoreApartment(JSON.stringify({...s,actors:{star:{station:'couch'},nova:{station:'couch'}}})),/occupied/);
  const cleaned=restoreApartment(JSON.stringify({...s, privateHistory:'do not import'}));
  assert.ok(!Object.hasOwn(cleaned,'privateHistory'));
});
