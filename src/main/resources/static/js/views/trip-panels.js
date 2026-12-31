import {CLS,esc,formatMoney,modal,confirmDialog,setBusy,showFormError,toast} from '../ui.js';
import {api,get,post} from '../api.js';
import {editingAvailable,saveManual} from './places.js';
import {limitBody,priceBody,expenseBody,expenseDeleteQuery} from './manual-editing.js';
import {idempotencyKey} from './idempotency.js';

const CATEGORIES={FOOD:'Еда',TICKETS:'Билеты',TRANSPORT:'Транспорт',ENTERTAINMENT:'Развлечения',OTHER:'Прочее'};
const QUALITY={UNKNOWN:'Неизвестна',APPROXIMATE:'Оценочная',CONFIRMED:'Подтверждена владельцем'};
const btn=(action,label,id='')=>'<button type="button" class="rounded-lg border px-2 py-1 text-xs text-brand-700" data-budget="'+action+'" data-id="'+esc(id)+'">'+esc(label)+'</button>';
const select=(name,choices,value)=>'<select class="'+CLS.input+'" name="'+name+'">'+choices.map(([k,label])=>'<option value="'+esc(k)+'"'+(String(k)===String(value??'')?' selected':'')+'>'+esc(label)+'</option>').join('')+'</select>';
const input=(name,value,type='text',extra='')=>'<input class="'+CLS.input+'" name="'+name+'" type="'+type+'" value="'+esc(value??'')+'" '+extra+'>';
const label=(title,html)=>'<label class="block text-sm">'+esc(title)+html+'</label>';
const error='<p class="hidden rounded-xl bg-rose-50 p-3 text-rose-700 text-sm" data-form-error></p>';
const submit=label=>'<button type="submit" class="'+CLS.btn+' '+CLS.primary+'">'+esc(label)+'</button>';
const base=ctx=>'/api/v1/trips/'+ctx.id;
const cash=n=>esc(formatMoney(n));
const checked=b=>b?' checked':'';
function bind(ctx,m,version,method,path,body,success){
    const f=m.root.querySelector('form');
    f.addEventListener('submit',async e=>{
        e.preventDefault();if(!editingAvailable(ctx)||!f.reportValidity())return;
        if(version!==ctx.trip.version){showFormError(f,'Маршрут изменился. Открой форму заново.');return;}
        try{await saveManual(ctx,method,path,body(f),m,f,f.querySelector('button[type="submit"]'),success);}
        catch(error){showFormError(f,error.message);}
    });
}
function limitModal(ctx,key){
    const version=ctx.trip.version,value=ctx.budget.breakdown?.categories?.[key]?.limit;
    const m=modal({title:'Лимит: '+CATEGORIES[key],body:'<form class="space-y-3">'+label('Лимит группы, ₽ (пусто — без лимита)',input('amount',value,'number','min="0" step="0.01"'))+error+submit('Сохранить лимит')+'</form>'});
    bind(ctx,m,version,'PUT',base(ctx)+'/budget/limits/'+key,f=>limitBody(version,f.elements.namedItem('amount').value),'Лимит сохранён');
}
function priceModal(ctx,article){
    const point=ctx.itinerary.days.flatMap(d=>d.points).find(p=>p.id===article.pointId);
    if(!point)return;
    const version=ctx.trip.version,price=article.kind==='VISIT'?point.visitPrice:point.transportFromPrevious?.price;
    const rates=price?.ageRates||[];
    const m=modal({title:'Цена: '+article.name,body:'<form class="space-y-3">'+
        '<p class="text-sm text-slate-600">Сумма относится к одной ставке, не к вычисленному итогу группы. Подтверждённая цена требует источник и дату проверки. Ручная ставка закрепляет точку.</p>'+
        label('Достоверность',select('quality',Object.entries(QUALITY),article.quality||'UNKNOWN'))+
        '<fieldset data-price-fields class="space-y-3">'+label('Единица',select('unit',[['PER_PERSON','На человека'],['PER_GROUP','На группу']],article.unit||'PER_PERSON'))+
        label('Ставка, ₽ (0 — бесплатно)',input('amount',article.rate,'number','min="0" step="0.01"'))+
        label('Детская ставка, ₽ (пусто — неизвестна)',input('child',article.childRate,'number','min="0" step="0.01"'))+
        label('Источник / прайс',input('reference',article.reference,'text','maxlength="500"'))+
        label('Дата проверки',input('checkedOn',article.checkedOn,'date'))+'</fieldset>'+
        (rates.length?'<div class="rounded-xl bg-slate-50 p-3"><p>Сохранённые возрастные ставки: '+rates.map(r=>esc(r.minAge+'–'+r.maxAge+': '+formatMoney(r.amount))).join('; ')+'</p><label><input name="removeRates" type="checkbox"> Явно убрать возрастные ставки</label></div>':'')+error+submit('Сохранить цену')+'</form>'});
    const f=m.root.querySelector('form'),field=n=>f.elements.namedItem(n);
    const sync=()=>{const fs=f.querySelector('[data-price-fields]');fs.disabled=field('quality').value==='UNKNOWN';fs.classList.toggle('hidden',fs.disabled);};
    field('quality').addEventListener('change',sync);sync();
    bind(ctx,m,version,'PUT',base(ctx)+'/budget/points/'+article.pointId+'/'+article.kind+'/price',form=>{
        const quality=field('quality').value,unit=field('unit').value,remove=!!field('removeRates')?.checked;
        if(rates.length&&!remove&&(quality==='UNKNOWN'||unit==='PER_GROUP'||field('child').value!==''))throw Error('Подтверди удаление возрастных ставок или сохрани их');
        return priceBody(version,quality,unit,field('amount').value,field('child').value,field('reference').value,field('checkedOn').value,remove?[]:rates);
    },'Цена сохранена, бюджет пересчитан');
}
const markerKey=ctx=>'shturman.expense-pending.'+ctx.id;
function pending(ctx){
    if(ctx.expenseLoaded)return;
    ctx.expenseLoaded=true;
    try{const p=JSON.parse(sessionStorage.getItem(markerKey(ctx))||'null');if(p?.key&&Number.isFinite(p.createdAt))ctx.expensePending={...p,body:null};}catch(_){}
}
function remember(ctx,p){
    ctx.expensePending=p;
    try{sessionStorage.setItem(markerKey(ctx),JSON.stringify({key:p.key,createdAt:p.createdAt}));}catch(_){}
}
function clear(ctx){ctx.expensePending=null;try{sessionStorage.removeItem(markerKey(ctx));}catch(_){}}
const retryable=p=>!!p?.body&&Date.now()-p.createdAt<86400000&&Date.now()>=p.createdAt;
async function addExpense(ctx,body,m,button){
    if(!editingAvailable(ctx)||ctx.editBusy)return;
    if(ctx.expensePending&&!retryable(ctx.expensePending))return;
    if(!ctx.expensePending)remember(ctx,{body,key:idempotencyKey(),createdAt:Date.now()});
    const p=ctx.expensePending;
    ctx.editBusy=true;setBusy(button,true,'Записываем...');
    try{
        await post(base(ctx)+'/expenses',p.body,{retry:false,headers:{'Idempotency-Key':p.key}});
        clear(ctx);m?.close();toast('Расход записан','success');await ctx.refresh();
    }catch(error){
        const uncertain=error.status===0||error.status>=500||!Number.isInteger(error.status)||['IDEMPOTENCY_CONFLICT','IDEMPOTENCY_IN_PROGRESS'].includes(error.code);
        if(!uncertain)clear(ctx);
        m?.close();toast((error.message||'Запрос не выполнен')+(uncertain?'. Исход не подтверждён: сначала проверь список расходов.':''),'error');
        try{await ctx.refresh();}catch(_){ctx.editable=false;ctx.renderAll();}
    }finally{ctx.editBusy=false;setBusy(button,false);}
}
function expenseModal(ctx,existing){
    const version=ctx.trip.version,articles=ctx.budget.breakdown?.articles||[];
    if(!existing&&ctx.expensePending)return;
    if(existing&&!existing.updatedAt){toast('Обнови список расходов','error');return;}
    const linkKey=existing?.routePointId?existing.routePointId+':'+existing.articleKind:'';
    const choices=[['','Без плановой статьи'],...articles.map(a=>[a.pointId+':'+a.kind,CATEGORIES[a.category]+' · '+a.name+' · '+(a.kind==='VISIT'?'посещение':'переезд')])];
    const dayChoices=[['','Без отдельного дня'],...ctx.itinerary.days.map(d=>[d.id,'День '+d.dayNumber+' · '+d.date])];
    const m=modal({title:existing?'Исправить расход':'Добавить расход',body:'<form class="space-y-3">'+
        label('Категория',select('category',Object.entries(CATEGORIES),existing?.category||'FOOD'))+
        label('Сумма, ₽',input('amount',existing?.amount,'number','min="0.01" step="0.01" required'))+
        label('День',select('day',dayChoices,existing?.dayPlanId||''))+
        label('Плановая статья',select('link',choices,linkKey))+
        '<label class="block text-sm"><input name="settles" type="checkbox"'+checked(existing?.settlesArticle)+'> Расход полностью погашает выбранную плановую статью</label>'+
        label('Заметка',input('note',existing?.note,'text','maxlength="500"'))+
        '<p class="text-xs text-slate-600">Проживание и междугородние билеты не входят в бюджет.</p>'+error+submit(existing?'Сохранить расход':'Записать расход')+'</form>'});
    const f=m.root.querySelector('form'),field=n=>f.elements.namedItem(n);
    function sync(){
        const a=articles.find(a=>a.pointId+':'+a.kind===field('link').value);
        field('category').disabled=!!a;field('day').disabled=!!a;field('settles').disabled=!a;
        if(a){field('category').value=a.category;field('day').value=String(a.dayId);}
        else field('settles').checked=false;
    }
    field('link').addEventListener('change',sync);sync();
    function body(){
        const a=articles.find(a=>a.pointId+':'+a.kind===field('link').value);
        return expenseBody(version,{category:field('category').value,amount:field('amount').value,note:field('note').value,
            dayPlanId:field('day').value?Number(field('day').value):null,routePointId:a?.pointId??null,articleKind:a?.kind??null,
            settlesArticle:!!a&&field('settles').checked,clearLink:!!linkKey&&!a,expectedUpdatedAt:existing?.updatedAt??null});
    }
    if(existing)bind(ctx,m,version,'PATCH',base(ctx)+'/expenses/'+existing.id,body,'Расход изменён');
    else f.addEventListener('submit',async event=>{
        event.preventDefault();if(!editingAvailable(ctx)||!f.reportValidity()||ctx.expensePending)return;
        if(ctx.trip.version!==version){showFormError(f,'Маршрут изменился. Открой форму заново.');return;}
        try{await addExpense(ctx,body(),m,f.querySelector('button[type="submit"]'));}catch(error){showFormError(f,error.message);}
    });
}
export function renderBudget(root,ctx){
    if(ctx.id==null){const b=ctx.budget||{};root.innerHTML='<div class="'+CLS.card+' p-5"><h2 class="font-bold">Бюджет маршрута</h2><p>Бюджет: '+cash(b.totalBudget)+'</p><p>Известный прогноз: '+cash(b.forecast??b.plannedExpenses)+'</p><p class="text-xs">Режим просмотра, личные расходы не запрашиваются.</p></div>';return;}
    pending(ctx);
    const b=ctx.budget||{},breakdown=b.breakdown||{},complete=breakdown.forecastComplete===true;
    const categories=Object.entries(CATEGORIES).map(([k,name])=>{
        const c=breakdown.categories?.[k]||{};
        return '<div class="rounded-xl border p-3 text-sm"><div class="flex justify-between gap-2"><strong>'+esc(name)+'</strong>'+(ctx.editable?btn('limit','Лимит',k):'')+'</div>'+
            '<p>Факт: '+cash(c.fact??b.factByCategory?.[k]??0)+' · Известный прогноз: '+cash(c.forecast??null)+'</p>'+
            '<p>Лимит: '+(c.limit==null?'не задан':cash(c.limit))+(c.exceedsLimit?' · превышен':'')+(c.remainingUnknownParts?' · неизвестных частей: '+esc(c.remainingUnknownParts):'')+'</p></div>';
    }).join('');
    const articles=(breakdown.articles||[]).map((a,i)=>'<div class="rounded-xl border p-3 text-sm"><div class="flex justify-between gap-2"><strong>'+esc(a.name)+' · '+(a.kind==='VISIT'?'посещение':'переезд')+'</strong>'+
        (ctx.editable?btn('price','Цена',i):'')+'</div><p>'+cash(a.rate)+' '+esc(a.unit==='PER_GROUP'?'за группу':a.unit==='PER_PERSON'?'на человека':'')+' · '+esc(QUALITY[a.quality]||'Неизвестна')+'</p>'+
        (a.quality==='UNKNOWN'||a.remainingUnknownParts>0?'<p class="text-amber-700">Расчёт неполный</p>':'')+
        (a.reference?'<p class="text-xs">'+esc(a.reference)+' · '+esc(a.checkedOn||'дата неизвестна')+'</p>':'')+
        '<p class="text-xs">Факт '+cash(a.paid)+' · неоплаченный известный остаток '+cash(a.unpaidKnown)+(a.settled?' · погашена':'')+'</p></div>').join('');
    const days=Object.entries(breakdown.days||{}).map(([date,d])=>'<li>'+esc(date)+': факт '+cash(d.fact)+' · известный прогноз '+cash(d.forecast)+(d.remainingUnknownParts?' · неполный':'')+'</li>').join('');
    const uncertainty=complete?'':'<p class="rounded-xl bg-amber-50 p-3 text-amber-800 text-sm">Прогноз неполный. Неизвестные стоимости не считаются нулём; итоговый прогнозный остаток не показан.</p>';
    root.innerHTML='<div class="'+CLS.card+' p-5 space-y-3"><h2 class="text-lg font-bold">Бюджет на группу</h2><p class="font-semibold">'+esc(b.stateLabel||'')+'</p>'+
        '<p>Бюджет: '+cash(b.totalBudget)+' · факт: '+cash(b.factTotal)+'</p><p>Остаток после записанного факта: '+cash(b.remaining)+'</p>'+
        '<p>'+(complete?'Прогноз':'Известная часть прогноза')+': '+cash(b.forecast)+'</p>'+
        (complete?'<p>Прогнозный остаток: '+cash(Number(b.totalBudget)-Number(b.forecast))+'</p>':'')+uncertainty+
        '<p class="text-xs text-slate-500">'+esc(b.knownShares||'')+'</p>'+
        (b.requiresOwnerConfirmation&&ctx.editable?btn('confirm','Подтвердить превышение до 10%'):'')+
        (b.warnings||[]).map(w=>'<p class="rounded-lg bg-slate-50 p-2 text-sm">'+esc(w)+'</p>').join('')+
        '<h3 class="font-semibold">Категории</h3>'+categories+
        (days?'<details><summary>По дням</summary><ul class="text-sm">'+days+'</ul></details>':'')+
        (articles?'<details open><summary>Плановые статьи</summary><div class="max-h-96 overflow-auto space-y-2">'+articles+'</div></details>':'')+
        '<div class="border-t pt-3 flex justify-between"><h3 class="font-semibold">Фактические расходы</h3>'+(ctx.editable&&!ctx.expensePending?btn('add','Добавить'):'')+'</div>'+
        (ctx.expensePending?'<p class="rounded-xl bg-amber-50 p-3 text-sm">Исход предыдущего расхода не подтверждён. Проверь список. Новый ключ автоматически не создаётся.</p>'+
            (ctx.editable&&retryable(ctx.expensePending)?btn('retry','Повторить тот же запрос'):'')+(ctx.editable?btn('abandon','Завершить ожидание'):''):'')+
        '<div data-expenses class="space-y-2">Загружаем расходы…</div></div>';
    const list=root.querySelector('[data-expenses]');let expenses=[];
    get(base(ctx)+'/expenses').then(data=>{
        if(!list.isConnected)return;expenses=Array.isArray(data)?data:[];
        list.innerHTML=expenses.length?expenses.map(e=>'<div class="rounded-xl border p-3 text-sm"><strong>'+cash(e.amount)+' · '+esc(CATEGORIES[e.category]||e.category)+'</strong><p>'+esc(e.note||'')+'</p>'+
            (e.routePointId?'<p class="text-xs">Связь: '+esc(e.articleKind)+' · '+esc(e.routePointId)+(e.settlesArticle?' · погашает статью':'')+'</p>':'')+
            (ctx.editable?btn('edit','Исправить',e.id)+btn('delete','Удалить',e.id):'')+'</div>').join(''):'<p class="text-sm">Расходов пока нет</p>';
    }).catch(e=>{if(list.isConnected)list.textContent=e.message;});
    // Root is reused after refresh; replace the old handler instead of accumulating listeners.
    root.onclick=async event=>{
        const button=event.target.closest('[data-budget]');if(!button||!editingAvailable(ctx))return;
        const action=button.dataset.budget,key=button.dataset.id,e=expenses.find(x=>String(x.id)===key);
        if(action==='limit')limitModal(ctx,key);
        else if(action==='price'){const a=breakdown.articles?.[Number(key)];if(a)priceModal(ctx,a);}
        else if(action==='add')expenseModal(ctx,null);
        else if(action==='edit'&&e)expenseModal(ctx,e);
        else if(action==='retry'&&retryable(ctx.expensePending))await addExpense(ctx,ctx.expensePending.body,null,button);
        else if(action==='abandon'&&await confirmDialog('Проверь список расходов. Прекратить ожидание прежнего запроса? Не записывай ту же сумму повторно, если расход уже появился.',{confirmText:'Завершить ожидание'})){
            clear(ctx);await ctx.refresh();
        }else if(action==='delete'&&e){
            const version=ctx.trip.version;
            if(!e.updatedAt||!await confirmDialog('Удалить расход '+formatMoney(e.amount)+'?',{confirmText:'Удалить',danger:true})||!editingAvailable(ctx))return;
            ctx.editBusy=true;setBusy(button,true);
            try{await api('DELETE',base(ctx)+'/expenses/'+e.id+expenseDeleteQuery(version,e.updatedAt),undefined,{retry:false});toast('Расход удалён','success');await ctx.refresh();}
            catch(error){toast(error.message,'error');try{await ctx.refresh();}catch(_){}}
            finally{ctx.editBusy=false;setBusy(button,false);}
        }else if(action==='confirm'){
            if(!await confirmDialog('Подтвердить превышение бюджета до 10% для текущего расчёта?',{confirmText:'Подтвердить'})||!editingAvailable(ctx))return;
            ctx.editBusy=true;setBusy(button,true);
            try{await post(base(ctx)+'/budget/confirm',{expectedBudgetRevision:b.revision},{retry:false});toast('Превышение подтверждено','success');await ctx.refresh();}
            catch(error){toast(error.message,'error');try{await ctx.refresh();}catch(_){}}
            finally{ctx.editBusy=false;setBusy(button,false);}
        }
    };
}
