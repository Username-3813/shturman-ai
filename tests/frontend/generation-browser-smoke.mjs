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
import {loadGeneration,renderGeneration,handleGenerationAction,resumeGeneration,openHoursModal} from '/js/views/trip-generation.js';
import {renderItinerary} from '/js/views/trip-itinerary.js';
location.hash='#/trips/7';
const app=document.querySelector('#app'),out=document.querySelector('#result');
app.innerHTML='<div id="gen"></div><div id="days"></div><div id="hours"></div>';
const el={gen:app.querySelector('#gen'),days:app.querySelector('#days')};
let latest={jobId:3,tripId:7,status:'PENDING',selectionMode:'AI',warnings:[]},calls=[];
const points=[{id:21,name:'<b>Музей</b>',type:'ATTRACTION',source:'AI',dgisId:'fixture',catalogVerifiedAt:'2026-12-31T00:00:00Z',openingHoursStatus:'DATA_STALE',costEstimate:0,visitPrice:{unit:'PER_PERSON',quality:'APPROXIMATE',source:'ESTIMATE'},visitBooked:true,startTime:'10:00',endTime:'12:00'}];
const ctx={id:'7',owner:true,editable:true,trip:{version:2,pace:'SLOW',childrenCount:1,adultsCount:2,maxDailyWalkingKm:5},el,
    itinerary:{days:[{id:5,date:'2027-01-01',dayNumber:1,points},{id:6,date:'2027-01-02',dayNumber:2,restDay:true,points:[]}],warnings:[]},
    openingHours:{routeVersion:2,maxPoints:6,points:[{pointId:21,name:'Музей',date:'2027-01-01',status:'DATA_STALE'}]}};
ctx.renderAll=()=>{renderGeneration(ctx);renderItinerary(el.days,ctx);};
ctx.refresh=async()=>{await loadGeneration(ctx);ctx.editable=ctx.generation.canStart;ctx.renderAll();};
window.fetch=async(path,opt={})=>{
    const body=opt.body?JSON.parse(opt.body):null;calls.push({path,method:opt.method,body,headers:opt.headers});
    let result;
    if(path.endsWith('/jobs/latest')&&opt.method==='GET')result=latest;
    else if(path==='/api/v1/itinerary/jobs/3'&&opt.method==='GET'){latest={...latest,status:'PARTIAL',warnings:['Один день не заполнен']};result=latest;}
    else if(path.endsWith('/itinerary/rebuild')&&opt.method==='POST'){
        if(!opt.headers['Idempotency-Key']||body.expectedRouteVersion!==2||body.dayIds.join()!=='5')throw Error('wrong rebuild body');
        latest={jobId:4,tripId:7,status:'PENDING',warnings:[]};result=latest;
    }else if(path==='/api/v1/itinerary/jobs/4'&&opt.method==='GET'){latest={...latest,status:'DEAD',errorMessage:'Задача остановлена'};result=latest;}
    else if(path.endsWith('/opening-hours/refresh')&&opt.method==='POST'){
        if(body.confirm!==true||body.expectedRouteVersion!==2||body.pointIds.join()!=='21')throw Error('wrong refresh body');
        result={routeVersion:3,points:[{pointId:21,status:'WORKING_HOURS_MISMATCH',checkedAt:'2026-12-31T00:00:00Z'}]};
    }else throw Error('Unexpected mocked call: '+path);
    return new Response(JSON.stringify(result),{status:200,headers:{'Content-Type':'application/json'}});
};
const find=a=>el.gen.querySelector('[data-act="'+a+'"]');
const submit=()=>document.querySelector('[data-body] button[type="submit"]');
const tick=async()=>{for(let i=0;i<20;i++) await new Promise(r=>setTimeout(r,5));};
const check=(condition,text)=>{if(!condition)throw Error(text)};
el.gen.addEventListener('click',e=>{const b=e.target.closest('[data-act]');if(b)handleGenerationAction(ctx,b.dataset.act,b);});
try{
    await ctx.refresh();
    check(calls.every(c=>c.method==='GET'),'opening generated or spent credits');
    check(!find('generate')&&el.gen.textContent.includes('в очереди'),'missing active state');
    await resumeGeneration(ctx);
    check(el.gen.textContent.includes('частично')&&el.gen.textContent.includes('Один день не заполнен'),'missing partial warning');
    check(el.days.textContent.includes('День отдыха')&&el.days.textContent.includes('Бронь посещения')&&el.days.textContent.includes('Детский тариф неизвестен'),'missing route flags');
    check(!el.days.querySelector('b'),'unescaped location name');
    check(!find('generate')&&find('rebuild'),'protected visit allowed full generation');
    find('rebuild').click();
    check(document.querySelectorAll('[data-body] input[type="checkbox"]').length===1,'rest day selectable');
    check(calls.filter(c=>c.method==='POST').length===0,'rebuild without confirmation');
    document.querySelector('[data-body] input').checked=true;submit().click();await tick();
    check(el.gen.textContent.includes('остановлена'),'missing DEAD status');
    check(calls.filter(c=>c.method==='POST').length===1,'unexpected generation repetition');
    openHoursModal(ctx);
    check(calls.filter(c=>c.method==='POST').length===1,'hours charged before confirmation');
    submit().click();await tick();
    check(document.querySelector('[data-body] [data-form-error]').textContent.includes('Выбери'),'empty selection accepted');
    document.querySelector('[data-body] input').checked=true;submit().click();await tick();
    check(ctx.hoursResult?.[0]?.status.includes('не совпадают'),'hours outcome not shown');
    check(calls.filter(c=>c.method==='POST').length===2,'additional provider request');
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
const profile=await mkdtemp(join(tmpdir(),'shturman-v51-smoke-'));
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
    if(rel.startsWith('shturman-v51-smoke-')&&!rel.includes(sep)) await rm(profile,{recursive:true,force:true,maxRetries:3}).catch(()=>{});
}
