import {CLS, esc, formatMoney} from '../ui.js';
import {createDemoTransport, budgetValue, chatText, DEMO_CHAT_LIMIT, DEMO_BUDGET_LIMIT, demoMap} from './demo-session.js';

const pace = {SLOW:'Спокойный',MODERATE:'Умеренный',INTENSE:'Насыщенный'};
const button = (label, action, attrs = '', disabled = false) => `<button type="button" class="${CLS.btn} ${CLS.ghost} !px-3 !py-1.5 text-sm" data-demo-action="${action}" ${attrs} ${disabled ? 'disabled' : ''}>${esc(label)}</button>`;
const pointAttr = p => `data-point="${esc(p.id)}"`;
const dayAttr = d => `data-day="${esc(d)}"`;
const price = n => esc(formatMoney(n));

function card(t, selected) {
    return `<button type="button" data-demo-template="${esc(t.id)}" aria-pressed="${selected}" class="${CLS.card} p-4 text-left border ${selected ? 'border-brand-500 ring-2 ring-brand-100' : 'border-slate-200 hover:border-brand-500'}">
        <span class="text-xl font-bold text-brand-700">${esc(t.city)}</span><span class="block font-semibold">${esc(t.title)}</span>
        <span class="block mt-1 text-sm text-slate-500">${esc(t.durationDays)} дн. · ${esc(t.adults)} взр. · ${esc(t.children)} дет. · ${esc(pace[t.pace] || t.pace)}</span>
        <span class="block text-sm mt-2">${esc(t.description)}</span><span class="block mt-2 font-semibold">Лимит: ${price(t.defaultBudgetRub)}</span>
    </button>`;
}
function mapHtml(day) {
    const {points,links} = demoMap(day);
    return `<figure class="rounded-xl border border-slate-200 p-3 bg-slate-50"><figcaption class="font-semibold text-sm mb-2">Схема дня ${esc(day.dayNumber)} · не навигация</figcaption>
        <svg viewBox="-8 -8 116 116" class="w-full max-h-56" role="img" aria-label="Условная схема остановок, не географическая карта">
            <rect x="0" y="0" width="100" height="100" rx="8" fill="#e2e8f0"/>
            ${links.map(l=>`<line x1="${l.from.x}" y1="${l.from.y}" x2="${l.to.x}" y2="${l.to.y}" stroke="#6366f1" stroke-width="1.5" stroke-dasharray="3 2"/>`).join('')}
            ${points.map(p=>`<g><circle cx="${p.x}" cy="${p.y}" r="5" fill="#4338ca"/><text x="${p.x}" y="${p.y+1.6}" text-anchor="middle" fill="white" font-size="5">${p.number}</text><title>${esc(p.name)}</title></g>`).join('')}
        </svg><ol class="text-xs text-slate-600 mt-2 space-y-1">${points.map(p=>`<li>${p.number}. ${esc(p.name)}</li>`).join('')}</ol>
        ${points.length ? '' : '<p class="text-sm">Все остановки удалены.</p>'}
    </figure>`;
}
function pointHtml(p,i) {
    const protectedPoint = p.pinned || p.visited;
    return `<li class="rounded-xl border border-slate-200 p-3 ${p.removed ? 'bg-slate-50' : 'bg-white'}" data-demo-point="${esc(p.id)}">
        <p class="text-xs font-medium text-slate-500">${i+1}. ${esc(p.startTime)}–${esc(p.endTime)} · ${p.kind === 'FOOD' ? 'Питание' : p.indoor ? 'В помещении' : 'На улице'}</p>
        <p class="font-semibold ${p.removed ? 'line-through' : ''}">${esc(p.name)}</p>
        ${p.removed ? '<p class="text-sm text-slate-600">Свободное время. Стоимость исключена.</p>' :
            `<p class="text-sm text-slate-600">${esc(p.description)}</p><p class="text-sm mt-1">Условно: ${price(p.costRub)} на группу · ${esc(p.transport)} (${esc(p.transferMinutes)} мин, ${price(p.transferCostRub)})</p>`}
        <p class="text-xs text-brand-700 my-1">${[p.replaced?'Заменено':'',p.pinned?'Закреплено':'',p.visited?'Посещено':''].filter(Boolean).join(' · ')}</p>
        <div class="flex flex-wrap gap-2 mt-2">
        ${p.removed ? button('Восстановить','RESTORE_POINT',pointAttr(p)) : [
            button('Заменить на: '+p.alternativeName+' ('+formatMoney(p.alternativeCostRub)+')','REPLACE_POINT',pointAttr(p),protectedPoint),
            button('Убрать','REMOVE_POINT',pointAttr(p),protectedPoint),
            button(p.pinned?'Открепить':'Закрепить',p.pinned?'UNPIN_POINT':'PIN_POINT',pointAttr(p)),
            button(p.visited?'Снять отметку':'Посещено',p.visited?'UNMARK_VISITED':'MARK_VISITED',pointAttr(p))].join('')}
        </div></li>`;
}
function budgetHtml(b) {
    return `<section class="${CLS.card} p-4" aria-label="Условный бюджет"><h2 class="font-bold text-lg">Бюджет на всю группу</h2>
        <div class="grid grid-cols-2 sm:grid-cols-3 gap-3 mt-3 text-sm">
        ${[['Лимит',b.limitRub],['План',b.plannedRub],['Места',b.visitRub],['Питание',b.foodRub],['Транспорт',b.transportRub],[b.overBudget?'Превышение':'Остаток',Math.abs(b.remainingRub)]].map(([label,n])=>`<div><div class="text-slate-500">${label}</div><div class="font-semibold">${price(n)}</div></div>`).join('')}</div>
        ${b.overBudget ? '<p class="text-rose-700 font-semibold mt-2">Условный бюджет превышен.</p>' : ''}
        <p class="text-xs text-slate-500 mt-2">Демонстрационные оценки, не подтверждённые цены. Без жилья и междугородних билетов.</p>
        <form data-demo-budget class="flex flex-wrap items-end gap-2 mt-3"><label class="flex-1 text-sm font-medium">Новый лимит, ₽<input class="${CLS.input}" name="budget" type="number" min="0" max="${DEMO_BUDGET_LIMIT}" step="1" value="${esc(b.limitRub)}" required></label>
        <button class="${CLS.btn} ${CLS.primary}" type="submit">Изменить лимит</button></form>
    </section>`;
}
function suggestionsHtml(view) {
    if (!view?.suggestions?.length) return '';
    const p = view.rainPreview;
    return `<section class="rounded-xl bg-brand-50 p-4 mt-3" aria-label="Предложение без изменения маршрута">
        <h3 class="font-bold">Предложение · требуется подтверждение</h3>
        ${p ? `<p class="text-sm mt-1">Условный дождь, день ${esc(p.dayNumber)}. Расходы ${price(p.beforePlannedRub)} → ${price(p.afterPlannedRub)}.</p>
            <ul class="text-sm my-2">${p.changes.map(c=>`<li>${esc(c.beforeName)} → ${esc(c.afterName)} (${price(c.afterCostRub)})</li>`).join('') || '<li>Нет подходящих замен.</li>'}</ul>
            <p class="text-xs">Защищённых остановок: ${esc(p.protectedPointIds.length)}.</p>` : ''}
        <div class="flex flex-wrap gap-2 mt-2">${view.suggestions.map((s,i)=>`<button type="button" data-demo-suggestion="${i}" class="${CLS.btn} ${CLS.primary} text-sm">${esc(s.label)}</button>`).join('')}</div></section>`;
}
function tripHtml(view,activeDay,showSuggestions) {
    const day = view.days.find(d=>d.dayNumber===activeDay) || view.days[0];
    return `<section class="${CLS.card} p-4"><div class="flex flex-wrap items-center justify-between gap-2">
        <div><p class="text-xs font-semibold text-brand-700">УЧЕБНЫЙ МАРШРУТ</p><h2 class="font-bold text-2xl">${esc(view.template.title)}</h2><p class="text-sm text-slate-500">${esc(view.template.city)} · ${esc(view.template.durationDays)} дн.</p></div>
        ${button('Сбросить демо','RESET')}</div>
        <div class="flex flex-wrap gap-2 my-3" aria-label="Дни маршрута">${view.days.map(d=>`<button type="button" data-demo-day="${d.dayNumber}" aria-pressed="${day?.dayNumber===d.dayNumber}" class="${CLS.btn} ${day?.dayNumber===d.dayNumber?CLS.primary:CLS.ghost} text-sm !px-3 !py-1.5">День ${d.dayNumber}</button>`).join('')}</div>
        ${day ? `<h3 class="font-bold">День ${esc(day.dayNumber)}. ${esc(day.title)}</h3>
        <div class="flex flex-wrap gap-2 items-center my-2"><p class="text-sm">${day.weather==='SIMULATED_RAIN'?'Условный дождь':'Условно ясно'}</p>${button('Попробовать дождь','RAIN_PREVIEW',dayAttr(day.dayNumber))}</div>
        <div class="grid gap-3 lg:grid-cols-[2fr_1fr]"><ol class="space-y-2">${day.points.map(pointHtml).join('')}</ol>${mapHtml(day)}</div>` : ''}
        <p class="mt-3 text-sm text-slate-600" aria-live="polite">${esc(view.assistantMessage)}</p>${showSuggestions?suggestionsHtml(view):''}
        </section>${budgetHtml(view.budget)}`;
}

export async function render(container) {
    // All state belongs to this one mounted view. Navigating away or reloading discards it.
    const root = document.createElement('section');
    root.dataset.demoRoot = '';
    root.className = 'mx-auto max-w-6xl px-4 py-8 space-y-4';
    container.replaceChildren(root);
    const transport = createDemoTransport();
    let catalog = null, view = null, day = 1, busy = false, error = '', history = [], draft = '', suggestionSource = 'route';
    const active = () => root.isConnected && location.hash === '#/demo';
    const remember = (who,text) => {history.push({who,text}); history = history.slice(-20);};
    const show = () => {
        if (!active()) return;
        root.innerHTML = `<header class="rounded-2xl bg-brand-50 p-5"><p class="font-bold text-brand-700">ДЕМО · БЕЗ РЕГИСТРАЦИИ</p><h1 class="text-3xl font-extrabold mt-1">Попробуй Штурман AI</h1>
            <p class="mt-2 text-sm">${esc(catalog?.notice || 'Учебные маршруты и подготовленные ответы. Никаких платных запросов.')}</p>
            <p class="text-sm mt-1">Не вводи личные данные. Изменения не сохраняются в аккаунте, при выходе и обновлении страницы сбрасываются.</p>
            <a class="text-brand-700 underline text-sm" href="#/">Выйти из демо</a></header>
            ${error ? `<p role="alert" class="rounded-xl bg-rose-50 text-rose-800 p-3">${esc(error)}</p>` : ''}
            ${busy ? '<p role="status" class="text-sm text-brand-700">Загрузка демонстрации…</p>' : ''}
            <fieldset ${busy?'disabled':''} class="min-w-0 space-y-4">
            ${!catalog ? button('Повторить загрузку','CATALOG') : !catalog.enabled ? '<p>Деморежим сейчас отключён.</p>' :
                `<section><h2 class="font-bold text-lg mb-2">Выбери один из пяти маршрутов</h2><div class="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">${catalog.templates.map(t=>card(t,t.id===view?.template.id)).join('')}</div></section>
                ${view ? tripHtml(view,day,suggestionSource==='route') : '<p class="text-sm text-slate-600">Открой готовый маршрут или попроси ассистента выбрать город.</p>'}
                <section class="${CLS.card} p-4"><h2 class="font-bold text-lg">Демо-ассистент</h2>
                <p class="text-sm text-slate-500">Имитация ИИ на подготовленных сценариях, без вызова модели.</p>
                <div class="flex flex-wrap gap-2 my-3">${(view?['Замени место','Сделай дешевле','Бюджет 10000','Дождь на день '+day,'Что взять']:['Создай маршрут по Санкт-Петербургу','Создай маршрут по Москве','Создай маршрут по Казани','Создай маршрут по Сочи','Создай маршрут по Самаре']).map((s,i)=>`<button type="button" data-demo-prompt="${esc(s)}" class="${CLS.btn} ${CLS.ghost} text-sm !px-3 !py-1.5">${esc(s)}</button>`).join('')}</div>
                <div data-demo-history aria-live="polite" class="space-y-2 mb-3">${history.map(h=>`<p class="rounded-xl p-3 text-sm ${h.who==='Ты'?'bg-slate-100':'bg-brand-50'}"><strong>${esc(h.who)}:</strong> ${esc(h.text)}</p>`).join('')}</div>
                <form data-demo-chat><label for="demo-chat-input" class="${CLS.label}">Сообщение (до ${DEMO_CHAT_LIMIT} символов)</label><textarea id="demo-chat-input" name="message" rows="2" maxlength="${DEMO_CHAT_LIMIT}" class="${CLS.input}" required>${esc(draft)}</textarea>
                    <button class="${CLS.btn} ${CLS.primary} mt-2" type="submit">Отправить</button></form>${suggestionSource==='chat'?suggestionsHtml(view):''}</section>`}
            </fieldset>`;
    };
    async function run(task) {
        if (!active() || busy) return;
        const input = root.querySelector('[name="message"]');
        if (input) draft = input.value;
        busy = true; error = ''; show();
        try { const apply = await task(); if (active()) apply(); }
        catch (e) { if (active()) error = e.message || 'Ошибка демонстрации'; }
        finally { busy = false; show(); }
    }
    const loadCatalog = () => run(async()=>{const result=await transport.catalog();return ()=>{catalog=result;};});
    const open = id => run(async()=>{const result=await transport.open(id);return ()=>{view=result;day=1;history=[];draft='';suggestionSource='route';};});
    const act = (action, params = {}) => run(async()=>{
        const result=await transport.action(view.state,action,params);
        return ()=>{view=result;suggestionSource='route';if(action==='RESET'){day=1;history=[];draft='';}};
    });
    const chat = message => run(async()=>{
        const text=chatText(message);
        const result=await transport.chat(view?.state,text);
        return ()=>{
            if (result.view) {
                if (view?.template.id!==result.view.template.id) {day=1;history=[];}
                view=result.view;suggestionSource='chat';
            }
            remember('Ты',text);remember('Демо-ассистент',result.message);draft='';
        };
    });
    root.addEventListener('click', event => {
        if (!active() || busy) return;
        const target = event.target.closest('button');
        if (!target || target.disabled) return;
        const d = target.dataset;
        if (d.demoTemplate) {if (d.demoTemplate !== view?.template.id) open(d.demoTemplate);return;}
        if (d.demoDay) {draft=root.querySelector('[name="message"]')?.value || '';day=Number(d.demoDay);show();return;}
        if (d.demoPrompt) {chat(d.demoPrompt);return;}
        if (d.demoSuggestion != null) {
            const suggestion=view?.suggestions[Number(d.demoSuggestion)];
            if (suggestion) act(suggestion.action,suggestion);
            return;
        }
        if (d.demoAction==='CATALOG') {loadCatalog();return;}
        if (d.demoAction && view) act(d.demoAction,{pointId:d.point,dayNumber:d.day?Number(d.day):undefined});
    });
    root.addEventListener('submit',event=>{
        event.preventDefault();
        if (!active() || busy) return;
        if (event.target.matches('[data-demo-budget]')) {
            try {act('SET_BUDGET',{budgetRub:budgetValue(event.target.elements.budget.value)});}
            catch(e){error=e.message;show();}
        } else if (event.target.matches('[data-demo-chat]')) chat(event.target.elements.message.value);
    });
    await loadCatalog();
}
