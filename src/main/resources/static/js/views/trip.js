import {ApiError, del, get, patch, post} from '../api.js';
import {
    CLS, clearFieldErrors, confirmDialog, esc, formatDateRange, formatMoney, modal,
    setBusy, showFieldErrors, showFormError, sleep, spinner, statusBadge, toast
} from '../ui.js';
import {renderItinerary} from './trip-itinerary.js';
import {renderBudget} from './trip-panels.js';
import {initPacking} from './trip-packing.js';
import {initWeatherAdvice} from './weather-advice.js';
import {initChat} from './chat.js';
import {renderMembers} from './trip-members.js';
import {idempotencyKey} from './idempotency.js';
import {exportPdf, exportIcs} from './export.js';
import {openShareModal} from './share.js';
import {createTripMap} from './trip-map.js';
import {openPlaceSearch} from './places.js';

const EDITABLE = ['DRAFT', 'PLANNING', 'READY', 'ACTIVE'];
// Четыре режима темпа (ТЗ 0.4, ГТ-050)
const PACES = {
    SLOW: 'Спокойный (3–5 основных мест в день)',
    MODERATE: 'Умеренный (5–7 основных мест в день)',
    INTENSE: 'Насыщенный (7–10 основных мест в день)',
    INDIVIDUAL: 'Индивидуальный (задаёшь сам)'
};
const JOB_FINAL = ['SUCCEEDED', 'PARTIAL', 'FAILED', 'DEAD'];
let pollToken = 0;

function errorPage(message) {
    return `<section class="mx-auto max-w-4xl px-4 py-10">
        <p class="rounded-xl bg-rose-50 px-4 py-3 text-rose-700">${esc(message)}</p>
        <a href="#/trips" class="${CLS.btn} ${CLS.ghost} mt-4">К списку поездок</a></section>`;
}

async function loadData(ctx) {
    const base = '/api/v1/trips/' + ctx.id;
    const [trip, itinerary, budget] = await Promise.all([
        get(base), get(base + '/itinerary'), get(base + '/budget')
    ]);
    ctx.trip = trip;
    ctx.itinerary = itinerary;
    ctx.budget = budget;
    ctx.owner = trip.myRole === 'OWNER';
    ctx.editable = ctx.owner && EDITABLE.includes(trip.status);
    ctx.openingHours = null;
    if (ctx.editable && itinerary.days.length) {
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
    if (ctx.owner && t.status === 'READY') {
        primary.push(actionButton('start', 'fa-solid fa-play', 'Начать поездку', CLS.primary));
    }
    if (ctx.owner && t.status === 'ACTIVE') {
        primary.push(actionButton('finish', 'fa-solid fa-flag-checkered', 'Завершить', CLS.primary));
    }
    if (ctx.editable) {
        primary.push(actionButton('places', 'fa-solid fa-magnifying-glass-location', 'Места 2ГИС', CLS.ghost));
        if (ctx.openingHours?.points?.length)
            primary.push(actionButton('opening-hours', 'fa-regular fa-clock', 'Проверить часы работы', CLS.ghost));
    }
    if (ctx.owner) menu.push(menuItem('export', 'fa-solid fa-file-pdf', 'Экспорт в PDF'));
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
    </div>`;
}

function jobBanner(job) {
    if (!job) {
        return '';
    }
    const lines = (text) => String(text || '').split('; ').filter(Boolean)
        .map((line) => `<li>${esc(line)}</li>`).join('');
    const dismiss = '<button data-act="dismiss-job" class="text-sm underline">Скрыть</button>';
    if (job.status === 'FAILED' || job.status === 'DEAD') {
        return `<div class="mb-3 rounded-xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">
            <div class="mb-1 flex items-center justify-between font-semibold">
                <span><i class="fa-solid fa-circle-xmark"></i> Не удалось составить маршрут</span>${dismiss}</div>
            <p>${esc(job.errorMessage || 'Неизвестная ошибка')}</p></div>`;
    }
    if (job.status === 'PARTIAL') {
        return `<div class="mb-3 rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-800">
            <div class="mb-1 flex items-center justify-between font-semibold">
                <span><i class="fa-solid fa-triangle-exclamation"></i> Маршрут готов, но часть данных пришлось отбросить</span>${dismiss}</div>
            <ul class="list-disc space-y-1 pl-5">${lines(job.errorMessage)}</ul></div>`;
    }
    return `<div class="mb-3 rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-800">
        <div class="flex items-center justify-between font-semibold">
            <span><i class="fa-solid fa-circle-check"></i> Маршрут готов</span>${dismiss}</div></div>`;
}

function renderGen(ctx) {
    if (ctx.jobActive) {
        return;
    }
    const banner = jobBanner(ctx.lastJob);
    if (!ctx.editable) {
        ctx.el.gen.innerHTML = banner;
        return;
    }
    const hasDays = ctx.itinerary.days.length > 0;
    const body = hasDays
        ? `<div class="flex flex-wrap items-center justify-between gap-3 ${CLS.card} px-5 py-3">
                <span class="text-sm text-slate-600">Не подходит план? AI составит новый вариант.</span>
                <button data-act="generate" class="${CLS.btn} ${CLS.ghost} py-2"><i class="fa-solid fa-rotate"></i> Составить заново</button>
            </div>`
        : `<div class="rounded-2xl bg-gradient-to-r from-brand-600 to-fuchsia-500 p-6 text-white shadow-lg">
                <div class="flex flex-wrap items-center justify-between gap-4">
                    <div>
                        <div class="text-lg font-bold"><i class="fa-solid fa-wand-magic-sparkles"></i> Составить маршрут с AI</div>
                        <p class="mt-1 text-white/85">Заполним все дни поездки и посчитаем бюджет на группу.</p>
                    </div>
                    <button data-act="generate" class="${CLS.btn} bg-white py-3 text-brand-700 hover:bg-white/90">Составить маршрут</button>
                </div>
            </div>`;
    ctx.el.gen.innerHTML = banner + body;
}

function renderAll(ctx) {
    renderHead(ctx);
    renderGen(ctx);
    ctx.map.update(ctx.itinerary.days);
    renderItinerary(ctx.el.days, ctx);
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
                    <label class="${CLS.label}">Человек</label>
                    <input name="peopleCount" type="number" min="1" max="20" class="${CLS.input}" value="${esc(t.peopleCount)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="peopleCount"></p>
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
        const people = Number(form.peopleCount.value);

        const problems = [];
        if (!title) {
            problems.push({field: 'title', message: 'Укажи название'});
        }
        if (form.budget.value === '' || Number.isNaN(budget) || budget < 0) {
            problems.push({field: 'budget', message: 'Бюджет не меньше 0'});
        }
        if (!Number.isInteger(people) || people < 1 || people > 20) {
            problems.push({field: 'peopleCount', message: 'От 1 до 20 человек'});
        }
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
        if (people !== t.peopleCount) {
            body.peopleCount = people;
        }
        if (Object.keys(body).length === 1) {
            m.close();
            return;
        }

        const button = form.querySelector('button[type="submit"]');
        setBusy(button, true, 'Сохраняем...');
        try {
            await patch('/api/v1/trips/' + ctx.id, body);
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

function renderJobProgress(ctx, job, startedAt) {
    const seconds = Math.round((Date.now() - startedAt) / 1000);
    const text = job.status === 'PENDING' ? 'Задача в очереди' : 'AI составляет маршрут';
    ctx.el.gen.innerHTML = `
    <div class="${CLS.card} p-5">
        <div class="flex items-center gap-4">
            <i class="fa-solid fa-circle-notch fa-spin text-2xl text-brand-600"></i>
            <div>
                <div class="font-semibold">${esc(text)}...</div>
                <div class="text-sm text-slate-500">Прошло ${esc(seconds)} сек. Страницу можно не закрывать, результат появится сам.</div>
            </div>
        </div>
    </div>`;
}

async function pollJob(ctx, jobId) {
    const key = 'tp.job.' + ctx.id;
    sessionStorage.setItem(key, String(jobId));
    const token = ++pollToken;
    const startedAt = Date.now();
    ctx.jobActive = true;
    ctx.lastJob = null;

    try {
        while (token === pollToken && location.hash === '#/trips/' + ctx.id) {
            let job;
            try {
                job = await get('/api/v1/itinerary/jobs/' + jobId);
            } catch (err) {
                if (err instanceof ApiError) {
                    sessionStorage.removeItem(key);
                    ctx.jobActive = false;
                    renderGen(ctx);
                    toast(err.message, 'error');
                    return;
                }
                throw err;
            }

            if (JOB_FINAL.includes(job.status)) {
                sessionStorage.removeItem(key);
                ctx.jobActive = false;
                ctx.lastJob = job;
                await ctx.refresh();
                return;
            }
            renderJobProgress(ctx, job, startedAt);

            if (Date.now() - startedAt > 180000) {
                sessionStorage.removeItem(key);
                ctx.jobActive = false;
                renderGen(ctx);
                toast('Генерация идет слишком долго. Обнови страницу позже', 'error');
                return;
            }
            await sleep(2000);
        }
    } finally {
        if (token === pollToken) {
            ctx.jobActive = false;
        }
    }
}

function openGenerateModal(ctx) {
    const hasDays = ctx.itinerary.days.length > 0;
    let prefs = {};
    try {
        prefs = JSON.parse(localStorage.getItem('tp.prefs.' + ctx.id)) || {};
    } catch (e) {
        prefs = {};
    }
    const m = modal({
        title: hasDays ? 'Составить маршрут заново' : 'Составить маршрут',
        body: `
        <form class="space-y-4" novalidate>
            ${hasDays ? `<p class="rounded-xl bg-amber-50 px-4 py-3 text-sm text-amber-800">
                Текущие дни и точки будут заменены новым маршрутом. Если AI не справится, старый маршрут сохранится.</p>` : ''}
            <div>
                <label class="${CLS.label}">Темп поездки (ТЗ 0.4)</label>
                <select name="pace" id="pace-select" class="${CLS.input}">
                    ${Object.entries(PACES).map(([k, v]) => `<option value="${k}" ${k === 'MODERATE' ? 'selected' : ''}>${esc(v)}</option>`).join('')}
                </select>
            </div>
            <div id="pace-individual" class="hidden grid grid-cols-1 gap-3 rounded-xl bg-slate-50 p-4 sm:grid-cols-3">
                <div>
                    <label class="${CLS.label}">Мест в день (1–14)</label>
                    <input name="maxPointsPerDay" type="number" min="1" max="14" class="${CLS.input}" value="6">
                </div>
                <div>
                    <label class="${CLS.label}">Пауза, мин (0–60)</label>
                    <input name="bufferMinutes" type="number" min="0" max="60" class="${CLS.input}" value="10">
                </div>
                <div>
                    <label class="${CLS.label}">Макс. переезд, мин (5–120)</label>
                    <input name="maxTransferMinutes" type="number" min="5" max="120" class="${CLS.input}" value="45">
                </div>
            </div>
            <label class="flex items-center gap-2 text-slate-700">
                <input type="checkbox" name="withChildren" class="h-4 w-4 rounded border-slate-300" ${prefs.withChildren ? 'checked' : ''}>
                Поездка с детьми
            </label>
            <p class="hidden rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700" data-form-error></p>
            <button type="submit" class="${CLS.btn} ${CLS.primary} w-full"><i class="fa-solid fa-wand-magic-sparkles"></i> Составить</button>
        </form>`
    });
    const form = m.root.querySelector('form');
    const paceSelect = m.root.querySelector('#pace-select');
    const individualBox = m.root.querySelector('#pace-individual');
    paceSelect.addEventListener('change', () => {
        individualBox.classList.toggle('hidden', paceSelect.value !== 'INDIVIDUAL');
    });
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearFieldErrors(form);
        const button = form.querySelector('button[type="submit"]');
        setBusy(button, true, 'Запускаем...');
        try {
            const preferences = {pace: form.pace.value, withChildren: form.withChildren.checked};
            const body = {
                regenerate: hasDays,
                // Согласие на изменение (ТЗ 0.6, ГТ-039): подтверждаем актуальную версию
                expectedRouteVersion: hasDays ? ctx.trip.version : null,
                preferences
            };
            if (form.pace.value === 'INDIVIDUAL') {
                preferences.paceSettings = {
                    maxPointsPerDay: Number(form.maxPointsPerDay.value) || 6,
                    bufferMinutes: Number(form.bufferMinutes.value) || 0,
                    maxTransferMinutes: Number(form.maxTransferMinutes.value) || 45
                };
            }
            const job = await post(`/api/v1/trips/${ctx.id}/itinerary/generate`, body,
                {headers: {'Idempotency-Key': idempotencyKey()}});
            m.close();
            setBusy(button, false);
            const polling = pollJob(ctx, job.jobId);
            ctx.refresh().catch(() => {
            });
            await polling;
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            showFormError(form, err.message);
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

    const ctx = {id, trip: null, itinerary: null, budget: null, editable: false, jobActive: false, lastJob: null};
    try {
        await loadData(ctx);
    } catch (err) {
        if (err instanceof ApiError) {
            container.innerHTML = errorPage(err.message);
            return;
        }
        throw err;
    }

    container.innerHTML = `
    <section class="fade-in mx-auto max-w-6xl px-4 py-8">
        <a href="#/trips" class="text-sm text-slate-500 hover:text-brand-700"><i class="fa-solid fa-arrow-left"></i> Мои поездки</a>
        <div id="head" class="mt-3"></div>
        <div id="gen" class="mt-4"></div>
        <div class="mt-6 grid gap-6 lg:grid-cols-3">
            <div class="space-y-6 lg:col-span-2">
                <div id="map"></div>
                <div id="days" class="space-y-6"></div>
            </div>
            <aside class="space-y-6">
                <div id="budget"></div>
                <div id="members"></div>
                <div id="weather-advice-slot"></div>
                <div id="packing-slot"></div>
            </aside>
        </div>
    </section>`;

    ctx.el = {
        head: container.querySelector('#head'),
        gen: container.querySelector('#gen'),
        map: container.querySelector('#map'),
        days: container.querySelector('#days'),
        budget: container.querySelector('#budget'),
        members: container.querySelector('#members')
    };
    ctx.map = createTripMap(ctx.el.map, ctx.trip);
    ctx.refresh = async () => {
        await loadData(ctx);
        renderAll(ctx);
    };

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
                case 'opening-hours': {
                    const proposal = ctx.openingHours;
                    const chosen = (proposal?.points || []).slice(0, proposal?.maxPoints || 6);
                    if (!chosen.length) break;
                    if (!await confirmDialog('Уточнить часы работы: ' + chosen.map(p => p.name).join(', ')
                        + '? Будут использованы запросы 2ГИС (до ' + chosen.length + '). Посещения и брони не изменятся.',
                        {confirmText: 'Проверить'})) break;
                    setBusy(button, true);
                    try {
                        const result = await post('/api/v1/trips/' + ctx.id + '/opening-hours/refresh',
                            {expectedRouteVersion: proposal.routeVersion, pointIds: chosen.map(p => p.pointId), confirm: true});
                        const stale = result.points.filter(p => p.status.startsWith('DATA_STALE')).length;
                        const mismatch = result.points.filter(p => p.status === 'WORKING_HOURS_MISMATCH').length;
                        toast('Часы проверены. Несовпадений: ' + mismatch + '. Не обновлено: ' + stale + '.',
                            stale || mismatch ? 'warning' : 'success');
                        await ctx.refresh();
                    } finally {setBusy(button, false);}
                    break;
                }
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

    ctx.el.gen.addEventListener('click', (event) => {
        const button = event.target.closest('[data-act]');
        if (!button) {
            return;
        }
        if (button.dataset.act === 'generate') {
            openGenerateModal(ctx);
        } else if (button.dataset.act === 'dismiss-job') {
            ctx.lastJob = null;
            renderGen(ctx);
        }
    });

    initChat(container, ctx);

    renderAll(ctx);

    const savedJob = sessionStorage.getItem('tp.job.' + id);
    if (savedJob) {
        pollJob(ctx, Number(savedJob));
    }
}