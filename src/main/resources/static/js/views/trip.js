import {ApiError, del, get, patch, post} from '../api.js';
import {
    CLS, clearFieldErrors, confirmDialog, esc, formatDateRange, formatMoney, modal,
    setBusy, showFieldErrors, showFormError, spinner, statusBadge, toast
} from '../ui.js';
import {renderItinerary} from './trip-itinerary.js';
import {renderBudget} from './trip-panels.js';
import {initPacking} from './trip-packing.js';
import {initWeatherAdvice} from './weather-advice.js';
import {initChat} from './chat.js';
import {renderMembers} from './trip-members.js';
import {loadGeneration,renderGeneration,handleGenerationAction,resumeGeneration,openHoursModal} from './trip-generation.js';
import {exportPdf, exportIcs} from './export.js';
import {openShareModal} from './share.js';
import {createTripMap} from './trip-map.js';
import {openPlaceSearch} from './places.js';
import {openRestModal} from './trip-manual.js';
import {openLogistics,openDailyPlanning,openBookings,renderPublicAgenda} from './trip-travel.js';
import {renderWeatherScenario} from './weather-scenario.js';

const EDITABLE = ['DRAFT', 'PLANNING', 'READY', 'ACTIVE'];

function errorPage(message) {
    return `<section class="mx-auto max-w-4xl px-4 py-10">
        <p class="rounded-xl bg-rose-50 px-4 py-3 text-rose-700">${esc(message)}</p>
        <a href="#/trips" class="${CLS.btn} ${CLS.ghost} mt-4">К списку поездок</a></section>`;
}

async function loadData(ctx) {
    const base = '/api/v1/trips/' + ctx.id;
    const initial = await get(base);
    ctx.owner = initial.myRole === 'OWNER';
    ctx.openingHours = null;
    await loadGeneration(ctx);
    // Read the route after the job status: a terminal result was already committed by the server.
    const [trip, itinerary, budget] = await Promise.all([
        ctx.owner ? get(base) : Promise.resolve(initial), get(base + '/itinerary'), get(base + '/budget')
    ]);
    ctx.trip = trip;
    ctx.itinerary = itinerary;
    ctx.budget = budget;
    ctx.owner = trip.myRole === 'OWNER';
    ctx.editable = ctx.owner && EDITABLE.includes(trip.status);
    if(ctx.generation && (!ctx.generation.checked || ctx.generation.pending || ctx.generation.active)) ctx.editable=false;
    if (ctx.editable && itinerary.days.length && ctx.generation?.canStart) {
        try {
            // Local-only proposal. Opening the page never spends provider quota.
            ctx.openingHours = await get(base + '/opening-hours');
        } catch (e) { /* itinerary remains available */ }
    }
}

function actionButton(act, icon, text, cls) {
    return `<button data-act="${act}" class="${CLS.btn} ${cls} py-2"><i class="${icon}"></i> ${esc(text)}</button>`;
}

const MENU_ITEM = 'flex w-full items-center gap-2.5 px-4 py-2.5 text-left text-sm font-medium text-slate-700 hover:bg-slate-50';

function menuItem(act, icon, text, danger) {
    return `<button data-act="${act}" class="${MENU_ITEM} ${danger ? '!text-rose-600' : ''}">
        <i class="${icon} w-4 text-center ${danger ? 'text-rose-500' : 'text-slate-400'}"></i> ${esc(text)}</button>`;
}

function renderHead(ctx) {
    const t = ctx.trip;
    const primary = [];
    const menu = [];
    if (ctx.editable) {
        primary.push(actionButton('edit', 'fa-solid fa-pen', 'Изменить', CLS.ghost));
    }
    if (ctx.editable && t.status === 'READY') {
        primary.push(actionButton('start', 'fa-solid fa-play', 'Начать поездку', CLS.primary));
    }
    if (ctx.editable && t.status === 'ACTIVE') {
        primary.push(actionButton('finish', 'fa-solid fa-flag-checkered', 'Завершить', CLS.primary));
    }
    if (ctx.editable) {
        if(ctx.itinerary.days.some(d=>!d.restDay))primary.push(actionButton('places', 'fa-solid fa-magnifying-glass-location', 'Места 2ГИС', CLS.ghost));
        primary.push(actionButton('rest-days','fa-solid fa-calendar','Дни отдыха',CLS.ghost));
        if (ctx.openingHours?.points?.length && !ctx.hoursBusy && ctx.generation?.canStart)
            primary.push(actionButton('opening-hours', 'fa-regular fa-clock', 'Проверить часы работы', CLS.ghost));
    }
    if (ctx.owner) {
        primary.push(actionButton('logistics','fa-solid fa-route','Логистика',CLS.ghost));
        primary.push(actionButton('daily','fa-solid fa-utensils','Семья и питание',CLS.ghost));
        primary.push(actionButton('bookings','fa-solid fa-ticket','Брони и билеты',CLS.ghost));
        menu.push(menuItem('export', 'fa-solid fa-file-pdf', 'Экспорт в PDF'));
    }
    menu.push(menuItem('ics', 'fa-regular fa-calendar-plus', 'Календарь (.ics)'));
    if (ctx.owner) menu.push(menuItem('share', 'fa-solid fa-share-nodes', 'Поделиться'));
    if (ctx.editable) {
        menu.push(menuItem('cancel', 'fa-solid fa-ban', 'Отменить поездку', true));
    }
    if (ctx.owner && (t.status === 'COMPLETED' || t.status === 'CANCELED')) {
        menu.push(menuItem('archive', 'fa-solid fa-box-archive', 'В архив'));
    }
    if (ctx.owner) menu.push(menuItem('delete', 'fa-regular fa-trash-can', 'Удалить', true));
    const actions = [
        ...primary,
        `<div class="relative" data-menu-wrap>
            <button data-act="more" class="${CLS.btn} ${CLS.ghost} py-2"><i class="fa-solid fa-ellipsis"></i> Ещё</button>
            <div data-menu class="hidden absolute right-0 z-30 mt-1 w-60 overflow-hidden rounded-xl border border-slate-200 bg-white py-1.5 shadow-lg">
                ${menu.join('')}
            </div>
        </div>`
    ];

    const interests = (t.interests || [])
        .map((i) => `<span class="rounded-full bg-brand-50 px-3 py-1 text-sm text-brand-700">${esc(i)}</span>`).join('');

    ctx.el.head.innerHTML = `
    <div class="${CLS.card} p-5 sm:p-6">
        <div class="flex flex-wrap items-start justify-between gap-3">
            <div>
                <h1 class="text-2xl font-bold">${esc(t.title)}</h1>
                <div class="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-sm text-slate-600">
                    <span><i class="fa-solid fa-location-dot w-5 text-brand-600"></i>${esc(t.city)}</span>
                    <span><i class="fa-regular fa-calendar w-5 text-brand-600"></i>${esc(formatDateRange(t.startDate, t.endDate))}</span>
                    <span><i class="fa-solid fa-user-group w-5 text-brand-600"></i>${esc(t.peopleCount)} чел.</span>
                    <span><i class="fa-solid fa-wallet w-5 text-brand-600"></i>${esc(formatMoney(t.budget))}</span>
                </div>
            </div>
            ${statusBadge(t.status)}
        </div>
        ${interests ? `<div class="mt-3 flex flex-wrap gap-2">${interests}</div>` : ''}
        <div class="mt-4 flex flex-wrap gap-2">${actions.join('')}</div>
        ${ctx.hoursResult?.length ? `<div class="mt-4 rounded-xl bg-slate-50 p-3 text-sm" role="status"><h3 class="font-semibold">Результат проверки часов</h3><ul>${ctx.hoursResult.map(p=>`<li>${esc(p.name)}: ${esc(p.status)}${p.checkedAt ? ' · ' + esc(p.checkedAt.slice(0,10)) : ''}</li>`).join('')}</ul></div>`:''}
    </div>`;
}


function renderAll(ctx) {
    renderHead(ctx);
    renderGeneration(ctx);
    ctx.map.update(ctx.itinerary.days);
    renderItinerary(ctx.el.days, ctx);
    void renderPublicAgenda(ctx);
    renderWeatherScenario(ctx);
    renderBudget(ctx.el.budget, ctx);
    renderMembers(ctx.el.members, ctx).catch(() => {
    });
}

async function handleError(ctx, err) {
    if (!(err instanceof ApiError)) {
        throw err;
    }
    toast(err.message, 'error');
    if (err.status === 409) {
        try {
            await ctx.refresh();
        } catch (e) {
            // экран обновится при следующем действии
        }
    }
}

async function changeStatus(ctx, status) {
    try {
        await patch('/api/v1/trips/' + ctx.id, {status, version: ctx.trip.version});
        toast('Статус обновлен', 'success');
        await ctx.refresh();
    } catch (err) {
        await handleError(ctx, err);
    }
}

function openEditModal(ctx) {
    const t = ctx.trip;
    const m = modal({
        title: 'Изменить поездку',
        body: `
        <form class="space-y-4" novalidate>
            <div>
                <label class="${CLS.label}">Название</label>
                <input name="title" class="${CLS.input}" maxlength="255" value="${esc(t.title)}">
                <p class="mt-1 text-sm text-rose-600" data-error-for="title"></p>
            </div>
            <div class="grid gap-4 sm:grid-cols-2">
                <div>
                    <label class="${CLS.label}">Бюджет на группу, ₽</label>
                    <input name="budget" type="number" min="0" step="100" class="${CLS.input}" value="${esc(Number(t.budget))}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="budget"></p>
                </div>
                <div>
                    <label class="${CLS.label}">Взрослых</label>
                    <input name="adultsCount" type="number" min="1" max="20" step="1" class="${CLS.input}" value="${esc(t.adultsCount)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="adultsCount"></p>
                    <label class="${CLS.label} mt-2">Детей</label>
                    <input name="childrenCount" type="number" min="0" max="19" step="1" class="${CLS.input}" value="${esc(t.childrenCount)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="childrenCount"></p>
                </div>
            </div>
            <p class="hidden rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700" data-form-error></p>
            <button type="submit" class="${CLS.btn} ${CLS.primary} w-full">Сохранить</button>
        </form>`
    });
    const form = m.root.querySelector('form');
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearFieldErrors(form);
        const title = form.title.value.trim();
        const budget = Number(form.budget.value);
        const adults = Number(form.adultsCount.value), children=Number(form.childrenCount.value);

        const problems = [];
        if (!title) {
            problems.push({field: 'title', message: 'Укажи название'});
        }
        if (form.budget.value === '' || Number.isNaN(budget) || budget < 0) {
            problems.push({field: 'budget', message: 'Бюджет не меньше 0'});
        }
        if (!form.adultsCount.value || !Number.isInteger(adults) || adults < 1 || adults > 20) problems.push({field:'adultsCount',message:'От 1 до 20 взрослых'});
        if (form.childrenCount.value === '' || !Number.isInteger(children) || children < 0 || adults+children > 20) problems.push({field:'childrenCount',message:'Всего в группе не больше 20 человек'});
        if (problems.length) {
            showFieldErrors(form, problems);
            return;
        }

        const body = {version: t.version};
        if (title !== t.title) {
            body.title = title;
        }
        if (budget !== Number(t.budget)) {
            body.budget = budget;
        }
        if (adults !== t.adultsCount) body.adultsCount = adults;
        if (children !== t.childrenCount) body.childrenCount = children;
        if (Object.keys(body).length === 1) {
            m.close();
            return;
        }

        const button = form.querySelector('button[type="submit"]');
        setBusy(button, true, 'Сохраняем...');
        try {
            await patch('/api/v1/trips/' + ctx.id, body,{retry:false});
            m.close();
            toast('Поездка обновлена', 'success');
            await ctx.refresh();
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            if (err.status === 409) {
                m.close();
            }
            const rest = showFieldErrors(form, err.details);
            if (err.status === 409) {
                toast(err.message, 'error');
                await ctx.refresh();
            } else if (!err.details.length || rest.length) {
                showFormError(form, err.message);
            }
        } finally {
            setBusy(button, false);
        }
    });
}


async function deleteTrip(ctx) {
    const ok = await confirmDialog('Удалить поездку вместе со всеми данными? Это действие нельзя отменить.',
        {confirmText: 'Удалить', danger: true});
    if (!ok) {
        return;
    }
    try {
        await del('/api/v1/trips/' + ctx.id);
        toast('Поездка удалена', 'success');
        location.hash = '#/trips';
    } catch (err) {
        await handleError(ctx, err);
    }
}

export async function render(container, params) {
    const id = params[0];
    container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">${spinner('Загружаем поездку...')}</section>`;
    const loading=container.firstElementChild;

    const ctx = {id, trip: null, itinerary: null, budget: null, editable: false, generation: null, polling: false, hoursBusy: false, generationError: ''};
    try {
        await loadData(ctx);
    } catch (err) {
        if (!loading?.isConnected) return;
        if (err instanceof ApiError) {
            container.innerHTML = errorPage(err.message);
            return;
        }
        throw err;
    }

    if(!loading?.isConnected) return;
    container.innerHTML = `
    <section class="fade-in mx-auto max-w-6xl px-4 py-8">
        <a href="#/trips" class="text-sm text-slate-500 hover:text-brand-700"><i class="fa-solid fa-arrow-left"></i> Мои поездки</a>
        <div id="head" class="mt-3"></div>
        <div id="gen" class="mt-4"></div>
        <div class="mt-6 grid gap-6 lg:grid-cols-3">
            <div class="space-y-6 lg:col-span-2">
                <div id="map"></div>
                <div id="agenda"></div>
                <div id="days" class="space-y-6"></div>
            </div>
            <aside class="space-y-6">
                <div id="budget"></div>
                <div id="members"></div>
                <div id="weather-scenario"></div>
                <div id="weather-advice-slot"></div>
                <div id="packing-slot"></div>
            </aside>
        </div>
    </section>`;

    ctx.el = {
        head: container.querySelector('#head'),
        gen: container.querySelector('#gen'),
        map: container.querySelector('#map'),
        agenda: container.querySelector('#agenda'),
        weather: container.querySelector('#weather-scenario'),
        days: container.querySelector('#days'),
        budget: container.querySelector('#budget'),
        members: container.querySelector('#members')
    };
    ctx.map = createTripMap(ctx.el.map, ctx.trip);
    ctx.refresh = async () => {
        await loadData(ctx);
        if(ctx.el.gen.isConnected)renderAll(ctx);
    };

    ctx.renderAll=()=>renderAll(ctx);
    initWeatherAdvice(container.querySelector('#weather-advice-slot'), ctx);
    initPacking(container.querySelector('#packing-slot'), ctx);

    ctx.el.head.addEventListener('click', async (event) => {
        const button = event.target.closest('[data-act]');
        if (!button) {
            return;
        }
        if (button.dataset.act === 'more') {
            const menu = button.parentElement.querySelector('[data-menu]');
            if (menu) {
                menu.classList.toggle('hidden');
                if (!menu.classList.contains('hidden')) {
                    const closeAway = (e) => {
                        if (e.target.closest('[data-menu-wrap]')) return;
                        menu.classList.add('hidden');
                        document.removeEventListener('click', closeAway);
                    };
                    document.addEventListener('click', closeAway);
                }
            }
            return;
        }
        // любое действие закрывает меню (например, PDF из «Ещё»)
        ctx.el.head.querySelectorAll('[data-menu]').forEach((m) => m.classList.add('hidden'));
        try {
            switch (button.dataset.act) {
                case 'edit':
                    openEditModal(ctx);
                    break;
                case 'start':
                    await changeStatus(ctx, 'ACTIVE');
                    break;
                case 'finish':
                    await changeStatus(ctx, 'COMPLETED');
                    break;
                case 'cancel':
                    if (await confirmDialog('Отменить поездку? Маршрут станет доступен только для чтения.',
                        {confirmText: 'Отменить поездку', danger: true})) {
                        await changeStatus(ctx, 'CANCELED');
                    }
                    break;
                case 'archive':
                    await post(`/api/v1/trips/${ctx.id}/archive`);
                    toast('Поездка в архиве', 'success');
                    await ctx.refresh();
                    break;
                case 'export':
                    await exportPdf(ctx, button);
                    break;
                case 'ics':
                    await exportIcs(ctx, button);
                    break;
                case 'places':
                    openPlaceSearch(ctx);
                    break;
                case 'logistics':
                    await openLogistics(ctx);
                    break;
                case 'daily':
                    await openDailyPlanning(ctx);
                    break;
                case 'bookings':
                    await openBookings(ctx);
                    break;
                case 'rest-days':
                    openRestModal(ctx);
                    break;
                case 'opening-hours':
                    openHoursModal(ctx);
                    break;
                case 'share':
                    openShareModal(ctx);
                    break;                
                case 'delete':
                    await deleteTrip(ctx);
                    break;
                default:
                    break;
            }
        } catch (err) {
            await handleError(ctx, err);
        }
    });

    ctx.el.gen.addEventListener('click',async event=>{
        const button=event.target.closest('[data-act]');
        if(button)await handleGenerationAction(ctx,button.dataset.act,button);
    });
    initChat(container, ctx);

    renderAll(ctx);

    if (ctx.generation?.active) resumeGeneration(ctx);
}