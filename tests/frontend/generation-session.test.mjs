import test from 'node:test';
import assert from 'node:assert/strict';
import {GenerationSession,generationRequest,rebuildRequest,hoursRequest,hoursLabel,protectedPoint} from '../../src/main/resources/static/js/views/generation-session.js';
const job=(id,status='PENDING',tripId=7)=>({jobId:id,status,tripId,warnings:[]});
const form={regenerate:false,expectedRouteVersion:2,preferences:{pace:'SLOW'}};
function fixture(){
    const calls=[],responses=[],values=new Map();let n=0,now=10000;
    const call=async(method,path,body,options)=>{calls.push({method,path,body,options});const r=responses.shift();if(r instanceof Error)throw r;if(typeof r==='function')return r();return r;};
    const deps={tripId:7,get:p=>call('GET',p),post:(p,b,o)=>call('POST',p,b,o),key:()=> 'key-'+(++n),now:()=>now,storage:{getItem:k=>values.get(k),setItem:(k,v)=>values.set(k,v),removeItem:k=>values.delete(k)}};
    return {s:new GenerationSession(deps),calls,responses,values,deps,advance:ms=>now+=ms};
}
const fail=(status,code)=>Object.assign(new Error('synthetic'),{status,code});
test('read-only latest on open finds existing job, cannot enqueue again',async()=>{
    const f=fixture();f.responses.push(job(11));await f.s.sync();
    assert.equal(f.calls[0].method,'GET');assert.match(f.calls[0].path,/jobs\/latest$/);
    assert.equal(f.s.active,true);assert.equal(await f.s.start('generate',form),undefined);assert.equal(f.calls.length,1);
});
test('manual explicit generation with version and stable key, unknown network result',async()=>{
    const f=fixture();f.responses.push(null,fail(0),null,job(12));
    await f.s.sync();await assert.rejects(f.s.start('generate',form));assert.equal(f.s.canRetry,false);
    await f.s.sync();assert.equal(f.s.canRetry,true);await f.s.retry();
    assert.deepEqual(f.calls[1],f.calls[3]);assert.equal(f.calls[1].options.retry,false);assert.equal(f.values.size,0);
});
test('reload reconciles new task from latest; no post',async()=>{
    const f=fixture();f.responses.push(job(11,'FAILED'),fail(503),job(12));
    await f.s.sync();await assert.rejects(f.s.start('generate',form));
    const r=new GenerationSession(f.deps);assert.ok(r.pending);
    await r.sync();assert.equal(r.latest.jobId,12);assert.equal(r.pending,null);
    assert.equal(f.calls.filter(c=>c.method==='POST').length,1);
});
test('failed polling never unlocks generation; terminal status returned by server',async()=>{
    const f=fixture();f.responses.push(job(11),fail(0),job(11,'DEAD'));
    await f.s.sync();await assert.rejects(f.s.checkJob(11));assert.equal(f.s.canStart,false);
    await f.s.sync();assert.equal(f.s.latest.status,'DEAD');assert.equal(f.s.canStart,true);
});
test('rejects foreign job and 409 forces read before another mutation',async()=>{
    const f=fixture();f.responses.push(null,fail(409,'ROUTE_CHANGED'),job(99,'PENDING',3));
    await f.s.sync();await assert.rejects(f.s.start('generate',form));
    assert.equal(f.s.pending,null);assert.equal(f.s.canStart,false);
    await assert.rejects(f.s.sync());assert.equal(f.s.canStart,false);
});
test('no retry after the server key window expires',async()=>{
    const f=fixture();f.responses.push(null,fail(503),null);
    await f.s.sync();await assert.rejects(f.s.start('generate',form));f.advance(86400000);
    await f.s.sync();assert.equal(f.s.canRetry,false);assert.equal(await f.s.retry(),undefined);
    assert.equal(f.calls.filter(c=>c.method==='POST').length,1);
});
test('double submit refuses a concurrent generation',async()=>{
    const f=fixture();let done;f.responses.push(null,()=>new Promise(r=>done=r));
    await f.s.sync();const first=f.s.start('generate',form);
    assert.equal(await f.s.start('generate',form),undefined);assert.equal(f.calls.length,2);
    done(job(4));await first;
});
test('generation sends saved version and selected pace, no invented child settings',()=>{
    assert.deepEqual(generationRequest({version:0},[],'SLOW'),{regenerate:false,expectedRouteVersion:0,preferences:{pace:'SLOW'}});
    assert.throws(()=>generationRequest({version:0},[],'INDIVIDUAL',{maxPointsPerDay:15,bufferMinutes:0,maxTransferMinutes:5}));
    const body=generationRequest({version:4},[{}],'INDIVIDUAL',{maxPointsPerDay:4,bufferMinutes:0,maxTransferMinutes:5});
    assert.equal(body.regenerate,true);assert.equal(body.preferences.paceSettings.bufferMinutes,0);
});
test('partial rebuild uses only non-rest day IDs, version and protected point awareness',()=>{
    const days=[{id:1,restDay:false},{id:2,restDay:true}];
    assert.deepEqual(rebuildRequest({version:2},days,[1]),{expectedRouteVersion:2,dayIds:[1]});
    assert.throws(()=>rebuildRequest({version:2},days,[2]));assert.throws(()=>rebuildRequest({version:2},days,[1,1]));
    assert.equal(protectedPoint({visitBooked:true}),true);assert.equal(protectedPoint({source:'USER'}),true);
});
test('opening hours requires explicit confirmation, selected eligible points and max six',()=>{
    const proposal={routeVersion:3,maxPoints:6,points:Array.from({length:7},(_,i)=>({pointId:i+1}))};
    assert.deepEqual(hoursRequest(proposal,[2,6]),{expectedRouteVersion:3,pointIds:[2,6],confirm:true});
    assert.throws(()=>hoursRequest(proposal,[1,2,3,4,5,6,7]));
    assert.throws(()=>hoursRequest(proposal,[99]));assert.throws(()=>hoursRequest(proposal,[1,1]));
    assert.match(hoursLabel('DATA_STALE: OPENING_HOURS_UNKNOWN'),/не вернул/);
});
