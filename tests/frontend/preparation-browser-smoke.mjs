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
import {render} from '/js/views/preparation.js';
const app=document.querySelector('#app');
const out=document.querySelector('#result');
const id='12345678-1234-1234-1234-123456789abc';
let version=0, fields={}, requests=[];
const view=(mode='CURRENT')=>({id,version,fields,state:'OPEN',readyToConfirm:version>=2,mode,
    questions: version>=2?[]:['CITY_REQUIRED'],searchHints:[]});
window.fetch=async (path,options={})=>{
    const method=options.method;
    const body=options.body?JSON.parse(options.body):null;
    requests.push({path,method,body,headers:options.headers});
    let data;
    if(path==='/api/v1/trip-preparations'&&method==='POST') data=view();
    else if(path.endsWith('/turns')&&method==='POST'){
        if(!options.headers['Idempotency-Key']||body.expectedVersion!==version) throw Error('missing key or version');
        version++;
        if(body.message){ if(!body.allowAi) throw Error('missing consent'); data=view('MANUAL_AI_DISABLED'); }
        else {fields=body.fields; data=view('MANUAL');}
    }else if(path.endsWith('/confirm')&&method==='POST'){
        if(body.confirmed!==true||body.expectedVersion!==version) throw Error('incorrect confirmation');
        data={tripId:42};
    }else throw Error('Unexpected mocked request '+path);
    return new Response(JSON.stringify(data),{status:200,headers:{'Content-Type':'application/json'}});
};
const check=(condition,text)=>{if(!condition)throw Error(text)};
const find=a=>app.querySelector('[data-action="'+a+'"]');
const input=(el,val)=>{el.value=val;el.dispatchEvent(new Event('input',{bubbles:true}));};
const tick=async()=>{for(let i=0;i<20;i++) await new Promise(r=>setTimeout(r,5));};
try{
    await render(app);
    check(find('confirm').disabled,'confirmation offered with missing fields');
    check(find('ai').disabled,'AI enabled without consent');
    input(app.querySelector('#preparation-message'),'<b>Казань</b>');
    check(find('ai').disabled,'AI enabled before consent');
    const consent=app.querySelector('#preparation-consent');consent.checked=true;consent.dispatchEvent(new Event('change'));
    find('ai').click();await tick();
    check(app.textContent.includes('ИИ выключен'),'no manual fallback');
    check(!app.querySelector('.bg-brand-50 b'),'unescaped user HTML');
    const form=app.querySelector('#preparation-form');
    for(const [name,value] of Object.entries({city:'Казань',startDate:'2027-05-10',endDate:'2027-05-12',budget:'0',adultsCount:'2',childrenCount:'0'}))
        input(form.elements.namedItem(name),value);
    check(find('confirm').disabled,'unsaved form can be confirmed');
    find('save').click();await tick();
    check(!find('confirm').disabled,'saved manual fields not confirmable');
    check(requests.length===3,'unexpected call before explicit confirm');
    check(requests[2].body.fields.budget===0&&requests[2].body.fields.childrenCount===0,'zero changed');
    find('confirm').click();await tick();
    check(app.textContent.includes('Поездка создана'),'no success screen');
    check(app.querySelector('a[href="#/trips/42"]'),'missing link to created trip');
    check(requests.length===4&&!requests.some(r=>r.path.includes('/itinerary')),'unexpected generation');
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
const profile=await mkdtemp(join(tmpdir(),'shturman-v50-smoke-'));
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
    if(rel.startsWith('shturman-v50-smoke-')&&!rel.includes(sep)) await rm(profile,{recursive:true,force:true,maxRetries:3}).catch(()=>{});
}
