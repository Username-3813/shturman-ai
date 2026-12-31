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
import {createTripMap} from '/js/views/trip-map.js';
import {openLogistics,openDailyPlanning,openBookings,renderPublicAgenda} from '/js/views/trip-travel.js';
import {renderWeatherScenario} from '/js/views/weather-scenario.js';
location.hash='#/trips/7';
const app=document.querySelector('#app'),out=document.querySelector('#result');
app.innerHTML='<div id="gen"></div><div id="map"></div><div id="agenda"></div><div id="weather"></div><div id="toasts"></div>';
const el={gen:app.querySelector('#gen'),map:app.querySelector('#map'),agenda:app.querySelector('#agenda'),weather:app.querySelector('#weather')};
const point=(id,lat,lng,transport=null)=>({id,name:'Посещение '+id,latitude:lat,longitude:lng,orderIndex:id-20,startTime:'10:00',endTime:'11:00',transportFromPrevious:transport,costEstimate:null});
const days=[{id:5,date:'2027-01-01',dayNumber:1,points:[point(21,55,37),point(22,null,null),point(23,55.01,37.01,{mode:'WALK'}),point(24,55.02,37.02,{mode:'BUS'})]}];
const ctx={id:'7',owner:true,editable:true,trip:{version:2,startDate:'2027-01-01',endDate:'2027-01-03',childrenCount:1,peopleCount:2},el,itinerary:{days},generation:{canStart:true,checked:true,active:false,latest:null}};
let calls=[], draws=[],logistics=null,daily=null,bookings=[],preview=null;
const defaults={children:[{age:null}],meals:[{kind:'BREAKFAST',mode:'BREAK',windowStart:'08:00:00',windowEnd:'10:00:00',durationMinutes:30,averagePerPerson:null,preferences:null}]};
ctx.renderAll=()=>{renderWeatherScenario(ctx);renderPublicAgenda(ctx);};
ctx.refresh=async()=>ctx.renderAll();
window.mapgl={Map:class{constructor(el,o){draws.push(['map',o]);}on(){}destroy(){draws.push(['destroy']);}},
    Marker:class{constructor(m,o){draws.push(['marker',o]);}on(){}destroy(){}},Polyline:class{constructor(m,o){draws.push(['line',o]);}destroy(){}}};
window.fetch=async(path,opt={})=>{
    const body=opt.body?JSON.parse(opt.body):null;calls.push({path,method:opt.method,body,headers:opt.headers});
    let result={};let status=200;
    if(path==='/api/v1/config'&&opt.method==='GET')result={mapApiKey:'fixture-only'};
    else if(path.endsWith('/daily-planning/agenda')&&opt.method==='GET')result=daily?[{date:'2027-01-01',dayId:5,blocks:[{kind:'MEAL_BREAK',meal:'BREAKFAST',start:'08:30',end:'09:00'}]}]:[];
    else if(path.endsWith('/logistics')&&opt.method==='GET')result={routeVersion:ctx.trip.version,logistics,arrivalTime:logistics?'09:00':null,departureTime:null,days:[]};
    else if(path.endsWith('/logistics')&&opt.method==='PUT'){
        if(body.expectedRouteVersion!==2||body.arrivalTime!=='09:00'||body.logistics.arrival.position.latitude!==55||body.logistics.arrival.position.longitude!==37)throw Error('wrong logistics body');
        logistics=body.logistics;ctx.trip.version++;result={routeVersion:3,logistics};
    }else if(path.endsWith('/daily-planning')&&opt.method==='GET')result={routeVersion:ctx.trip.version,settings:daily,defaults,days:[]};
    else if(path.endsWith('/daily-planning')&&opt.method==='PUT'){
        if(body.expectedRouteVersion!==3||body.settings.children[0].age!==0||body.settings.meals[0].mode!=='BREAK')throw Error('wrong daily settings');
        daily=body.settings;ctx.trip.version++;result={routeVersion:4};
    }else if(path.endsWith('/bookings')&&opt.method==='GET')result={routeVersion:ctx.trip.version,points:bookings,logistics:[]};
    else if(path.endsWith('/bookings/points/21/VISIT')&&opt.method==='PUT'){
        if(body.expectedRouteVersion!==4||body.booking.status!=='PURCHASED'||body.booking.quantity!==2)throw Error('wrong booking');
        bookings=[{pointId:21,article:'VISIT',booking:body.booking}];ctx.trip.version++;result={routeVersion:5};
    }else if(path.endsWith('/weather-monitor')&&opt.method==='GET')result={monitoringEnabled:true,state:'WATCH',notification:null};
    else if(path.endsWith('/weather-rebuild/preview')&&opt.method==='GET'){if(!preview){status=404;result={message:'Нет предложения'};}else result=preview;}
    else if(path.endsWith('/weather-rebuild/preview')&&opt.method==='POST'){
        if(body.expectedRouteVersion!==5||!opt.headers['Idempotency-Key'])throw Error('wrong preview');
        preview={previewId:'fixture-preview',routeVersion:5,forecastAvailable:true,expiresAt:new Date(Date.now()+3600000).toISOString(),risks:[{date:'2027-01-01',name:'Парк',reasons:['Дождь']}],alternatives:[{previousName:'Парк',name:'Музей',start:'10:00',end:'11:00'}],warnings:[]};result=preview;
    }else if(path.endsWith('/weather-rebuild/fixture-preview/confirm')&&opt.method==='POST'){
        if(body.expectedRouteVersion!==5||!opt.headers['Idempotency-Key'])throw Error('wrong confirmation');
        ctx.generation.latest={jobId:42,status:'SUCCEEDED'};preview=null;result=ctx.generation.latest;
    }else throw Error('Unexpected mocked call: '+path);
    return new Response(JSON.stringify(result),{status,headers:{'Content-Type':'application/json'}});
};
const check=(condition,text)=>{if(!condition)throw Error(text)};
const tick=async()=>{for(let i=0;i<20;i++)await new Promise(r=>setTimeout(r,5));};
const modal=()=>document.querySelector('[data-body]');
const field=n=>modal().querySelector('[name="'+n+'"]');
const submit=()=>modal().querySelector('button[type="submit"]');
try{
    const map=createTripMap(el.map,ctx.trip);map.update(days);
    check(calls.length===0&&draws.length===0,'paid map loads on open');
    check(el.map.querySelectorAll('svg line').length===1,'schematic fabricated legs');
    el.map.querySelector('[data-map-act="provider"]').click();await tick();
    check(draws.filter(d=>d[0]==='map').length===1&&draws.filter(d=>d[0]==='line').length===1,'provider geometry wrong');
    check(draws.find(d=>d[0]==='map')[1].key==='fixture-only','MapGL config incorrect');
    el.map.querySelector('[data-map-act="local"]').click();
    check(el.map.querySelector('svg'),'local fallback unavailable');
    await openLogistics(ctx);
    const arrival=modal().querySelector('[data-endpoint="arrival"]');const enabled=arrival.querySelector('[name="enabled"]');enabled.checked=true;enabled.dispatchEvent(new Event('change'));
    field('arrivalTime').value='09:00';arrival.querySelector('[name="latitude"]').value='55';arrival.querySelector('[name="longitude"]').value='37';
    submit().click();await tick();check(ctx.trip.version===3,'logistics not saved');
    await openDailyPlanning(ctx);field('age').value='0';submit().click();await tick();check(ctx.trip.version===4,'daily plan not saved');
    check(el.agenda.textContent.includes('08:30'),'agenda not shown');
    await openBookings(ctx);field('status').value='PURCHASED';field('quantity').value='2';submit().click();await tick();
    check(ctx.trip.version===5,'booking not saved');
    check(calls.filter(c=>c.method==='POST').length===0,'weather charged on open');
    el.weather.querySelector('[data-weather="preview"]').click();await tick();
    check(calls.filter(c=>c.method==='POST').length===0,'preview without consent');modal().querySelector('[data-yes]').click();await tick();
    check(calls.filter(c=>c.method==='POST').length===1&&el.weather.textContent.includes('Парк → Музей'),'preview missing');
    el.weather.querySelector('[data-weather="confirm"]').click();await tick();
    check(calls.filter(c=>c.method==='POST').length===1,'confirm without consent');modal().querySelector('[data-yes]').click();await tick();
    check(calls.filter(c=>c.method==='POST').length===2&&ctx.generation.latest.jobId===42,'weather not confirmed');
    ctx.owner=false;const before=calls.length;await openLogistics(ctx);await openBookings(ctx);check(calls.length===before,'private details requested by participant');
    out.textContent='BROWSER_SMOKE_PASS';
}catch(e){out.textContent='BROWSER_SMOKE_FAIL: '+e.message+' '+JSON.stringify(calls.slice(-2));}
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
const profile=await mkdtemp(join(tmpdir(),'shturman-v53-smoke-'));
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
    if(rel.startsWith('shturman-v53-smoke-')&&!rel.includes(sep)) await rm(profile,{recursive:true,force:true,maxRetries:3}).catch(()=>{});
}
