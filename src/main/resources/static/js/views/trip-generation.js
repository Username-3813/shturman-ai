import {get,post} from '../api.js';
import {CLS,esc,modal,confirmDialog,setBusy,showFormError,sleep} from '../ui.js';
import {idempotencyKey} from './idempotency.js';
import {GenerationSession,TERMINAL,protectedPoint,generationRequest,rebuildRequest,hoursRequest,hoursLabel} from './generation-session.js';

const PACES={SLOW:'Спокойный',MODERATE:'Умеренный',INTENSE:'Насыщенный',INDIVIDUAL:'Индивидуальный'};
const attached=ctx=>ctx.el?.gen?.isConnected && location.hash==='#/trips/'+ctx.id;
const btn=(action,label,primary=false)=>'<button type="button" data-act="'+action+'" class="'+CLS.btn+' '+(primary?CLS.primary:CLS.ghost)+'">'+esc(label)+'</button>';
const note=text=>text?'<p role="alert" class="mb-3 rounded-xl bg-amber-50 p-3 text-sm text-amber-900">'+esc(text)+'</p>':'';
const errorText=e=>(e.message||'Не удалось выполнить запрос')+(e.retryAfter?' · ожидание '+e.retryAfter+' сек.':'');
const card=(text,actions)=>'<div class="'+CLS.card+' p-5"><p class="text-sm text-slate-700">'+text+'</p><div class="mt-3 flex flex-wrap gap-2">'+actions+'</div></div>';

export async function loadGeneration(ctx){
    if(!ctx.owner)return;
    let storage;try{storage=sessionStorage;}catch(_){}
    ctx.generation ||= new GenerationSession({tripId:ctx.id,get,post,key:idempotencyKey,storage});
    try{await ctx.generation.sync();}catch(e){ctx.generationError=errorText(e);}
}
function jobBanner(ctx,job){
    if(!job||!TERMINAL.has(job.status)||ctx.dismissedJob===job.jobId)return '';
    const title={SUCCEEDED:'Маршрут готов',PARTIAL:'Маршрут построен частично',FAILED:'Не удалось составить маршрут',DEAD:'Задача остановлена без автоматического повтора'}[job.status];
    const warnings=[...new Set([...(job.warnings||[]),...(job.errorMessage?[job.errorMessage]:[])])];
    const color=job.status==='SUCCEEDED'?'bg-emerald-50 text-emerald-800':job.status==='PARTIAL'?'bg-amber-50 text-amber-800':'bg-rose-50 text-rose-800';
    return '<div class="mb-3 rounded-xl p-4 '+color+'"><div class="flex items-center justify-between font-semibold">'+esc(title)+btn('dismiss-job','Скрыть')+'</div>'+
        (warnings.length?'<ul class="mt-2 list-disc pl-5 text-sm">'+warnings.map(w=>'<li>'+esc(w)+'</li>').join('')+'</ul>':'')+
        (job.status==='PARTIAL'?'<p class="mt-2 text-sm">Проверь сохранённые дни и предупреждения. Не все даты удалось безопасно заполнить.</p>':'')+'</div>';
}
export function renderGeneration(ctx){
    if(!ctx.el?.gen)return;
    const s=ctx.generation;
    if(!ctx.owner||!s){ctx.el.gen.innerHTML='';return;}
    const alert=note(ctx.generationError), banner=jobBanner(ctx,s.latest);
    if(s.active){
        const job=s.latest, mode=job.selectionMode==='SERVER_RULES'?'Сервер планирует по правилам':job.selectionMode==='AI'?'ИИ выбирает, сервер планирует':'Фоновая генерация';
        ctx.el.gen.innerHTML=alert+card('<strong>'+esc(job.status==='PENDING'?'Задача в очереди':'Маршрут составляется')+'</strong><br>'+esc(mode)+
            (job.attemptCount>0?' · попытка '+esc(job.attemptCount):'')+(job.nextAttemptAt?' · ожидается безопасный повтор':'')+
            '<br>Можно закрыть страницу: статус восстановится при открытии.',ctx.polling?'':btn('check-job','Проверить состояние'));
        return;
    }
    if(!s.checked||s.pending||s.busy){
        ctx.el.gen.innerHTML=alert+banner+card(s.pending?'Исход предыдущего запуска неизвестен. Сначала проверь задачу; повтор использует тот же ключ.':'Сначала проверим текущее состояние генерации.',
            btn('check-job','Проверить состояние')+(s.canRetry?btn('retry-job','Повторить тот же запрос'):'')+
            (s.pending&&s.checked&&!s.busy?btn('abandon-job','Завершить ожидание'):''));
        return;
    }
    if(!ctx.editable){ctx.el.gen.innerHTML=alert+banner;return;}
    const days=ctx.itinerary.days, protectedRoute=days.some(d=>d.points.some(protectedPoint));
    ctx.el.gen.innerHTML=alert+banner+card(protectedRoute?'Есть защищённые посещения. Выбери дни для частичного перестроения.':
        days.length?'Перед новым запуском проверь параметры поездки.':'Сервер построит дни, расписание и бюджет после подтверждения.',
        (!protectedRoute?btn('generate',days.length?'Составить заново':'Составить маршрут',true):'')+
        (days.some(d=>!d.restDay)?btn('rebuild','Перестроить выбранные дни'):''));
}
export async function resumeGeneration(ctx){
    if(ctx.polling||!ctx.generation?.active||!attached(ctx))return;
    ctx.polling=true;const started=Date.now();renderGeneration(ctx);
    try{
        while(attached(ctx)&&ctx.generation.active){
            const job=await ctx.generation.checkJob(ctx.generation.latest.jobId);
            if(!attached(ctx))return;
            if(TERMINAL.has(job?.status)){await ctx.refresh();return;}
            renderGeneration(ctx);
            if(Date.now()-started>180000){ctx.generationError='Опрос приостановлен. Задача продолжает выполняться; проверь состояние позже.';return;}
            await sleep(2000);
        }
    }catch(error){if(attached(ctx))ctx.generationError=errorText(error)+'. Повторный запуск не выполнен.';}
    finally{ctx.polling=false;if(attached(ctx))renderGeneration(ctx);}
}
async function check(ctx){
    if(!attached(ctx)||ctx.generation.busy||ctx.polling)return;
    ctx.generationError='';
    try{await ctx.refresh();if(ctx.generation.active)resumeGeneration(ctx);}
    catch(e){ctx.generationError=errorText(e);renderGeneration(ctx);}
}
async function send(ctx,operation,body,m,button){
    if(!attached(ctx)||!ctx.generation.canStart||ctx.hoursBusy||ctx.editBusy)return;
    setBusy(button,true,'Запускаем...');
    ctx.generationError='';
    try{
        const result=await ctx.generation.start(operation,body);
        if(!result)return;
        m.close();
        if(!attached(ctx))return;
        renderGeneration(ctx);await ctx.refresh();if(ctx.generation.active)resumeGeneration(ctx);
    }catch(e){
        m.close();
        if(!attached(ctx))return;
        ctx.generationError=errorText(e);
        // Only local reads; don't replay the POST after an uncertain result.
        try{await ctx.refresh();if(ctx.generation.active)resumeGeneration(ctx);}catch(_){renderGeneration(ctx);}
    }finally{setBusy(button,false);}
}
const formError='<p data-form-error class="hidden rounded-xl bg-rose-50 p-3 text-sm text-rose-700"></p>';
const submit=label=>'<button type="submit" class="'+CLS.btn+' '+CLS.primary+'">'+esc(label)+'</button>';
function generationModal(ctx){
    const t=ctx.trip, days=ctx.itinerary.days, version=t.version;
    if(days.some(d=>d.points.some(protectedPoint)))return;
    let settings={};try{settings=JSON.parse(t.paceSettings||'{}')||{};}catch(_){}
    const pace=Object.hasOwn(PACES,t.pace)?t.pace:'MODERATE';
    const input=(name,label,min,max,value)=>'<label>'+label+'<input name="'+name+'" type="number" min="'+min+'" max="'+max+'" step="1" class="'+CLS.input+'" value="'+esc(value)+'"></label>';
    const m=modal({title:days.length?'Составить маршрут заново':'Составить маршрут',body:'<form class="space-y-4">'+
        (days.length?'<p class="rounded-xl bg-amber-50 p-3 text-sm">Полная генерация заменит незащищённые дни. Сервер проверит актуальную версию.</p>':'')+
        '<p class="text-sm text-slate-600">Взрослых: '+esc(t.adultsCount)+' · детей: '+esc(t.childrenCount)+' · пешком до '+esc(t.maxDailyWalkingKm)+' км/день. Используются сохранённые параметры и логистика.</p>'+
        '<label>Темп<select name="pace" class="'+CLS.input+'">'+Object.entries(PACES).map(([v,label])=>'<option value="'+esc(v)+'"'+(v===pace?' selected':'')+'>'+esc(label)+'</option>').join('')+'</select></label>'+
        '<fieldset data-individual class="grid gap-3 sm:grid-cols-3">'+
        input('maxPointsPerDay','Мест/день',1,14,settings.maxPointsPerDay??6)+input('bufferMinutes','Пауза, мин',0,60,settings.bufferMinutes??10)+input('maxTransferMinutes','Макс. переезд, мин',5,120,settings.maxTransferMinutes??45)+'</fieldset>'+
        '<p class="text-sm text-slate-600">Запуск использует квоту генерации. Результат может быть частичным.</p>'+formError+submit('Подтвердить запуск')+'</form>'});
    const form=m.root.querySelector('form'), value=k=>form.elements.namedItem(k).value;
    const sync=()=>{const f=form.querySelector('[data-individual]');f.disabled=value('pace')!=='INDIVIDUAL';f.classList.toggle('hidden',f.disabled);};
    form.elements.namedItem('pace').addEventListener('change',sync);sync();
    form.addEventListener('submit',async e=>{
        e.preventDefault();if(!form.reportValidity()||!attached(ctx))return;
        if(version!==ctx.trip.version){showFormError(form,'Маршрут изменился. Открой форму заново.');return;}
        try{const body=generationRequest(t,days,value('pace'),{maxPointsPerDay:Number(value('maxPointsPerDay')),bufferMinutes:Number(value('bufferMinutes')),maxTransferMinutes:Number(value('maxTransferMinutes'))});
            await send(ctx,'generate',body,m,form.querySelector('button[type="submit"]'));}
        catch(error){showFormError(form,error.message);}
    });
}
function rebuildModal(ctx){
    const t=ctx.trip,days=ctx.itinerary.days,version=t.version;
    const m=modal({title:'Частичное перестроение',body:'<form class="space-y-3"><p class="text-sm">Выбери дни. Сервер проверит защищённые точки и актуальную версию; используется отдельная квота.</p>'+
        days.filter(d=>!d.restDay).map(d=>'<label class="flex gap-2"><input type="checkbox" name="day" value="'+esc(d.id)+'">День '+esc(d.dayNumber)+' · '+esc(d.date)+' · '+esc(d.title||'')+'</label>').join('')+formError+submit('Подтвердить перестроение')+'</form>'});
    const form=m.root.querySelector('form');
    form.addEventListener('submit',async e=>{
        e.preventDefault();if(!attached(ctx))return;
        if(version!==ctx.trip.version){showFormError(form,'Маршрут изменился. Открой форму заново.');return;}
        try{const body=rebuildRequest(t,days,[...form.querySelectorAll('input:checked')].map(el=>Number(el.value)));
            await send(ctx,'rebuild',body,m,form.querySelector('button[type="submit"]'));}
        catch(error){showFormError(form,error.message);}
    });
}
export async function handleGenerationAction(ctx,action,button){
    const s=ctx.generation;
    if(!s||ctx.hoursBusy||ctx.editBusy||!attached(ctx))return;
    if(action==='generate'&&s.canStart)generationModal(ctx);
    else if(action==='rebuild'&&s.canStart)rebuildModal(ctx);
    else if(action==='dismiss-job'){ctx.dismissedJob=s.latest?.jobId;renderGeneration(ctx);}
    else if(action==='check-job')await check(ctx);
    else if(action==='retry-job'&&s.canRetry){
        setBusy(button,true);ctx.generationError='';
        try{await s.retry();await ctx.refresh();if(s.active)resumeGeneration(ctx);}
        catch(e){ctx.generationError=errorText(e);try{await ctx.refresh();if(s.active)resumeGeneration(ctx);}catch(_){renderGeneration(ctx);}}
        finally{setBusy(button,false);}
    }else if(action==='abandon-job'&&s.checked&&!s.active){
        if(await confirmDialog('Исход предыдущего запуска может быть неизвестен. Больше не повторять этот ключ? Новый запуск требует отдельного подтверждения.',{confirmText:'Завершить ожидание'})){
            await s.sync().catch(()=>{});
            if(s.checked&&!s.active)s.abandon();
            try{await ctx.refresh();}catch(e){ctx.generationError=errorText(e);renderGeneration(ctx);}
            if(s.active)resumeGeneration(ctx);
        }
    }
}

export function openHoursModal(ctx){
    const s=ctx.generation, proposal=ctx.openingHours;
    if(!ctx.owner||!ctx.editable||ctx.hoursBusy||ctx.editBusy||!s?.canStart||!proposal?.points?.length)return;
    const max=Math.min(6,proposal.maxPoints);
    const m=modal({title:'Уточнить часы работы',body:'<form class="space-y-3"><p class="text-sm">Выбери 1–'+max+' посещений. Запросы 2ГИС будут выполнены только после подтверждения; брони, цены и время посещения не изменятся.</p>'+
        proposal.points.map(p=>'<label class="flex gap-2 rounded-xl border p-2"><input type="checkbox" name="point" value="'+esc(p.pointId)+'"><span>'+esc(p.name)+' · '+esc(p.date)+'<br><span class="text-xs">'+esc(hoursLabel(p.status))+(p.checkedAt?' · '+esc(p.checkedAt.slice(0,10)):'')+'</span></span></label>').join('')+formError+submit('Подтвердить проверку')+'</form>'});
    const form=m.root.querySelector('form');
    form.addEventListener('submit',async e=>{
        e.preventDefault();
        if(ctx.hoursBusy||ctx.editBusy||!s.canStart||!attached(ctx))return;
        if(proposal.routeVersion!==ctx.trip.version){showFormError(form,'Маршрут изменился. Открой новый список.');return;}
        let body;
        try{body=hoursRequest(proposal,[...form.querySelectorAll('input:checked')].map(el=>Number(el.value)));}
        catch(error){showFormError(form,error.message);return;}
        ctx.hoursBusy=true;
        const button=form.querySelector('button[type="submit"]');setBusy(button,true,'Проверяем...');
        try{
            const r=await post('/api/v1/trips/'+ctx.id+'/opening-hours/refresh',body,{retry:false});
            m.close();if(!attached(ctx))return;
            ctx.hoursResult=r.points.map(p=>({name:proposal.points.find(i=>i.pointId===p.pointId)?.name||'Посещение',status:hoursLabel(p.status),checkedAt:p.checkedAt}));
            await ctx.refresh();
        }catch(error){
            m.close();if(!attached(ctx))return;
            ctx.hoursResult=[{name:'Проверка',status:errorText(error)+'. Автоматического повтора не было.'}];
            ctx.openingHours=null;
            try{await ctx.refresh();}catch(_){}
        }finally{ctx.hoursBusy=false;setBusy(button,false);if(attached(ctx))ctx.renderAll();}
    });
}
