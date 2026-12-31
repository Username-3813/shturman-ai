import {
    CLS, POINT_TYPES, TRANSPORT_MODES, clearFieldErrors, esc, formatDate, formatMoney, modal, setBusy,
    showFieldErrors, showFormError, toast
} from '../ui.js';
import {ApiError, get, patch} from '../api.js';

const MAX_TRANSPORT_MINUTES = 480;

/** «95» → «1 ч 35 мин», «20» → «20 мин». */
function formatDuration(totalMinutes) {
    if (!totalMinutes || totalMinutes < 60) return (totalMinutes || 0) + ' мин';
    const hours = Math.floor(totalMinutes / 60);
    const rest = totalMinutes % 60;
    return rest === 0 ? `${hours} ч` : `${hours} ч ${rest} мин`;
}

/** Суммарная дорога по участкам между точками дня: минуты и цена на человека. */
function legTotals(points) {
    let minutes = 0, cost = 0, groupCost = 0, legs = 0, missing = 0;
    (points || []).forEach((p) => {
        const leg = p.transportFromPrevious;
        if (leg && leg.mode) {
            legs++;
            minutes += Number(leg.minutes || 0);
            if (leg.cost == null) missing++;
            else if (leg.price?.unit === 'PER_GROUP') groupCost += Number(leg.cost);
            else if (leg.price?.unit === 'PER_PERSON') cost += Number(leg.cost);
            else missing++;
        }
    });
    return {minutes, cost, groupCost, legs, missing};
}

function appendFares(parts, totals) {
    if (totals.cost > 0) parts.push(formatMoney(totals.cost) + ' / чел.');
    if (totals.groupCost > 0) parts.push(formatMoney(totals.groupCost) + ' за группу');
    if (totals.missing) parts.push('Без цены: ' + totals.missing);
}

function transportStrip(point, ctx, index) {
    const leg = point.transportFromPrevious;
    const editable = !!ctx.editable;

    // Полоска дороги: у каждой точки, кроме первой в дне, показываем путь от предыдущей
    if (leg && leg.mode) {
        const mode = TRANSPORT_MODES[leg.mode] || TRANSPORT_MODES.OTHER;
        const parts = [mode.label];
        if (leg.minutes) parts.push(leg.minutes + ' мин');
        if (leg.cost == null) parts.push('Цена неизвестна');
        else parts.push(formatMoney(leg.cost) + (leg.price?.unit === 'PER_GROUP' ? ' за группу' : leg.price?.unit === 'PER_PERSON' ? ' / чел.' : ' (единица не указана)') + priceQualifier(leg.price));
        return `
    <div class="flex items-center gap-2 border-b border-dashed border-slate-200 bg-slate-50/70 px-5 py-2 text-xs text-slate-500">
        <span class="inline-flex h-6 w-6 items-center justify-center rounded-full bg-white text-brand-600 shadow-sm">
            <i class="fa-solid ${mode.icon}"></i></span>
        <span class="font-medium text-slate-600">${esc(parts.join(' · '))}</span>
        ${leg.note ? `<span class="truncate" title="${esc(leg.note)}">— ${esc(leg.note)}</span>` : ''}
        ${editable ? `<button type="button" data-transport-edit="${point.id}"
            class="ml-auto shrink-0 rounded-lg px-2 py-1 text-slate-400 transition hover:bg-white hover:text-brand-600"
            title="Изменить дорогу">
            <i class="fa-solid fa-pen"></i></button>` : ''}
    </div>`;
    }

    // Дорога не указана: у первой точки дня её и не бывает, дальше предлагаем добавить
    if (editable && index > 0) {
        return `
    <div class="flex items-center gap-2 border-b border-dashed border-slate-200 bg-slate-50/40 px-5 py-2 text-xs text-slate-400">
        <span class="inline-flex h-6 w-6 items-center justify-center rounded-full bg-white text-slate-400 shadow-sm">
            <i class="fa-solid fa-route"></i></span>
        <span>Дорога от предыдущей точки не указана</span>
        <button type="button" data-transport-edit="${point.id}"
            class="ml-auto shrink-0 rounded-lg px-2 py-1 font-medium text-brand-600 transition hover:bg-white hover:text-brand-700">
            <i class="fa-solid fa-plus"></i> Указать</button>
    </div>`;
    }
    return '';
}

function transportEditorModal(ctx, pointId) {
    const point = (ctx.itinerary.days || [])
        .flatMap((d) => d.points || [])
        .find((p) => String(p.id) === String(pointId));
    if (!point) {
        toast('Точка не найдена — обнови страницу', 'error');
        return;
    }
    const leg = point.transportFromPrevious;
    const hasLeg = !!(leg && leg.mode);
    const modesHtml = Object.entries(TRANSPORT_MODES)
        .map(([key, value]) => `<option value="${key}" ${hasLeg && leg.mode === key ? 'selected' : ''}>${esc(value.label)}</option>`)
        .join('');

    const m = modal({
        title: 'Дорога от предыдущей точки',
        body: `
        <p class="mb-4 rounded-xl bg-slate-50 px-4 py-3 text-sm text-slate-600">
            Участок пути до точки «${esc(point.name)}». Стоимость входит в бюджет категории «Транспорт».</p>
        <form class="space-y-4" novalidate>
            <div>
                <label class="${CLS.label}">Как добираться</label>
                <select name="mode" class="${CLS.input}" data-mode>
                    <option value="">— не указано (убрать дорогу) —</option>
                    ${modesHtml}
                </select>
            </div>
            <div class="grid gap-4 sm:grid-cols-2" data-leg-fields>
                <div>
                    <label class="${CLS.label}">Время в пути, мин (1–480)</label>
                    <input name="minutes" type="number" min="1" max="${MAX_TRANSPORT_MINUTES}" step="1"
                        class="${CLS.input}" value="${hasLeg && leg.minutes ? esc(leg.minutes) : '15'}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="minutes"></p>
                </div>
                <div>
                    <label class="${CLS.label}">Цена, ₽ (такси и авто за группу, остальное за человека)</label>
                    <input name="cost" type="number" min="0" step="0.01" placeholder="Цена неизвестна" class="${CLS.input}"
                        value="${hasLeg && leg.cost != null ? esc(leg.cost) : ''}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="cost"></p>
                </div>
            </div>
            <div data-leg-fields>
                <label class="${CLS.label}">Подсказка (например, «метро до ст. „Кремлёвская“, потом 5 минут пешком»)</label>
                <input name="note" maxlength="255" class="${CLS.input}" value="${hasLeg && leg.note ? esc(leg.note) : ''}">
                <p class="mt-1 text-sm text-rose-600" data-error-for="note"></p>
            </div>
            <p class="hidden rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700" data-form-error></p>
            <button type="submit" class="${CLS.btn} ${CLS.primary} w-full">Сохранить дорогу</button>
        </form>`
    });

    const form = m.root.querySelector('form');
    const modeSelect = form.querySelector('[data-mode]');
    const legFields = form.querySelectorAll('[data-leg-fields]');
    const syncFields = () => {
        const off = modeSelect.value === '';
        legFields.forEach((el) => el.classList.toggle('hidden', off));
    };
    modeSelect.addEventListener('change', syncFields);
    syncFields();

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearFieldErrors(form);
        const button = form.querySelector('button[type="submit"]');
        const mode = modeSelect.value || null;
        if (!mode) {
            setBusy(button, true, 'Сохраняем...');
            try {
                await patch(`/api/v1/trips/${ctx.id}/points/${pointId}/transport`, {mode: null});
                m.close();
                toast('Дорога убрана', 'success');
                await ctx.refresh();
            } catch (err) {
                await editorError(ctx, err, form, button);
            } finally {
                setBusy(button, false);
            }
            return;
        }

        const minutes = Number(form.minutes.value);
        const cost = form.cost.value === '' ? null : Number(form.cost.value);
        const problems = [];
        if (!Number.isInteger(minutes) || minutes < 1 || minutes > MAX_TRANSPORT_MINUTES) {
            problems.push({field: 'minutes', message: `От 1 до ${MAX_TRANSPORT_MINUTES} минут`});
        }
        if (Number.isNaN(cost) || cost < 0) {
            problems.push({field: 'cost', message: 'Цена не меньше 0'});
        }
        if (problems.length) {
            showFieldErrors(form, problems);
            return;
        }

        const body = {
            mode,
            minutes,
            cost: cost == null ? null : Math.round(cost * 100) / 100,
            note: form.note.value.trim() || null
        };
        setBusy(button, true, 'Сохраняем...');
        try {
            await patch(`/api/v1/trips/${ctx.id}/points/${pointId}/transport`, body);
            m.close();
            toast('Дорога обновлена', 'success');
            await ctx.refresh();
        } catch (err) {
            await editorError(ctx, err, form, button);
        } finally {
            setBusy(button, false);
        }
    });
}

async function editorError(ctx, err, form, button) {
    if (!(err instanceof ApiError)) {
        throw err;
    }
    const rest = showFieldErrors(form, err.details || []);
    if (!err.details || !err.details.length || rest.length) {
        showFormError(form, err.message);
    }
}

function priceQualifier(price) {
    if (!price) return ' (источник не указан)';
    if (price.quality === 'UNKNOWN') return ' (не подтверждено)';
    if (price.source === 'MANUAL') return price.quality === 'APPROXIMATE' ? ' (ручная оценка)' : ' (введено вручную)';
    if (price.quality === 'APPROXIMATE' || price.source === 'ESTIMATE') return ' (оценка)';
    return price.quality === 'CONFIRMED' && price.source ? ' (подтверждено)' : ' (источник не указан)';
}

function pointCard(point, day, showPhotos) {
    const type = POINT_TYPES[point.type] || POINT_TYPES.CUSTOM;
    let time = 'Без времени';
    if (point.startTime) time = point.endTime ? `${point.startTime} - ${point.endTime}` : point.startTime;
    const cost = Number(point.costEstimate);
    let costText = point.costEstimate == null ? 'Цена неизвестна' : `${formatMoney(cost)} ${point.visitPrice?.unit === 'PER_GROUP' ? 'за группу' : point.visitPrice?.unit === 'PER_PERSON' ? 'за взрослого' : '(единица не указана)'}`;
    if (point.costEstimate != null) costText += priceQualifier(point.visitPrice);
    const flags = [[point.requiredPlace,'Обязательное'],[point.pinned,'Закреплено'],[point.visited,'Посещено'],[point.fixedTime,'Время закреплено'],[point.visitBooked,'Бронь посещения'],[point.transportBooked,'Бронь переезда'],[point.manualTransport,'Ручной переезд']].filter(([on])=>on).map(([,label])=>`<span class="rounded-full bg-slate-100 px-2 py-1 text-xs">${esc(label)}</span>`).join('');

    return `
    <div class="flex gap-3 p-4 pb-2">
        <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl ${type.cls}">
            <i class="fa-solid ${type.icon}"></i>
        </div>
        <div class="min-w-0 flex-1">
            <div class="flex flex-wrap items-center gap-x-2 text-xs text-slate-500">
                <span class="font-semibold text-slate-700">${esc(time)}</span>
                <span>${esc(type.label)}</span>
                ${point.source === 'AI' ? '<span class="text-fuchsia-500"><i class="fa-solid fa-wand-magic-sparkles"></i> AI</span>' : ''}
                ${point.dgisId && point.catalogVerifiedAt ? '<span class="text-sky-600"><i class="fa-solid fa-location-dot"></i> ID 2ГИС подтверждён</span>' : '<span>Нет подтверждённого ID 2ГИС</span>'}
            </div>
            <div class="font-semibold leading-snug">${esc(point.name)}</div>
            ${flags ? `<div class="mt-1 flex flex-wrap gap-1">${flags}</div>` : ''}
            ${point.visitPrice?.unit === 'PER_PERSON' && point.visitPrice.childRate == null && !(point.visitPrice.ageRates || []).length && point.costEstimate != null ? '<p class="text-xs text-slate-500">Детский тариф неизвестен</p>' : ''}
            ${point.openingHoursStatus === 'VERIFIED' ? '<p class="mt-1 text-xs text-emerald-700">Часы работы совпадают с посещением</p>' : ''}
            ${point.openingHoursStatus === 'WORKING_HOURS_MISMATCH' ? '<p class="mt-1 text-sm font-medium text-rose-700">Часы работы не совпадают с посещением. Проверь расписание.</p>' : ''}
            ${point.openingHoursStatus === 'DATA_STALE' ? `<p class="mt-1 text-xs text-amber-700">График устарел${point.openingHoursVerifiedAt ? ': ' + esc(point.openingHoursVerifiedAt.slice(0, 10)) : ''}</p>` : ''}
            ${point.dgisId && point.openingHoursStatus === 'OPENING_HOURS_UNKNOWN' ? '<p class="mt-1 text-xs text-slate-500">Часы работы неизвестны</p>' : ''}
            ${point.address ? `<div class="text-sm text-slate-500"><i class="fa-solid fa-location-dot text-slate-400"></i> ${esc(point.address)}</div>` : ''}
            ${point.description ? `<p class="mt-1 text-sm text-slate-600">${esc(point.description)}</p>` : ''}
            <div class="mt-1 flex items-center gap-3">
                <span class="text-sm font-medium text-slate-700">${esc(costText)}</span>
                ${showPhotos ? `<button type="button" data-photos="${point.id}" class="text-sm font-medium text-brand-600 transition hover:text-brand-700 disabled:opacity-50">
                    <i class="fa-solid fa-camera"></i> Фото из 2ГИС
                </button>` : ''}
            </div>
        </div>
    </div>
    <div data-photo-strip="${point.id}" class="hidden px-4 pb-4">
        <div data-photo-grid class="grid grid-cols-3 gap-2 sm:grid-cols-4"></div>
    </div>`;
}

function weatherIcon(code) {
    if (code == null) return 'fa-cloud';
    if (code === 0) return 'fa-sun';
    if (code >= 1 && code <= 2) return 'fa-cloud-sun';
    if (code === 3) return 'fa-cloud';
    if (code === 45 || code === 48) return 'fa-smog';
    if (code >= 51 && code <= 57) return 'fa-cloud-rain';
    if (code >= 61 && code <= 67) return 'fa-cloud-showers-heavy';
    if (code >= 71 && code <= 77) return 'fa-snowflake';
    if (code >= 80 && code <= 82) return 'fa-cloud-showers-heavy';
    if (code >= 85 && code <= 86) return 'fa-snowflake';
    if (code >= 95) return 'fa-cloud-bolt';
    return 'fa-cloud';
}

function weatherBlock(weather) {
    if (!weather) return '';
    const icon = weatherIcon(weather.weatherCode);
    let parts = [];
    if (weather.temperatureMin != null && weather.temperatureMax != null)
        parts.push(`${weather.temperatureMin}…${weather.temperatureMax} °C`);
    if (weather.precipitationProb != null && weather.precipitationProb > 0)
        parts.push(`осадки ${weather.precipitationProb}%`);
    if (weather.windSpeedMax != null)
        parts.push(`ветер до ${weather.windSpeedMax} км/ч`);
    const sourceLabel = weather.source === 'LIVE'
        ? '<span class="text-emerald-600" title="Актуальный прогноз"><i class="fa-solid fa-circle text-[6px] align-middle"></i> live</span>'
        : (weather.source ? `<span class="text-slate-400" title="Сохранённый снимок при генерации">${esc(weather.source.toLowerCase())}</span>` : '');
    return `
    <div class="flex items-center gap-3 border-b border-slate-100 bg-sky-50/50 px-5 py-3 text-sm">
        <i class="fa-solid ${icon} text-xl text-sky-600"></i>
        <div class="flex-1">
            <div class="font-medium text-slate-700">${esc(weather.description || 'Погода')}</div>
            <div class="text-xs text-slate-500">${parts.map(esc).join(' · ')}</div>
        </div>
        ${sourceLabel}
    </div>`;
}

/** Полоска «в пути за день»: время и цена всех переездов дня. */
function dayTransportBadge(points) {
    const totals = legTotals(points);
    if (!totals.legs) return '';
    const parts = [`В пути ${formatDuration(totals.minutes)}`];
    appendFares(parts, totals);
    return `<span class="rounded-full bg-white/15 px-3 py-1 text-xs font-medium text-white" title="Суммарная дорога между точками дня">
        <i class="fa-solid fa-route"></i> ${esc(parts.join(' · '))}</span>`;
}

/** Итог по дороге на всю поездку — тонкая полоска над днями. */
function tripTransportSummary(days) {
    const totals = (days || []).reduce((acc, d) => {
        const t = legTotals(d.points);
        return {minutes: acc.minutes + t.minutes, cost: acc.cost + t.cost, missing: acc.missing + t.missing, groupCost: acc.groupCost + t.groupCost, legs: acc.legs + t.legs};
    }, {minutes: 0, cost: 0, groupCost: 0, legs: 0, missing: 0});
    if (!totals.legs) return '';
    const parts = [`Дорога на поездку: ${formatDuration(totals.minutes)} в пути`];
    appendFares(parts, totals);
    return `
    <div class="flex flex-wrap items-center gap-2 rounded-2xl border border-brand-100 bg-brand-50/60 px-5 py-3 text-sm text-brand-800">
        <i class="fa-solid fa-route text-brand-600"></i>
        <span class="font-medium">${esc(parts.join(' · '))}</span>
        <span class="text-xs text-brand-700/70">(${totals.legs} переезд${totals.legs === 1 ? '' : totals.legs < 5 ? 'а' : 'ов'})</span>
    </div>`;
}

function daySection(day, ctx, showPhotos) {
    const pointsHtml = day.points.length
        ? day.points.map((p, index) => transportStrip(p, ctx, index) + pointCard(p, day, showPhotos && !!p.dgisId && !!p.catalogVerifiedAt)).join('')
        : day.restDay ? '<div class="p-5 text-sm text-slate-500">День отдыха, посещения не запланированы.</div>' : '<div class="p-5 text-sm text-slate-500">В этот день нет запланированных посещений.</div>';
    return `
    <section class="${CLS.card} overflow-hidden">
        <div class="flex flex-wrap items-center justify-between gap-2 bg-gradient-to-r from-brand-600 to-fuchsia-500 px-5 py-3 text-white">
            <div>
                <div class="text-xs uppercase tracking-wide text-white/80">День ${esc(day.dayNumber)}, ${esc(formatDate(day.date))}</div>
                <div class="font-semibold">${esc(day.title || 'Без названия')}</div>
            </div>
            ${dayTransportBadge(day.points)}
        </div>
        ${day.summary ? `<p class="border-b border-slate-100 px-5 py-3 text-sm text-slate-600">${esc(day.summary)}</p>` : ''}
        ${weatherBlock(day.weather)}
        <div class="divide-y divide-slate-100">${pointsHtml}</div>
    </section>`;
}

function bindPhotoLoader(root, tripId) {
    if (root.dataset.photosBound) return;
    root.dataset.photosBound = '1';
    root.addEventListener('click', async (event) => {
        const button = event.target.closest('[data-photos]');
        if (!button) return;
        const pointId = button.dataset.photos;
        const strip = root.querySelector(`[data-photo-strip="${pointId}"]`);
        if (!strip) return;
        if (!strip.classList.contains('hidden')) {
            strip.classList.add('hidden');
            return;
        }
        const grid = strip.querySelector('[data-photo-grid]');
        if (!strip.dataset.loaded) {
            button.disabled = true;
            grid.innerHTML = `<div class="col-span-full py-2 text-sm text-slate-500">
                <i class="fa-solid fa-circle-notch fa-spin"></i> Загружаем фото...</div>`;
            try {
                const response = await get(`/api/v1/trips/${tripId}/points/${pointId}/photos`);
                const photos = (response && response.photos) || [];
                grid.innerHTML = photos.length
                    ? photos.map((url) => `<a href="${esc(url)}" target="_blank" rel="noopener">\
                        <img src="${esc(url)}" alt="Фото точки" loading="lazy" \
                        class="h-24 w-full rounded-lg border border-slate-200 object-cover" \
                        onerror="this.parentElement.remove()"></a>`).join('')
                    : `<div class="col-span-full py-2 text-sm text-slate-500">
                        Фото не нашлись — в 2ГИС нет снимков для этого места.</div>`;
                strip.dataset.loaded = '1';
            } catch (err) {
                grid.innerHTML = '';
                toast(err instanceof Error && err.message ? err.message : 'Не удалось загрузить фото', 'error');
            } finally {
                button.disabled = false;
            }
        }
        strip.classList.remove('hidden');
    });
}

function bindTransportEditor(root, ctx) {
    if (root.dataset.transportBound) return;
    root.dataset.transportBound = '1';
    root.addEventListener('click', (event) => {
        const button = event.target.closest('[data-transport-edit]');
        if (!button || !ctx.editable) return;
        transportEditorModal(ctx, button.dataset.transportEdit);
    });
}

export function renderItinerary(root, ctx) {
    const it = ctx.itinerary;
    const showPhotos = ctx.id != null;
    const warnings = (it.warnings || []).length ? `
        <div class="rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-800">
            <div class="mb-1 font-semibold"><i class="fa-solid fa-triangle-exclamation"></i> Предупреждения</div>
            <ul class="list-disc space-y-1 pl-5">${it.warnings.map((w) => `<li>${esc(w)}</li>`).join('')}</ul>
        </div>` : '';

    const tripSummary = tripTransportSummary(it.days);
    const days = it.days.length
        ? it.days.map((d) => daySection(d, ctx, showPhotos)).join('')
        : `<div class="${CLS.card} p-10 text-center text-slate-500">
            <i class="fa-solid fa-route mb-3 text-3xl text-slate-300"></i>
            <p>Маршрута пока нет. Составь его с помощью AI.</p></div>`;

    root.innerHTML = warnings + tripSummary + `<div class="space-y-6">${days}</div>`;
    if (showPhotos) {
        bindPhotoLoader(root, ctx.id);
    }
    bindTransportEditor(root, ctx);
}
