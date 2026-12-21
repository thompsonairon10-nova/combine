import test from 'node:test';
import assert from 'node:assert/strict';
import {createDesktop} from '../nova-live-desktop.mjs';

function fixture() {
  const state={clock:0,owner:false,inputs:[],digest:'a',pid:7};
  const read=async()=>({image:Buffer.from('fixture'),width:1600,height:900,app:'Test',pid:state.pid,digest:state.digest,labels:[]});
  const call=createDesktop({supported:true,now:()=>state.clock,read,
    lease:()=>({takenOver:state.owner}),send:async(args,signal,data)=>{
      state.inputs.push(JSON.parse(data));state.digest='b';
    }});
  return {state,call,observe:()=>call({action:'observe',approved:true})};
}
test('preview, scaled click, after image and replay protection',async()=>{
  const {call,state,observe}=fixture();
  assert.equal((await call({action:'observe'})).ok,false);
  const {frame}=await observe();
  const req={action:'click',frame,x:500,y:500,approved:true};
  assert.equal((await call({...req,preview:true})).preview,true);
  assert.equal(state.inputs.length,0);
  const result=await call(req);
  assert.equal(result.changed,true);
  assert.equal(result.verified,false);
  assert.equal((await call(req)).ok,false);
  assert.deepEqual(state.inputs,[['click','800','450','left','1']]);
});
test('stale screen, owner takeover, wrong app, invalid coordinate and expiry stop input',async()=>{
  for(const change of [{digest:'c'},{owner:true},{pid:8},{clock:60001},{x:1000}]){
    const {call,state,observe}=fixture();
    const {frame}=await observe();
    Object.assign(state,change);
    assert.equal((await call({action:'click',approved:true,x:state.x??5,y:1,frame})).ok,false);
    assert.equal(state.inputs.length,0);
  }
});
test('stop cancels outstanding observation and busy rejects overlap',async()=>{
  let release;
  const call=createDesktop({supported:true,lease:()=>({}),read:()=>new Promise(r=>{release=r})});
  const pending=call({action:'observe',approved:true});
  assert.equal((await call({action:'observe',approved:true})).ok,false);
  assert.equal((await call({action:'stop'})).stopRequested,true);
  release({});
  assert.equal((await pending).error,'Stopped');
});

test('watch suppresses duplicates, rotates references and limits voice actions',async()=>{
  const {call,state}=fixture();
  const watch=frame=>call({approved:true,action:'watch',frame});
  const first=await watch();
  const second=await watch(first.frame);
  assert.equal(first.changed,true);
  assert.equal(second.changed,false);
  assert.equal(second.screenTextUntrusted,undefined);
  assert.notEqual(first.frame,second.frame);
  const quick=(frame,phrase)=>call({approved:true,action:'quick',frame,phrase});
  assert.equal((await quick(second.frame,'next tab')).dispatched,true);
  assert.equal((await quick(second.frame,'next tab')).ok,false);
  assert.equal((await quick((await watch()).frame,'delete files')).ok,false);
  const stale=await watch();
  state.pid++;
  assert.equal((await quick(stale.frame,'scroll up')).ok,false);
  const expired=await watch();
  state.clock+=16000;
  assert.equal((await quick(expired.frame,'scroll up')).ok,false);
  assert.deepEqual(state.inputs,[['keys','ctrl+tab']]);
});
test('watch leaves an outstanding planner observation usable',async()=>{
  const {call,observe}=fixture();
  const {frame}=await observe();
  await call({action:'watch',approved:true});
  assert.equal((await call({action:'scroll',approved:true,frame,amount:2})).ok,true);
});

test('preview is opt-in, fits the phone envelope and suppresses unchanged images',async()=>{
  const read=async(signal,enabled)=>({pid:4,width:1000,height:600,digest:'1',app:'Test',
    jpeg:enabled?'a'.repeat(7200):undefined,labels:Array(80).fill({text:'M'.repeat(100),x:10,y:20})});
  const call=createDesktop({read,lease:()=>({}),supported:true});
  const req={action:'watch',approved:true};
  assert.equal((await call(req)).jpeg,undefined);
  const first=await call({...req,thumbnail:true});
  assert.equal(first.jpeg.length,7200);
  assert.ok(JSON.stringify(first).length<12000);
  const next=await call({...req,thumbnail:true,frame:first.frame});
  assert.equal(next.jpeg,undefined);
});
