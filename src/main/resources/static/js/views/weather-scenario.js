import {get,post} from '../api.js';
import {CLS,esc,confirmDialog,setBusy,toast} from '../ui.js';
import {editingAvailable} from './places.js';
import {idempotencyKey} from './idempotency.js';
import {weatherConfirmable} from './travel-planning.js';
import {resumeGeneration} from './trip-generation.js';

const base=ctx=>'/api/v1/trips/'+ctx.id;
const marker=ctx=>'shturman.weather-pending.'+ctx.id;
const active=ctx=>ctx.el?.weather?.isConnected;
const button=(action,label)=>'<button type="button" class="'+CLS.btn+' '+CLS.ghost+' px-3 py-1 text-sm" data-weather="'+action+'">'+esc(label)+'</button>';
const time=s=>s?s.slice(0,5):'';
const when=s=>s?new Date(s).toLocaleString('ru-RU'):'не проверено';
const uncertain=e=>e.status===0||e.status>=500||!Number.isInteger(e.status)||['IDEMPOTENCY_IN_PROGRESS','IDEMPOTENCY_CONFLICT'].includes(e.code);
function state(ctx){
    if(ctx.weatherScenario)return ctx.weatherScenario;
    const s={preview:null,monitor:null,pending:null,busy:false,error:'',token:0};
    try{const p=JSON.parse(sessionStorage.getItem(marker(ctx))||'null');if(p?.key&&['preview','confirm'].includes(p.operation)&&Number.isSafeInteger(p.version))s.pending=p;}catch(_){}
    ctx.weatherScenario=s;return s;
}
function remember(ctx,p){state(ctx).pending=p;try{sessionStorage.setItem(marker(ctx),JSON.stringify(p));}catch(_){}}
function clear(ctx){state(ctx).pending=null;try{sessionStorage.removeItem(marker(ctx));}catch(_){}}
function reconcile(ctx){
    const s=state(ctx),p=s.pending;
    if(!p)return;
    if(p.operation==='preview'&&s.preview?.previewId&&s.preview.routeVersion===p.version&&s.preview.previewId!==p.baselinePreviewId)clear(ctx);
    if(p.operation==='confirm'&&ctx.generation?.checked&&ctx.generation.latest?.jobId!=null&&ctx.generation.latest.jobId!==p.baselineJobId)clear(ctx);
}
function riskRows(risks){
    return (risks||[]).map(r=>'<li class="rounded-xl border p-2 text-sm"><strong>'+esc(r.date)+' · '+esc(r.name)+'</strong><p>'+esc((r.reasons||[]).join('; '))+'</p>'+
        (r.protectedPoint?'<p>Защищённое посещение — не заменяется автоматически.</p>':'')+(r.incompleteForecast?'<p>Прогноз неполный.</p>':'')+'</li>').join('');
}
function draw(ctx){
    if(!active(ctx))return;
    const s=state(ctx),p=s.preview,m=s.monitor,n=m?.notification;
    const allowed=ctx.owner&&editingAvailable(ctx)&&!s.busy;
    const retry=allowed&&s.pending&&s.pending.version===ctx.trip.version&&Date.now()-s.pending.createdAt<86400000&&Date.now()>=s.pending.createdAt;
    const message=s.error?'<p class="rounded-xl bg-amber-50 p-3 text-sm" role="alert">'+esc(s.error)+'</p>':'';
    ctx.el.weather.innerHTML='<section class="'+CLS.card+' p-4 space-y-3"><h2 class="font-bold">Погодные риски</h2>'+message+
        (m?'<p class="text-sm">Мониторинг: '+(m.monitoringEnabled?'включён':'выключен')+' · '+esc(m.state||'')+'<br>Последняя проверка: '+esc(when(m.lastCheckedAt))+'</p>':'<p class="text-sm text-slate-500">Данные мониторинга недоступны; маршрут остаётся доступен.</p>')+
        (n?'<div class="rounded-lg bg-amber-50 p-3"><strong>Уведомление о рисках</strong>'+(n.stale?'<p>Данные устарели, не используй их как актуальные.</p>':'')+
            '<ul class="mt-2 space-y-2">'+riskRows(n.risks)+'</ul>'+(!n.readAt?button('read','Отметить прочитанным'):'')+'</div>':'')+
        (ctx.owner?'<div class="border-t pt-3"><h3 class="font-semibold">Предложение перестроения</h3>'+
            (p?'<p class="text-sm">Версия '+esc(p.routeVersion)+' · до '+esc(when(p.expiresAt))+'</p>'+
                (!p.forecastAvailable?'<p class="text-sm">Прогноз недоступен. Маршрут не изменён.</p>':'')+
                '<ul class="mt-2 space-y-2">'+riskRows(p.risks)+'</ul>'+
                (p.alternatives?.length?'<p class="mt-2 font-semibold text-sm">Предложенные замены</p><ul class="text-sm">'+p.alternatives.map(a=>'<li>'+esc(a.previousName)+' → '+esc(a.name)+' · '+esc(time(a.start))+'–'+esc(time(a.end))+'</li>').join('')+'</ul>':'<p class="text-sm">Нет допустимых замен.</p>')+
                (p.warnings||[]).map(w=>'<p class="text-xs">'+esc(w)+'</p>').join(''):'<p class="text-sm">Пока нет сохранённого предложения. Проверка не выполняется при открытии страницы.</p>')+
            (s.pending?'<p class="rounded-xl bg-amber-50 p-3 text-sm">Исход предыдущего запроса не подтверждён. Сначала перечитай состояние. Новый ключ не создаётся автоматически.</p>'+
                (retry?button('retry','Повторить прежний запрос'):'')+(allowed?button('abandon','Завершить ожидание'):''):
                (allowed?button('preview','Запросить новое предложение')+(weatherConfirmable(p,ctx.trip.version)?button('confirm','Подтвердить предложенные замены'):''):''))+'</div>':'')+
        button('read-state','Перечитать состояние')+'</section>';
    ctx.el.weather.onclick=e=>{const el=e.target.closest('[data-weather]');if(el)void act(ctx,el.dataset.weather,el);};
}
async function readState(ctx){
    const s=state(ctx),token=++s.token;
    let monitor=null,preview=null;
    try{monitor=await get(base(ctx)+'/weather-monitor');}catch(_){}
    if(ctx.owner){try{preview=await get(base(ctx)+'/weather-rebuild/preview');}catch(e){if(e.status!==404)s.error=e.message||'Не удалось прочитать предложение';}}
    if(!active(ctx)||token!==s.token)return;
    s.monitor=monitor;s.preview=preview;reconcile(ctx);draw(ctx);
}
export function renderWeatherScenario(ctx){if(!active(ctx))return;draw(ctx);if(!state(ctx).busy)void readState(ctx);}
async function request(ctx,operation,el){
    const s=state(ctx);if(s.busy||!ctx.owner||!editingAvailable(ctx))return;
    if(!s.pending){
        if(operation==='confirm'&&!weatherConfirmable(s.preview,ctx.trip.version))return;
        remember(ctx,{operation,version:ctx.trip.version,previewId:operation==='confirm'?s.preview.previewId:null,key:idempotencyKey(),createdAt:Date.now(),
            baselinePreviewId:s.preview?.previewId??null,baselineJobId:ctx.generation.latest?.jobId??null});
    }
    const p=s.pending;
    if(p.version!==ctx.trip.version||Date.now()-p.createdAt>=86400000||Date.now()<p.createdAt)return;
    if(p.operation==='confirm'&&(!weatherConfirmable(s.preview,ctx.trip.version)||s.preview.previewId!==p.previewId))return;
    s.busy=true;ctx.editBusy=true;s.error='';setBusy(el,true);
    try{
        const path=base(ctx)+'/weather-rebuild/'+(p.operation==='confirm'?encodeURIComponent(p.previewId)+'/confirm':'preview');
        const result=await post(path,{expectedRouteVersion:p.version},{retry:false,headers:{'Idempotency-Key':p.key}});
        clear(ctx);
        if(p.operation==='preview')s.preview=result;
        else{toast('Предложение принято сервером. Задача в очереди.','success');await ctx.refresh();if(ctx.generation.active)resumeGeneration(ctx);}
    }catch(e){
        if(!uncertain(e))clear(ctx);
        s.error=(e.message||'Как выполнен запрос, неизвестно')+'. Автоматический повтор не выполнялся.';
        if(p.operation==='confirm'){try{await ctx.refresh();if(ctx.generation.active)resumeGeneration(ctx);}catch(_){}}
    }finally{
        s.busy=false;ctx.editBusy=false;setBusy(el,false);
        if(active(ctx)){await readState(ctx);draw(ctx);}
    }
}
async function act(ctx,action,el){
    const s=state(ctx);if(s.busy||!active(ctx))return;
    if(action==='read-state'){s.error='';await ctx.refresh().catch(()=>{});await readState(ctx);return;}
    if(action==='read'&&s.monitor?.notification?.id){
        s.busy=true;try{await post(base(ctx)+'/weather-monitor/notifications/'+encodeURIComponent(s.monitor.notification.id)+'/read',undefined,{retry:false});}
        catch(e){s.error=e.message;}finally{s.busy=false;await readState(ctx);}return;
    }
    if(!ctx.owner||!editingAvailable(ctx))return;
    if(action==='preview'&&!s.pending&&await confirmDialog('Запросить прогноз и допустимые альтернативы? Используется квота погодной проверки. Маршрут не изменится.',{confirmText:'Запросить предложение'}))await request(ctx,'preview',el);
    else if(action==='confirm'&&!s.pending&&weatherConfirmable(s.preview,ctx.trip.version)&&await confirmDialog('Применить все показанные допустимые замены? Защищённые посещения сохраняются сервером; используется квота частичного перестроения.',{confirmText:'Подтвердить замены'}))await request(ctx,'confirm',el);
    else if(action==='retry'&&s.pending){await readState(ctx);if(s.pending)await request(ctx,s.pending.operation,el);}
    else if(action==='abandon'&&s.pending&&await confirmDialog('Прекратить ожидание прежнего запроса после проверки состояния? Не повторяй тот же расход без новой явной проверки.',{confirmText:'Завершить ожидание'})){
        await ctx.refresh().catch(()=>{});await readState(ctx);if(s.pending&&!ctx.generation.active)clear(ctx);draw(ctx);
    }
}
