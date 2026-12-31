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
const fixture = '<!doctype html><meta charset="utf-8"><header id="header"></header><div id="app"></div><div id="toasts"></div><pre id="result">RUNNING</pre><script type="module" src="/smoke-fixture.js"></script>';
const fixtureJs = `
const app=document.querySelector('#app'),out=document.querySelector('#result');
const calls=[];
Object.defineProperty(navigator,'locks',{value:null}); // deterministic in virtual-time test
const card={id:'spb',title:'Семейные каникулы',city:'Санкт-Петербург',durationDays:5,adults:2,children:1,pace:'SLOW',defaultBudgetRub:40000,description:'Учебный сценарий'};
const templates=[card,...[['moscow','Москва',3],['kazan','Казань',3],['sochi','Сочи',7],['samara','Самара',2]].map(([id,city,durationDays])=>({...card,id,city,durationDays}))];
const initial=id=>({templateId:id,budgetRub:40000,replaced:[],removed:[],visited:[],pinned:[],rainDay:null});
const pt=(id,x,y,s)=>({id,kind:'VISIT',name:s.replaced.includes(id)?'Музей':'Парк',description:'Пример',startTime:'10:00',endTime:'11:00',mapX:x,mapY:y,indoor:s.replaced.includes(id),costRub:s.replaced.includes(id)?500:0,transferMinutes:20,transferCostRub:60,transport:'Городской транспорт',replaced:s.replaced.includes(id),removed:s.removed.includes(id),visited:s.visited.includes(id),pinned:s.pinned.includes(id),alternativeName:'Музей',alternativeCostRub:500});
const check=(condition,text)=>{if(!condition)throw Error(text);};
const makeView=(s,suggestions=[],rainPreview=null)=>{
    const t=templates.find(t=>t.id===s.templateId),points=[pt('demo-'+s.templateId+'-d1-p1',10,20,s),pt('demo-'+s.templateId+'-d1-p2',30,40,s)];
    const planned=points.filter(p=>!p.removed).reduce((a,p)=>a+p.costRub+p.transferCostRub,0);
    return {demo:true,notice:'Демонстрация, не навигация',mapMode:'SCHEMATIC',template:t,state:s,days:[{dayNumber:1,title:'Центр',weather:s.rainDay?'SIMULATED_RAIN':'SIMULATED_CLEAR',points},{dayNumber:2,title:'Музеи',weather:'SIMULATED_CLEAR',points:[pt('demo-'+s.templateId+'-d2-p1',25,20,s)]}],budget:{priceQuality:'DEMO_ESTIMATE',limitRub:s.budgetRub,plannedRub:planned,visitRub:planned-120,foodRub:0,transportRub:120,remainingRub:s.budgetRub-planned,overBudget:planned>s.budgetRub},assistantMessage:'Условный ответ',suggestions,rainPreview};
};
let disabled=false,failNext=false,delayOpen=null;
window.fetch=async(path,opt={})=>{
    const body=opt.body?JSON.parse(opt.body):null;calls.push({path,body,opt});
    let result,status=200,headers={'Content-Type':'application/json'};
    if(path==='/api/v1/auth/csrf'){result={headerName:'X-CSRF-TOKEN',token:'fixture'};}
    else if(path==='/api/v1/auth/refresh'){status=401;result={message:'guest'};}
    else {
        check(path.startsWith('/api/v1/demo/'),'unexpected endpoint: '+path);
        check(opt.credentials==='omit'&&opt.cache==='no-store'&&!opt.headers?.Authorization,'credential leak');
        if(failNext){failNext=false;status=429;headers['Retry-After']='10';result={message:'rate limited'};}
        else if(path.endsWith('/templates'))result={demo:true,enabled:!disabled,notice:'Демонстрация, не навигация',mapMode:'SCHEMATIC',templates:disabled?[]:templates};
        else if(path.includes('/templates/')){
            const id=path.split('/').pop();if(delayOpen){await delayOpen;}
            result=makeView(initial(id));
        }else if(path.endsWith('/action')){
            const {state:s,action,pointId,dayNumber,budgetRub}=body;
            if(action==='SET_BUDGET'){s.budgetRub=budgetRub;result=makeView(s);}
            else if(action==='PIN_POINT'){s.pinned.push(pointId);result=makeView(s);}
            else if(action==='REMOVE_POINT'){s.removed.push(pointId);result=makeView(s);}
            else if(action==='RESTORE_POINT'){s.removed=s.removed.filter(id=>id!==pointId);result=makeView(s);}
            else if(action==='RAIN_PREVIEW'){result=makeView(s,[{action:'RAIN_APPLY',dayNumber,label:'Подтвердить перестроение'}],{dayNumber,changes:[{beforeName:'Парк',afterName:'Музей',beforeCostRub:0,afterCostRub:500}],protectedPointIds:s.pinned,beforePlannedRub:120,afterPlannedRub:620});}
            else if(action==='RAIN_APPLY'){check(s.pinned.length===1,'pin lost');s.rainDay=dayNumber;s.replaced.push('demo-spb-d1-p2');result=makeView(s);}
            else if(action==='REPLACE_POINT'){s.replaced.push(pointId);result=makeView(s);}
            else if(action==='RESET')result=makeView(initial(s.templateId));
            else throw Error('unexpected action '+action);
        }else if(path.endsWith('/chat')){
            if(body.state===null){check(body.message.includes('Санкт-Петербург'),'wrong initial chat');result={demo:true,message:'Готов учебный маршрут',view:makeView(initial('spb'))};}
            else {check(body.state.templateId==='spb','wrong state');result={demo:true,message:'Подтверди лимит',view:makeView(body.state,[{action:'SET_BUDGET',budgetRub:10000,label:'Установить 10000'}])};}
        }else throw Error('unexpected call: '+path);
    }
    return new Response(JSON.stringify(result),{status,headers});
};
const tick=async()=>{for(let i=0;i<20;i++)await new Promise(r=>setTimeout(r,5));};
const click=selector=>{const el=app.querySelector(selector);check(el,'missing '+selector);el.click();};
try{
    await import('/js/app.js');await tick();
    check(app.querySelectorAll('[data-demo-template]').length===5,'five cards missing');
    check(calls.length===1&&calls[0].path.endsWith('/templates'),'direct demo attempted authentication');
    click('[data-demo-prompt="Создай маршрут по Санкт-Петербургу"]');await tick();
    check(calls.at(-1).body.state===null&&app.textContent.includes('Готов учебный маршрут'),'chat creation missing');
    check(app.querySelector('svg')&&app.textContent.includes('Семейные каникулы'),'route not shown');
    click('[data-demo-day="2"]');check(app.querySelector('[data-demo-point="demo-spb-d2-p1"]'),'day 2 missing');
    click('[data-demo-day="1"]');
    const first='[data-demo-point="demo-spb-d1-p1"]',second='[data-demo-point="demo-spb-d1-p2"]';
    click(first+' [data-demo-action="PIN_POINT"]');await tick();
    check(app.querySelector(first+' [data-demo-action="REMOVE_POINT"]').disabled,'protected point not disabled');
    click(second+' [data-demo-action="REMOVE_POINT"]');await tick();
    check(app.querySelector('svg line')===null,'removed point connected');
    click(second+' [data-demo-action="RESTORE_POINT"]');await tick();
    check(app.querySelector('svg line'),'restored point not connected');
    const budget=app.querySelector('[name="budget"]');budget.value='0';app.querySelector('[data-demo-budget] button').click();await tick();
    check(app.textContent.includes('бюджет превышен'),'overbudget not shown');
    click('[data-demo-action="RAIN_PREVIEW"]');await tick();
    check(app.textContent.includes('Предложение')&&calls.at(-1).body.action==='RAIN_PREVIEW','rain preview missing');
    click('[data-demo-suggestion="0"]');await tick();
    check(calls.at(-1).body.action==='RAIN_APPLY'&&app.textContent.includes('Условный дождь'),'rain apply not confirmed');
    click('[data-demo-prompt="Бюджет 10000"]');await tick();
    check(app.textContent.includes('Подтверди лимит')&&app.querySelector('[name="budget"]').value==='0','chat immediately changed budget');
    click('[data-demo-suggestion="0"]');await tick();check(app.querySelector('[name="budget"]').value==='10000','suggestion not applied');
    failNext=true;click('[data-demo-action="RESET"]');await tick();
    check(app.querySelector('[role="alert"]').textContent.includes('10 с')&&app.querySelector('[name="budget"]').value==='10000','rate limit should preserve state');
    click('[data-demo-action="RESET"]');await tick();
    check(app.querySelector('[name="budget"]').value==='40000'&&!app.querySelector('[data-demo-history]').textContent,'reset leaked state/chat');
    click('[data-demo-template="moscow"]');await tick();
    check(app.querySelector('[data-demo-point="demo-moscow-d1-p1"]'),'switch failed');
    check(!Object.keys(localStorage).some(k=>k.includes('demo'))&&!Object.keys(sessionStorage).some(k=>k.includes('demo')),'demo stored');
    let unlock;delayOpen=new Promise(r=>unlock=r);
    click('[data-demo-template="spb"]');await tick();
    location.hash='#/';await tick();unlock();delayOpen=null;await tick();
    check(!app.querySelector('[data-demo-point]'),'late response overwrote home');
    disabled=true;location.hash='#/demo';await tick();
    check(app.textContent.includes('отключён')&&!app.querySelector('[data-demo-template]'),'disabled demo rendered cards');
    check(calls.filter(c=>!c.path.startsWith('/api/v1/demo/')).every(c=>['/api/v1/auth/csrf','/api/v1/auth/refresh'].includes(c.path)),'non-demo traffic');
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
const profile=await mkdtemp(join(tmpdir(),'shturman-v54-smoke-'));
try{
    const child=spawn(browser,['--headless=new','--disable-gpu','--disable-background-networking','--no-first-run',
        '--no-default-browser-check','--disable-extensions','--user-data-dir='+profile,'--virtual-time-budget=8000',
        '--dump-dom','http://127.0.0.1:'+server.address().port+'/#/demo'],{windowsHide:true,stdio:['ignore','pipe','pipe']});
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
    if(rel.startsWith('shturman-v54-smoke-')&&!rel.includes(sep)) await rm(profile,{recursive:true,force:true,maxRetries:3}).catch(()=>{});
}
