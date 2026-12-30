import {ApiError, get, post} from '../api.js';
import {CLS, esc, modal, setBusy, toast} from '../ui.js';

function rubricChips(rubrics) {
    if (!rubrics || !rubrics.length) return '';
    return `<div class="mt-1 flex flex-wrap gap-1">${rubrics.slice(0, 3).map((r) =>
        `<span class="rounded-full bg-slate-100 px-2 py-0.5 text-xs text-slate-600">${esc(r)}</span>`).join('')}</div>`;
}

function ratingStars(rating) {
    if (rating == null) return '';
    const value = Number(rating);
    return `<span class="inline-flex items-center gap-1 text-sm font-semibold text-amber-500" title="Рейтинг 2ГИС">
        <i class="fa-solid fa-star"></i>${value.toFixed(1)}</span>`;
}

function placeCard(place, dayOptions) {
    const photo = place.photos && place.photos.length
        ? `<img src="${esc(place.photos[0])}" alt="" loading="lazy" class="h-20 w-20 shrink-0 rounded-xl border border-slate-200 object-cover"
               onerror="this.style.display='none'">`
        : `<div class="flex h-20 w-20 shrink-0 items-center justify-center rounded-xl bg-slate-100 text-slate-300">
               <i class="fa-solid fa-image text-2xl"></i></div>`;
    const payload = esc(JSON.stringify({externalId: place.id || ''}));
    return `
    <div data-card class="flex gap-3 rounded-2xl border border-slate-100 bg-white p-3 shadow-sm">
        ${photo}
        <div class="min-w-0 flex-1">
            <div class="flex items-start justify-between gap-2">
                <div class="min-w-0">
                    <div class="font-semibold leading-snug">${esc(place.name)}</div>
                    ${place.address ? `<div class="text-sm text-slate-500"><i class="fa-solid fa-location-dot text-slate-400"></i> ${esc(place.address)}</div>` : ''}
                    <div class="mt-0.5 flex items-center gap-2">${ratingStars(place.rating)}
                        ${place.reviewsCount != null ? `<span class="text-xs text-slate-400">${esc(place.reviewsCount)} отзывов</span>` : ''}</div>
                    ${rubricChips(place.rubrics)}
                </div>
            </div>
            <div class="mt-2 flex flex-wrap gap-2 text-sm">
                <label class="flex items-center gap-1">Начало
                    <input data-start type="time" step="60" required class="rounded-lg border border-slate-300 px-2 py-1">
                </label>
                <label class="flex items-center gap-1">Конец
                    <input data-end type="time" step="60" required class="rounded-lg border border-slate-300 px-2 py-1">
                </label>
            </div>
            <div class="mt-2 flex flex-col gap-1 text-xs text-slate-600">
                <label><input data-hours type="checkbox"> Согласен добавить при неизвестных часах работы</label>
                <label><input data-revisit type="checkbox"> Хочу повторно посетить место, если уже был здесь</label>
            </div>
            <div class="mt-2 flex items-center gap-2">
                <select data-day-select class="grow rounded-lg border border-slate-300 bg-white px-2 py-1.5 text-sm text-slate-700">
                    ${dayOptions}
                </select>
                <button type="button" data-add data-place="${payload}" class="${CLS.btn} ${CLS.primary} px-3 py-1.5 text-sm">
                    <i class="fa-solid fa-plus"></i> Добавить</button>
            </div>
        </div>
    </div>`;
}

function emptyState(city) {
    return `<div class="py-8 text-center text-sm text-slate-500">
        <i class="fa-solid fa-magnifying-glass-location mb-3 text-3xl text-slate-300"></i>
        <p>Введи запрос — найдём места в ${esc(city)} через 2ГИС.<br>
        Рейтинг, адрес и фото подтянутся автоматически, место можно добавить в любой день маршрута.</p>
    </div>`;
}

export function openPlaceSearch(ctx) {
    if (!ctx.itinerary.days.length) {
        toast('Сначала составь маршрут, чтобы было куда добавлять места', 'info');
        return;
    }
    // Помним последний выбранный день — при добавлении нескольких мест подряд не надо каждый раз переключать
    const dayKey = 'tp.lastday.' + ctx.id;
    let lastDayId = null;
    try { lastDayId = localStorage.getItem(dayKey); } catch (e) { /* без localStorage */ }
    if (lastDayId && !ctx.itinerary.days.some((d) => String(d.id) === String(lastDayId))) {
        lastDayId = null;
    }
    const dayOptions = ctx.itinerary.days.map((d) =>
        `<option value="${d.id}" ${lastDayId && String(d.id) === String(lastDayId) ? 'selected' : ''}>День ${d.dayNumber}${d.title ? ' — ' + esc(d.title) : ''}</option>`).join('');

    const m = modal({
        title: 'Места 2ГИС',
        wide: true,
        body: `
        <form data-search class="flex gap-2" novalidate>
            <input name="q" class="${CLS.input}" placeholder="Например: музей, кофейня, парк" maxlength="120" autocomplete="off">
            <button type="submit" class="${CLS.btn} ${CLS.primary} shrink-0">Найти</button>
        </form>
        <p class="mt-2 text-xs text-slate-400">Поиск вокруг ${esc(ctx.trip.city)}, до 12 результатов. Источник — Places API 2ГИС.</p>
        <div data-results class="mt-4 max-h-[55vh] space-y-3 overflow-y-auto pr-1">${emptyState(ctx.trip.city)}</div>`
    });

    let expectedRouteVersion = ctx.trip.version;
    let adding = false;
    const results = m.root.querySelector('[data-results]');
    const form = m.root.querySelector('[data-search]');

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        const query = form.q.value.trim();
        if (query.length < 2) {
            toast('Введи минимум 2 символа', 'error');
            return;
        }
        results.innerHTML = `<div class="py-8 text-center text-slate-500">
            <i class="fa-solid fa-circle-notch fa-spin mb-3 text-2xl text-brand-600"></i>
            <p class="text-sm">Ищем «${esc(query)}» через 2ГИС...</p></div>`;
        try {
            const places = await get(`/api/v1/trips/${ctx.id}/places?q=${encodeURIComponent(query)}`);
            if (!places.length) {
                results.innerHTML = `<div class="py-8 text-center text-sm text-slate-500">
                    <i class="fa-regular fa-face-frown mb-2 text-2xl text-slate-300"></i>
                    <p>Ничего не нашлось. Попробуй другой запрос.</p></div>`;
                return;
            }
            results.innerHTML = places.map((p) => placeCard(p, dayOptions)).join('');
        } catch (err) {
            results.innerHTML = emptyState(ctx.trip.city);
            if (err instanceof ApiError) {
                toast(err.message, 'error');
            } else {
                throw err;
            }
        }
    });

    results.addEventListener('click', async (event) => {
        const button = event.target.closest('[data-add]');
        if (!button || adding || button.disabled) return;
        const card = button.closest('[data-card]');
        const dayId = card.querySelector('[data-day-select]').value;
        let payload;
        try {
            payload = JSON.parse(button.dataset.place);
        } catch (e) {
            toast('Не удалось прочитать данные места', 'error');
            return;
        }
        payload.startTime = card.querySelector('[data-start]').value;
        payload.endTime = card.querySelector('[data-end]').value;
        payload.expectedRouteVersion = expectedRouteVersion;
        payload.allowUnverifiedHours = card.querySelector('[data-hours]').checked;
        payload.allowRevisit = card.querySelector('[data-revisit]').checked;
        if (!payload.externalId || !payload.startTime || !payload.endTime || payload.startTime >= payload.endTime) {
            toast('Выбери подтверждённое место и укажи начало и конец посещения', 'error');
            return;
        }
        adding = true;
        setBusy(button, true, 'Добавляем...');
        try {
            const result = await post(`/api/v1/trips/${ctx.id}/days/${dayId}/places`, payload);
            expectedRouteVersion = result.routeVersion;
            if (result.warnings?.includes('OPENING_HOURS_UNVERIFIED')) {
                toast('Часы работы не подтверждены. Проверь их перед поездкой.', 'info');
            }
            if (result.warnings?.includes('TRANSPORT_ESTIMATED')) {
                toast('Время новых переездов оценочное, цена пока неизвестна.', 'info');
            }
            const day = ctx.itinerary.days.find((d) => String(d.id) === String(dayId));
            try { localStorage.setItem(dayKey, String(dayId)); } catch (e) { /* без localStorage */ }
            toast(day ? `Добавлено в День ${day.dayNumber}${day.title ? ' — ' + day.title : ''}` : 'Место добавлено в маршрут', 'success');
            button.disabled = true;
            button.innerHTML = '<i class="fa-solid fa-check"></i> Добавлено';
            await ctx.refresh().catch(() => {});
        } catch (err) {
            setBusy(button, false);
            if (err instanceof ApiError) {
                toast(err.message, 'error');
            } else {
                throw err;
            }
        } finally {
            adding = false;
        }
    });
}
