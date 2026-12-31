import {get} from '../api.js';
import {CLS,esc,modal,showFormError,toast,formatMoney} from '../ui.js';
import {editingAvailable,saveManual} from './places.js';
import {logisticsBody,dailyBody,bookingBody} from './travel-planning.js';

const root=ctx=>'/api/v1/trips/'+ctx.id;
const error='<p data-form-error class="hidden rounded-xl bg-rose-50 p-3 text-rose-700 text-sm"></p>';
const submit=label=>'<button type="submit" class="'+CLS.btn+' '+CLS.primary+'">'+esc(label)+'</button>';
const input=(name,value,type='text',extra='')=>'<input class="'+CLS.input+'" name="'+name+'" type="'+type+'" value="'+esc(value??'')+'" '+extra+'>';
const label=(name,html)=>'<label class="block text-sm">'+esc(name)+html+'</label>';
const checkbox=(name,value,title)=>'<label class="flex items-center gap-2 text-sm"><input name="'+name+'" type="checkbox"'+(value?' checked':'')+'> '+esc(title)+'</label>';
const select=(name,options,value)=>'<select class="'+CLS.input+'" name="'+name+'">'+options.map(([k,t])=>'<option value="'+esc(k)+'"'+(String(k)===String(value??'')?' selected':'')+'>'+esc(t)+'</option>').join('')+'</select>';
const field=(scope,name)=>scope.querySelector('[name="'+name+'"]');
const value=(scope,name)=>field(scope,name).value;
const check=(scope,name)=>field(scope,name).checked;
const hhmm=s=>s?s.slice(0,5):'';
const own=ctx=>ctx.owner&&ctx.el?.gen?.isConnected;
function bind(ctx,m,version,path,body,success){
    const f=m.root.querySelector('form');
    if(!editingAvailable(ctx)){f.querySelectorAll('input,select,button,textarea').forEach(el=>el.disabled=true);return;}
    f.addEventListener('submit',async e=>{
        e.preventDefault();if(!editingAvailable(ctx)||!f.reportValidity())return;
        if(ctx.trip.version!==version){showFormError(f,'Маршрут изменился. Открой форму заново.');return;}
        try{await saveManual(ctx,'PUT',path,body(f),m,f,f.querySelector('button[type="submit"]'),success);}
        catch(error){showFormError(f,error.message);}
    });
}
const coordinates=p=>label('Широта',input('latitude',p?.latitude,'text','inputmode="decimal" placeholder="Например, 55.75"'))+
    label('Долгота',input('longitude',p?.longitude,'text','inputmode="decimal" placeholder="Например, 37.62"'))+
    label('Личное название (необязательно)',input('label',p?.label,'text','maxlength="255"'));
const getPosition=el=>({latitude:value(el,'latitude'),longitude:value(el,'longitude'),label:value(el,'label')});
const endpoint=(name,p,caption)=>'<fieldset data-endpoint="'+name+'" class="rounded-xl border p-3 space-y-3"><legend>'+esc(caption)+'</legend>'+
    checkbox('enabled',!!p,'Пункт задан пользователем')+'<div data-position class="grid gap-2 sm:grid-cols-2">'+coordinates(p?.position)+
    label('Запас, минут',input('reserve',p?.reserveMinutes??0,'number','min="0" max="360" step="1"'))+'</div></fieldset>';
const stay=s=>'<fieldset data-stay class="rounded-xl border p-3 space-y-2"><div class="grid gap-2 sm:grid-cols-2">'+
    label('Ночь с',input('nightFrom',s?.nightFrom,'date'))+label('До (не включая дату)',input('nightUntil',s?.nightUntil,'date'))+coordinates(s?.position)+'</div>'+
    checkbox('startNextMorning',s?.startNextMorning??false,'Начинать следующий день отсюда')+checkbox('returnInEvening',s?.returnInEvening??false,'Возвращаться вечером сюда')+
    '<button type="button" class="'+CLS.btn+' '+CLS.ghost+'" data-remove-stay>Убрать ночёвку</button></fieldset>';

export async function openLogistics(ctx){
    if(!own(ctx))return;
    try{
        const data=await get(root(ctx)+'/logistics');
        if(!own(ctx))return;
        const config=data.logistics||{},version=data.routeVersion;
        const summary=(data.days||[]).map(d=>'<li class="rounded-xl bg-slate-50 p-2">'+esc(d.date)+' · окно '+esc(hhmm(d.windowStart))+'–'+esc(hhmm(d.windowEnd))+
            (d.arrivalLeg?' · от начала '+esc(d.arrivalLeg.estimatedMinutes)+' мин (оценка)':'')+
            (d.departureLeg?' · до конца '+esc(d.departureLeg.estimatedMinutes)+' мин (оценка)':'')+
            (d.scheduleFits?'':' · расписание не помещается')+(d.warnings?.length?'<p class="text-xs">'+esc(d.warnings.join('; '))+'</p>':'')+'</li>').join('');
        const m=modal({title:'Логистика поездки (только владелец)',wide:true,body:'<form class="space-y-4">'+
            '<p class="text-sm">Укажи реальное время и координаты вокзала, аэропорта или ночёвки. Координаты вводятся вручную, не подтверждаются каталогом. Цены логистики не выдумываются. Можно оставить пункты неизвестными.</p>'+
            '<div class="grid gap-3 sm:grid-cols-2">'+label('Прибытие, местное время',input('arrivalTime',hhmm(data.arrivalTime),'time'))+
            label('Отъезд, местное время',input('departureTime',hhmm(data.departureTime),'time'))+'</div>'+
            endpoint('arrival',config.arrival,'Пункт прибытия')+endpoint('departure',config.departure,'Пункт отправления')+
            '<h3 class="font-semibold">Ночёвки</h3><div data-stays class="space-y-2">'+(config.stays||[]).map(stay).join('')+'</div><button type="button" class="'+CLS.btn+' '+CLS.ghost+'" data-add-stay>Добавить ночёвку</button>'+
            checkbox('legacy',false,'Использовать прежний режим без настроек (оценка от центра города; только если пункты не заданы)')+
            '<details><summary>Сохранённые окна и переезды</summary><ul class="mt-2 space-y-2 text-sm">'+summary+'</ul></details>'+error+submit('Сохранить логистику')+'</form>'});
        const f=m.root.querySelector('form'),sync=el=>{const enabled=check(el,'enabled');el.querySelector('[data-position]').classList.toggle('hidden',!enabled);el.querySelectorAll('[data-position] input').forEach(x=>x.disabled=!enabled);};
        f.querySelectorAll('[data-endpoint]').forEach(el=>{field(el,'enabled').addEventListener('change',()=>sync(el));sync(el);});
        f.addEventListener('click',e=>{
            if(!editingAvailable(ctx))return;
            if(e.target.closest('[data-add-stay]')){
                if(f.querySelectorAll('[data-stay]').length>=14)return;
                f.querySelector('[data-stays]').insertAdjacentHTML('beforeend',stay({}));
            }else if(e.target.closest('[data-remove-stay]'))e.target.closest('[data-stay]').remove();
        });
        bind(ctx,m,version,root(ctx)+'/logistics',form=>{
            const read=name=>{const el=form.querySelector('[data-endpoint="'+name+'"]');return {...getPosition(el),enabled:check(el,'enabled'),reserveMinutes:value(el,'reserve')};};
            const stays=[...form.querySelectorAll('[data-stay]')].map(el=>({...getPosition(el),nightFrom:value(el,'nightFrom'),nightUntil:value(el,'nightUntil'),startNextMorning:check(el,'startNextMorning'),returnInEvening:check(el,'returnInEvening')}));
            return logisticsBody(version,ctx.trip,value(form,'arrivalTime'),value(form,'departureTime'),read('arrival'),read('departure'),stays,check(form,'legacy'));
        },'Логистика сохранена');
    }catch(e){if(own(ctx))toast(e.message,'error');}
}

const MEALS={BREAKFAST:'Завтрак',LUNCH:'Обед',DINNER:'Ужин'};
function mealRow(m){return '<fieldset data-meal="'+esc(m.kind)+'" class="rounded-xl border p-3 space-y-2"><legend>'+esc(MEALS[m.kind]||m.kind)+'</legend>'+
    label('Режим',select('mode',[['BREAK','Перерыв'],['VENUE','Поиск заведения'],['SKIP','Пропустить']],m.mode))+
    '<div class="grid gap-2 sm:grid-cols-2">'+label('Начало окна',input('windowStart',hhmm(m.windowStart),'time'))+label('Конец окна',input('windowEnd',hhmm(m.windowEnd),'time'))+
    label('Длительность, мин',input('durationMinutes',m.durationMinutes,'number','min="10" max="180" step="1"'))+
    label('Средний чек на человека (неизвестно — пусто)',input('averagePerPerson',m.averagePerPerson,'number','min="0" max="100000" step="0.01"'))+'</div>'+
    label('Пожелания',input('preferences',m.preferences,'text','maxlength="300"'))+'</fieldset>';}
export async function openDailyPlanning(ctx){
    if(!own(ctx))return;
    try{
        const data=await get(root(ctx)+'/daily-planning');
        if(!own(ctx))return;
        const settings=data.settings||data.defaults,version=data.routeVersion;
        if(!settings)throw Error('Сервер не вернул параметры');
        const m=modal({title:'Семья, питание и перерывы (только владелец)',wide:true,body:'<form class="space-y-4"><p class="text-sm">Укажи возраст в полных годах на дату начала. Имена и даты рождения не нужны. Неизвестный возраст оставь пустым. '+(data.settings?'Показаны сохранённые настройки.':'Показано предложение сервера, оно ещё не применено.')+'</p>'+
            '<div data-settings class="space-y-3"><h3 class="font-semibold">Дети</h3><div class="grid grid-cols-2 gap-2">'+
            Array.from({length:ctx.trip.childrenCount},(_,i)=>label('Ребёнок '+(i+1),input('age',settings.children?.[i]?.age,'number','min="0" max="17" step="1"'))).join('')+'</div>'+
            '<h3 class="font-semibold">Приёмы пищи</h3>'+((data.defaults?.meals||settings.meals||[]).map(d=>settings.meals?.find(m=>m.kind===d.kind)||{...d,mode:'SKIP'})).map(mealRow).join('')+'</div>'+
            checkbox('reset',false,'Сбросить сохранённые семейные настройки и дневные интервалы')+error+submit('Сохранить настройки')+'</form>'});
        const form=m.root.querySelector('form');
        field(form,'reset').addEventListener('change',()=>{const off=check(form,'reset');form.querySelector('[data-settings]').classList.toggle('hidden',off);form.querySelectorAll('[data-settings] input,[data-settings] select').forEach(el=>el.disabled=off);});
        bind(ctx,m,version,root(ctx)+'/daily-planning',f=>dailyBody(version,ctx.trip.childrenCount,[...f.querySelectorAll('[name="age"]')].map(el=>el.value),
            [...f.querySelectorAll('[data-meal]')].map(el=>({kind:el.dataset.meal,mode:value(el,'mode'),windowStart:value(el,'windowStart'),windowEnd:value(el,'windowEnd'),durationMinutes:value(el,'durationMinutes'),averagePerPerson:value(el,'averagePerPerson'),preferences:value(el,'preferences')})),check(f,'reset')),'Семейные настройки сохранены');
    }catch(e){if(own(ctx))toast(e.message,'error');}
}

export async function openBookings(ctx){
    if(!own(ctx))return;
    try{
        const [data,logistics]=await Promise.all([get(root(ctx)+'/bookings'),get(root(ctx)+'/logistics')]);if(!own(ctx))return;
        const version=data.routeVersion;
        const entries=[];
        for(const day of ctx.itinerary.days||[])for(const point of day.points||[])for(const article of ['VISIT','TRANSPORT']){
            if(article==='TRANSPORT'&&!point.transportFromPrevious?.mode)continue;
            const old=data.points.find(p=>p.pointId===point.id&&p.article===article);
            if(!old&&(!point.startTime||!point.endTime))continue;
            entries.push({name:'День '+day.dayNumber+' · '+point.name+' · '+(article==='VISIT'?'посещение':'переезд'),path:root(ctx)+'/bookings/points/'+point.id+'/'+article,booking:old?.booking,old});
        }
        const cfg=logistics.logistics;
        const targets=[];if(cfg?.arrival&&logistics.arrivalTime)targets.push({scope:'ARRIVAL',nightFrom:null,name:'Прибытие'});if(cfg?.departure&&logistics.departureTime)targets.push({scope:'DEPARTURE',nightFrom:null,name:'Отъезд'});
        for(const s of cfg?.stays||[])targets.push({scope:'STAY',nightFrom:s.nightFrom,name:'Ночёвка с '+s.nightFrom});
        for(const t of targets){const old=data.logistics.find(x=>x.target.scope===t.scope&&(x.target.nightFrom??null)===(t.nightFrom??null));entries.push({name:t.name,path:root(ctx)+'/bookings/logistics',target:{scope:t.scope,nightFrom:t.nightFrom},booking:old?.booking});}
        if(!entries.length){toast('Сначала задай логистику или посещения с временем','info');return;}
        const m=modal({title:'Билеты и брони (личные записи)',wide:true,body:'<form class="space-y-3"><p class="text-sm">Это записанная владельцем защита уже приобретённого билета или брони. Приложение не покупает, не отменяет и не подтверждает заказ у поставщика. Заметки и номера не показываются участникам.</p>'+
            label('Посещение, переезд или пункт логистики',select('target',entries.map((e,i)=>[i,e.name+(e.booking?' · защищено':'')]),0))+
            '<p data-payment class="text-sm text-amber-700"></p><div data-fields></div>'+error+submit('Сохранить запись')+'</form>'});
        const f=m.root.querySelector('form'),chosen=()=>entries[Number(value(f,'target'))];
        const renderFields=()=>{
            const entry=chosen(),b=entry.booking||{};
            f.querySelector('[data-payment]').textContent=entry.old?.paymentNeedsReview?'Покупка записана, проверь связанный фактический расход: '+formatMoney(entry.old.linkedExpensesRub):'';
            f.querySelector('[data-fields]').innerHTML='<div class="space-y-2">'+label('Действие',select('operation',[['save','Записать или изменить'],['release','Снять защиту в Штурман AI']],'save'))+
                '<fieldset data-book class="grid gap-2 sm:grid-cols-2">'+label('Тип',select('kind',[['TICKET','Билет'],['RESERVATION','Бронь']],b.kind||'TICKET'))+
                label('Статус',select('status',[['RESERVED','Забронировано'],['PURCHASED','Куплено']],b.status||'RESERVED'))+
                label('Количество',input('quantity',b.quantity??1,'number','min="1" max="'+esc(ctx.trip.peopleCount)+'" step="1"'))+
                label('Поставщик (необязательно)',input('provider',b.provider,'text','maxlength="120"'))+
                label('Номер (необязательно)',input('reference',b.reference,'text','maxlength="120"'))+label('Заметка (необязательно)',input('note',b.note,'text','maxlength="500"'))+'</fieldset>'+
                checkbox('release',false,'Подтверждаю снятие защиты или изменение статуса оплаченного билета')+'</div>';
            field(f,'operation').addEventListener('change',()=>{const fs=f.querySelector('[data-book]');fs.disabled=value(f,'operation')==='release';fs.classList.toggle('hidden',fs.disabled);});
            if(!editingAvailable(ctx))f.querySelectorAll('input,select,button').forEach(el=>el.disabled=true);
        };
        field(f,'target').addEventListener('change',renderFields);renderFields();
        f.addEventListener('submit',async e=>{
            e.preventDefault();if(!editingAvailable(ctx)||!f.reportValidity())return;
            if(ctx.trip.version!==version){showFormError(f,'Маршрут изменился. Открой форму заново.');return;}
            const entry=chosen();
            try{
                const details=value(f,'operation')==='release'?null:Object.fromEntries(['kind','status','quantity','provider','reference','note'].map(n=>[n,value(f,n)]));
                const body=bookingBody(version,ctx.trip.peopleCount,details,check(f,'release'),entry.booking);
                if(entry.target)body.target=entry.target;
                await saveManual(ctx,'PUT',entry.path,body,m,f,f.querySelector('button[type="submit"]'),'Запись брони обновлена');
            }catch(error){showFormError(f,error.message);}
        });
    }catch(e){if(own(ctx))toast(e.message,'error');}
}

export async function renderPublicAgenda(ctx){
    const slot=ctx.el?.agenda;if(!slot?.isConnected)return;
    const token=(ctx.agendaToken||0)+1;ctx.agendaToken=token;
    try{
        const days=await get(root(ctx)+'/daily-planning/agenda');
        if(!slot.isConnected||token!==ctx.agendaToken)return;
        if(!Array.isArray(days)||!days.some(d=>d.blocks?.length)){slot.innerHTML='';return;}
        slot.innerHTML='<section class="'+CLS.card+' p-4"><h2 class="font-bold">Перерывы и питание</h2>'+days.filter(d=>d.blocks?.length).map(d=>'<div class="mt-3"><strong>'+esc(d.date)+'</strong><ul class="text-sm">'+d.blocks.map(b=>'<li>'+esc(hhmm(b.start))+'–'+esc(hhmm(b.end))+' · '+esc(b.kind==='REST'?'Отдых':MEALS[b.meal]||'Питание')+(b.kind==='MEAL_VENUE'?' · посещение '+esc(b.pointOrder):'')+'</li>').join('')+'</ul></div>').join('')+'</section>';
    }catch(_){if(slot.isConnected&&token===ctx.agendaToken)slot.innerHTML='';}
}
