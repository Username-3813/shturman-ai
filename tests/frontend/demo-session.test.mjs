import test from 'node:test';
import assert from 'node:assert/strict';
import {createDemoTransport, budgetValue, chatText, demoCommand, demoMap} from '../../src/main/resources/static/js/views/demo-session.js';

const state = {templateId:'spb',budgetRub:40000,replaced:[],removed:[],visited:[],pinned:[],rainDay:null};
const view = {demo:true, mapMode:'SCHEMATIC',template:{id:'spb'},state,days:[],suggestions:[],budget:{priceQuality:'DEMO_ESTIMATE'}};
function response(body,status=200,headers={}) {return new Response(JSON.stringify(body),{status,headers});}

test('demo budget permits zero and rejects blank, fractions, negatives and out-of-range values',()=>{
    for (const [raw,expected] of [['0',0],['40000',40000],[' 1000000 ',1000000]]) assert.equal(budgetValue(raw),expected);
    for(const raw of ['', ' ', '-1', '1.1', '1e3','1000001','Infinity','NaN']) assert.throws(()=>budgetValue(raw));
});
test('chat has its own server-aligned 300 character limit',()=>{
    assert.equal(chatText('  Дождь  '),'Дождь');
    assert.equal(chatText('а'.repeat(300)).length,300);
    for(const raw of ['', ' ', 'а'.repeat(301)]) assert.throws(()=>chatText(raw));
});
test('commands hold only a server state and the action-specific fields',()=>{
    const pointId='demo-spb-d1-p2';
    assert.deepEqual(demoCommand(state,'REPLACE_POINT',{pointId,budgetRub:22}),{state,action:'REPLACE_POINT',pointId});
    assert.deepEqual(demoCommand(state,'RAIN_PREVIEW',{dayNumber:2}),{state,action:'RAIN_PREVIEW',dayNumber:2});
    assert.deepEqual(demoCommand(state,'SET_BUDGET',{budgetRub:0}),{state,action:'SET_BUDGET',budgetRub:0});
    assert.deepEqual(demoCommand(state,'RESET'),{state,action:'RESET'});
    assert.throws(()=>demoCommand(state,'REPLACE_POINT',{pointId:'demo-moscow-d1-p1'}));
    assert.throws(()=>demoCommand(state,'REMOVE_POINT',{pointId:123}));
    assert.throws(()=>demoCommand(state,'RAIN_APPLY',{dayNumber:0}));
    assert.throws(()=>demoCommand(null,'RESET'));
    assert.throws(()=>demoCommand(state,'CREATE_TRIP'));
});
test('all demonstration traffic is restricted to public endpoints without cookies or auth headers',async()=>{
    const calls=[];
    const demo=createDemoTransport(async (path,options)=>{
        calls.push({path,options});
        if(path.endsWith('/templates'))return response({demo:true,mapMode:'SCHEMATIC',enabled:true,templates:[]});
        if(path.endsWith('/chat'))return response({demo:true,view,message:'demo'});
        return response(view);
    });
    await demo.catalog(); await demo.open('spb'); await demo.action(state,'RESET'); await demo.chat(null,'Питер');
    assert.deepEqual(calls.map(c=>c.path),['/api/v1/demo/templates','/api/v1/demo/templates/spb','/api/v1/demo/action','/api/v1/demo/chat']);
    for(const {options} of calls) {
        assert.equal(options.credentials,'omit');assert.equal(options.cache,'no-store');assert.equal(options.redirect,'error');
        assert.equal(options.headers?.Authorization,undefined);
    }
    assert.deepEqual(JSON.parse(calls[3].options.body),{state:null,message:'Питер'});
    await assert.rejects(demo.open('../trips'));
    assert.equal(calls.length,4);
});
test('network failures and 429 are reported without implicit replay',async()=>{
    let calls=0;
    const demo=createDemoTransport(async()=>{calls++;return response({},429,{'Retry-After':'12'});});
    await assert.rejects(demo.action(state,'RESET'),/12 с/);
    assert.equal(calls,1);
    const offline=createDemoTransport(async()=>{throw Error('offline');});
    await assert.rejects(offline.catalog(),/Нет связи/);
});
test('demo rejects genuine or mismatched routes and provider maps',async()=>{
    for(const invalid of [{...view,demo:false},{...view,mapMode:'PROVIDER'},{...view,template:{id:'moscow'}},{...view,budget:{priceQuality:'CONFIRMED'}}]){
        await assert.rejects(createDemoTransport(async()=>response(invalid)).open('spb'),/Некорректный/);
    }
});
test('local schematic breaks links across removed/invalid slots and never accepts geographic positions',()=>{
    const p=(name,mapX,mapY,removed=false)=>({name,mapX,mapY,removed});
    const result=demoMap({points:[p('A',1,2),p('B',20,30,true),p('C',30,40),p('D',40,50),{latitude:55,longitude:37}]});
    assert.deepEqual(result.points.map(p=>p.number),[1,3,4]);
    assert.deepEqual(result.links.map(l=>[l.from.name,l.to.name]),[['C','D']]);
});
