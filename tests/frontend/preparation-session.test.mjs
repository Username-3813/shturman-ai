import test from 'node:test';
import assert from 'node:assert/strict';
import {PreparationSession, PREPARATIONS, readFields, QUESTIONS} from '../../src/main/resources/static/js/views/preparation-session.js';

const id = '12345678-1234-1234-1234-123456789abc';
const base = {id, version:0, state:'OPEN', readyToConfirm:false, fields:{}, questions:['CITY_REQUIRED'], searchHints:[]};
function fixture() {
    const calls = [], values = new Map(), responses = [];
    let index = 0;
    const storage = {getItem:k=>values.get(k), setItem:(k,v)=>values.set(k,v), removeItem:k=>values.delete(k)};
    const request = async (method,path,body,options) => {
        calls.push({method,path,body,options});
        const r = responses.shift();
        if (r instanceof Error) throw r;
        if (typeof r === 'function') return r();
        return r;
    };
    const plugins = {get:(p)=>request('GET',p),post:(p,b,o)=>request('POST',p,b,o),del:(p,o)=>request('DELETE',p,undefined,o),
        key:()=> 'key-' + (++index), storage};
    const session = new PreparationSession(plugins);
    return {session,calls,responses,values,plugins};
}
const error = (status,code) => Object.assign(new Error('test failure'),{status,body:{code}});

test('start opens only preparation; no route creation; confirmation unavailable', async () => {
    const f = fixture(); f.responses.push(base); await f.session.open();
    assert.equal(f.calls[0].path,PREPARATIONS); assert.equal(f.calls[0].method,'POST');
    assert.equal(f.session.canConfirm,false); assert.equal(await f.session.confirm(),undefined);
    assert.equal(f.calls.length,1);
});
test('manual fields, null versus zero, and separate confirmation', async () => {
    const f = fixture(), fields={city:'Казань',budget:0,childrenCount:0,adultsCount:2};
    f.responses.push(base,{...base,version:1,readyToConfirm:true,fields,questions:[]},{tripId:42});
    await f.session.open(id); await f.session.turn(fields,null,true);
    assert.equal(f.calls[0].method,'GET');
    assert.deepEqual(f.calls[1].body,{expectedVersion:0,fields,acknowledgeUnparsed:true});
    assert.equal(f.calls[1].options.retry,false);
    assert.equal(f.session.canConfirm,true);
    await f.session.confirm();
    assert.deepEqual(f.calls[2].body,{expectedVersion:1,confirmed:true});
    assert.notEqual(f.calls[1].options.headers['Idempotency-Key'],f.calls[2].options.headers['Idempotency-Key']);
    assert.equal(f.session.view.createdTripId,42);
    assert.equal(f.session.view.state,'CREATED');
    assert.equal(f.calls.filter(c=>c.path.includes('/itinerary')).length,0);
});
test('AI explicit turn, ambiguous network, exact replay and no raw text stored', async () => {
    const f = fixture(); f.responses.push(base,error(0),{...base,version:1,mode:'AI'});
    await f.session.open();
    await assert.rejects(f.session.turn(null,'двое взрослых',false));
    assert.equal(f.session.canConfirm,false);
    assert.equal(f.calls[1].body.allowAi,true);
    assert.equal(f.calls[1].body.message,'двое взрослых');
    assert.equal(f.calls[1].options.retry,false);
    assert.equal([...f.values.values()].some(v=>v.includes('двое')),false);
    assert.equal(await f.session.turn(null,'другое сообщение',false),undefined);
    assert.equal(f.calls.length,2);
    await f.session.retry();
    assert.deepEqual(f.calls[1],f.calls[2]);
    assert.equal(f.values.size,0);
});
test('pending request survives reload as metadata only; GET reconciles result', async () => {
    const f=fixture(); f.responses.push(base,error(503),base,{...base,version:1});
    await f.session.open(id);
    await assert.rejects(f.session.turn(null,'музеи',false));
    const replacement=new PreparationSession(f.plugins);
    await replacement.open(id);
    assert.equal(replacement.pending.body,null);
    assert.equal(await replacement.retry(),undefined);
    assert.equal(replacement.canConfirm,false);
    await replacement.refresh();
    assert.equal(replacement.pending,null);
    assert.equal(f.values.size,0);
});
test('idempotency conflict in progress retained but rejected version clears pending', async () => {
    const f=fixture(); f.responses.push(base,error(409,'IDEMPOTENCY_IN_PROGRESS'),error(409,'CONFLICT'),{...base,version:2});
    await f.session.open(); await assert.rejects(f.session.turn(null,'парк',false));
    assert.ok(f.session.pending); await assert.rejects(f.session.retry());
    assert.equal(f.session.pending,null);
    await f.session.refresh();
    assert.equal(f.session.view.version,2);
});
test('AI disabled response allows manual continuation without new AI request', async () => {
    const f=fixture(); f.responses.push(base,{...base,version:1,mode:'MANUAL_AI_DISABLED',questions:['REVIEW_UNRESOLVED_REQUIREMENTS']},{...base,version:2,readyToConfirm:true,questions:[]});
    await f.session.open(); await f.session.turn(null,'поездка',false);
    assert.equal(f.session.canConfirm,false);
    await f.session.turn({city:'Казань'},null,true);
    assert.equal(f.calls[2].body.allowAi,undefined);
    assert.equal(f.calls[2].body.acknowledgeUnparsed,true);
});
test('cancel is versioned; rejects other operations once cancelled', async () => {
    const f=fixture(); f.responses.push({...base,version:3},{...base,version:4,state:'CANCELLED'});
    await f.session.open(id); await f.session.cancel();
    assert.equal(f.calls[1].path,PREPARATIONS+'/'+id+'?expectedVersion=3');
    assert.equal(f.calls[1].method,'DELETE');
    assert.equal(await f.session.turn(null,'test',false),undefined);
});
test('parallel clicks do not issue second mutation', async () => {
    const f=fixture(); let resolve;
    f.responses.push(base,()=>new Promise(r=>resolve=r));
    await f.session.open();
    const first=f.session.turn(null,'test',false);
    assert.equal(await f.session.turn(null,'second',false),undefined);
    assert.equal(f.calls.length,2);
    resolve({...base,version:1}); await first;
});
test('field values preserve explicit zero, unknown and local dates', () => {
    const values={city:' Казань ',startDate:'2027-05-10',endDate:'2027-05-10',budget:'0',adultsCount:'2',childrenCount:'0',interests:'музеи, парки',pace:'',transportPreference:'',maxDailyWalkingKm:''};
    const form={elements:{namedItem:name=>({value:values[name]})}};
    const fields=readFields(form);
    assert.equal(fields.budget,0); assert.equal(fields.childrenCount,0);
    assert.equal(fields.maxDailyWalkingKm,null); assert.equal(fields.startDate,'2027-05-10');
    assert.deepEqual(fields.interests,['музеи','парки']);
    assert.ok(QUESTIONS.REVIEW_UNRESOLVED_REQUIREMENTS);
});
