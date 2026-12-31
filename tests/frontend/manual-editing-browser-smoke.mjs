// Optional real-browser smoke using synthetic HTTP only. No project backend, credentials, or external providers.
import {createServer} from 'node:http';
import {readFile, mkdtemp, rm} from 'node:fs/promises';
import {resolve, join, relative, isAbsolute, sep} from 'node:path';
import {tmpdir} from 'node:os';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';

const browser = process.env.SMOKE_BROWSER;
if (!browser) throw new Error('Set SMOKE_BROWSER to the local Chromium/Edge executable.');
const staticRoot = resolve('src/main/resources/static');
const fixture = '<!doctype html><meta charset="utf-8"><div id="app"></div><pre id="result">RUNNING</pre><script type="module" src="/smoke-fixture.js"></script>';
const fixtureJs = `
import {renderItinerary} from '/js/views/trip-itinerary.js';
import {renderBudget} from '/js/views/trip-panels.js';
location.hash='#/trips/7';
const app=document.querySelector('#app'),out=document.querySelector('#result');
app.innerHTML='<div id="gen"></div><div id="days"></div><div id="budget"></div><div id="toasts"></div>';
const el={gen:app.querySelector('#gen'),days:app.querySelector('#days'),budget:app.querySelector('#budget')};
const point={id:21,name:'Музей & парк',type:'ATTRACTION',source:'AI',dgisId:'fixture',catalogVerifiedAt:'2026-12-31T00:00:00Z',openingHoursStatus:'DATA_STALE',costEstimate:0,visitPrice:{unit:'PER_PERSON',quality:'APPROXIMATE',source:'ESTIMATE'},startTime:'10:00',endTime:'12:00'};
const day1={id:5,date:'2027-01-01',dayNumber:1,points:[point]},day2={id:6,date:'2027-01-02',dayNumber:2,points:[]};
const article={pointId:21,dayId:5,kind:'VISIT',category:'TICKETS',name:point.name,unit:'PER_PERSON',quality:'APPROXIMATE',rate:0,paid:0,unpaidKnown:0,remainingUnknownParts:1};
const ctx={id:'7',owner:true,editable:true,trip:{version:2,startDate:'2027-01-01',endDate:'2027-01-02',restDays:[],myRole:'OWNER'},el,generation:{canStart:true},
    itinerary:{days:[day1,day2],warnings:[]},budget:{totalBudget:1000,remaining:1000,factTotal:0,forecast:0,state:'GREEN',stateLabel:'В пределах бюджета',breakdown:{forecastComplete:false,categories:{},days:{},articles:[article]},warnings:[]}};
let calls=[],expenses=[];
ctx.renderAll=()=>{renderItinerary(el.days,ctx);renderBudget(el.budget,ctx);};
ctx.refresh=async()=>ctx.renderAll();
window.fetch=async(path,opt={})=>{
    const body=opt.body?JSON.parse(opt.body):null;calls.push({path,method:opt.method,body,headers:opt.headers});
    let result={};
    if(opt.method==='GET'&&path.endsWith('/expenses'))result=expenses;
    else if(opt.method==='PATCH'&&path.endsWith('/schedule')){
        if(body.expectedRouteVersion!==2||body.slots[0].pointId!==21||body.slots[0].startTime!=='10:30')throw Error('wrong schedule');
        point.startTime='10:30';ctx.trip.version++;result={routeVersion:3,warnings:[]};
    }else if(opt.method==='PUT'&&path.endsWith('/schedule/order')){
        if(body.expectedRouteVersion!==3||body.days[0].points.length!==0||body.days[1].points[0].pointId!==21)throw Error('wrong permutation');
        day1.points=[];day2.points=[point];ctx.trip.version++;result={routeVersion:4,warnings:[]};
    }else if(opt.method==='GET'&&path.includes('/places?q=')){
        result=[{id:'dgis:22',name:'<b>Галерея</b>',address:'Улица тест',rating:null}];
    }else if(opt.method==='POST'&&path.endsWith('/days/5/places')){
        if(body.expectedRouteVersion!==4||body.externalId!=='dgis:22'||body.startTime!=='14:00')throw Error('wrong place body');
        day1.points=[{...point,id:22,name:'Галерея',dgisId:'dgis:22',startTime:'14:00',endTime:'15:00'}];ctx.trip.version++;result={routeVersion:5,warnings:[]};
    }else if(opt.method==='PUT'&&path.endsWith('/budget/points/21/VISIT/price')){
        if(body.expectedRouteVersion!==5||body.quality!=='APPROXIMATE'||body.amount!==0||body.childRate!==null)throw Error('wrong price');
        ctx.trip.version++;result={};
    }else if(opt.method==='POST'&&path.endsWith('/expenses')){
        if(body.expectedRouteVersion!==6||body.amount!==100||!opt.headers['Idempotency-Key'])throw Error('wrong expense');
        expenses=[{id:31,amount:100,category:'FOOD',note:'test',updatedAt:'2026-12-31T05:30:01Z'}];result=expenses[0];
    }else if(opt.method==='PATCH'&&path.endsWith('/expenses/31')){
        if(body.expectedRouteVersion!==6||body.expectedUpdatedAt!==expenses[0].updatedAt||body.note!=='changed')throw Error('wrong expense edit');
        expenses[0]={...expenses[0],note:'changed',updatedAt:'2026-12-31T05:30:02Z'};result=expenses[0];
    }else throw Error('Unexpected mocked call: '+path);
    return new Response(JSON.stringify(result),{status:200,headers:{'Content-Type':'application/json'}});
};
const check=(condition,text)=>{if(!condition)throw Error(text)};
const tick=async()=>{for(let i=0;i<20;i++)await new Promise(r=>setTimeout(r,5));};
const modal=()=>document.querySelector('[data-body]');
const field=n=>modal().querySelector('[name="'+n+'"]');
const submit=()=>modal().querySelector('button[type="submit"]');
const click=(attr,value,id)=>{const a=[...app.querySelectorAll('['+attr+'="'+value+'"]')].find(x=>id==null||x.dataset.id===String(id));if(!a)throw Error('Missing button: '+value);a.click();};
try{
    await ctx.refresh();await tick();
    check(calls.every(c=>c.method==='GET'),'opening edited or spent');
    check(!el.budget.textContent.includes('Прогнозный остаток'),'incomplete final balance visible');
    click('data-manual','schedule',5);field('start').value='10:30';submit().click();await tick();
    check(ctx.trip.version===3,'schedule not saved');
    click('data-manual','move',21);field('day').value='6';field('day').dispatchEvent(new Event('change'));
    field('start').value='10:30';field('end').value='12:00';submit().click();await tick();
    check(ctx.trip.version===4&&day2.points[0].id===21,'move not saved');
    click('data-manual','add',5);field('q').value='Галерея';submit().click();await tick();
    check(calls.filter(c=>c.method==='POST').length===0,'search automatically added');
    check(!modal().querySelector('[data-results] b'),'unescaped catalog name');
    modal().querySelector('[data-results] [name="start"]').value='14:00';modal().querySelector('[data-results] [name="end"]').value='15:00';
    modal().querySelector('[data-results] button[type="submit"]').click();await tick();
    check(ctx.trip.version===5,'place not added');
    click('data-budget','price',0);field('quality').value='CONFIRMED';field('quality').dispatchEvent(new Event('change'));submit().click();await tick();
    check(modal().querySelector('[data-form-error]').textContent.includes('источник'),'confirmed price without source');
    field('quality').value='APPROXIMATE';field('quality').dispatchEvent(new Event('change'));field('amount').value='0';submit().click();await tick();
    check(ctx.trip.version===6,'price not saved');
    click('data-budget','add');field('amount').value='100';field('note').value='test';submit().click();await tick();
    check(expenses.length===1&&el.budget.textContent.includes('test'),'expense not visible');
    click('data-budget','edit',31);field('note').value='changed';submit().click();await tick();
    check(expenses[0].note==='changed','expense edit not saved');
    check(calls.filter(c=>c.method==='POST').length===2,'unexpected post');
    out.textContent='BROWSER_SMOKE_PASS';
}catch(e){out.textContent='BROWSER_SMOKE_FAIL: '+e.message;}
`;
const server=createServer(async (req,res)=>{
    try{
        const path=new URL(req.url,'http://127.0.0.1').pathname;
        if(path==='/'){res.setHeader('content-type','text/html; charset=utf-8');res.end(fixture);return;}
        if(path==='/smoke-fixture.js'){res.setHeader('content-type','text/javascript; charset=utf-8');res.end(fixtureJs);return;}
        if(!path.startsWith('/js/')){res.writeHead(404);res.end();return;}
        const file=resolve(staticRoot,'.'+path), rel=relative(staticRoot,file);
        if(rel.startsWith('..'+sep)||isAbsolute(rel)) throw Error('outside static root');
        res.setHeader('content-type','text/javascript; charset=utf-8');res.end(await readFile(file));
    }catch{res.writeHead(404);res.end();}
});
await new Promise(r=>server.listen(0,'127.0.0.1',r));
const profile=await mkdtemp(join(tmpdir(),'shturman-v52-smoke-'));
try{
    const child=spawn(browser,['--headless=new','--disable-gpu','--disable-background-networking','--no-first-run',
        '--no-default-browser-check','--disable-extensions','--user-data-dir='+profile,'--virtual-time-budget=8000',
        '--dump-dom','http://127.0.0.1:'+server.address().port+'/'],{windowsHide:true,stdio:['ignore','pipe','pipe']});
    let stdout='',stderr='';
    child.stdout.on('data',d=>stdout+=d);
    child.stderr.on('data',d=>stderr+=d);
    const code=await new Promise((resolve,reject)=>{
        const timeout=setTimeout(()=>{child.kill();reject(new Error('Browser timeout'));},40000);
        child.on('error',e=>{clearTimeout(timeout);reject(e);});
        child.on('close',c=>{clearTimeout(timeout);resolve(c);});
    });
    const result=stdout.match(new RegExp('<pre id="result">([^<]+)</pre>'))?.[1];
    assert.equal(code,0,stderr.slice(-500));
    assert.equal(result,'BROWSER_SMOKE_PASS',result||'Browser smoke fixture did not finish');
    console.log(result);
}finally{
    await new Promise(r=>server.close(r));
    const rel=relative(resolve(tmpdir()),resolve(profile));
    if(rel.startsWith('shturman-v52-smoke-')&&!rel.includes(sep)) await rm(profile,{recursive:true,force:true,maxRetries:3}).catch(()=>{});
}
