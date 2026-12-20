import {ApiError, get} from '../api.js';
import {CLS, esc, formatDateRange, spinner, statusBadge} from '../ui.js';
import {renderItinerary} from './trip-itinerary.js';
import {renderBudget} from './trip-panels.js';
import {createTripMap} from './trip-map.js';

function unavailable(message) {
    return `<section class="mx-auto max-w-md px-4 py-24 text-center">
        <div class="text-5xl text-slate-300"><i class="fa-solid fa-link-slash"></i></div>
        <h1 class="mt-4 text-xl font-bold">Ссылка недействительна</h1>
        <p class="mt-2 text-slate-500">${esc(message)}</p>
        <a href="/" class="${CLS.btn} ${CLS.primary} mt-6">Открыть Штурман AI</a></section>`;
}

export async function renderGuest(container, token) {
    container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">${spinner('Открываем маршрут...')}</section>`;

    let data;
    try {
        data = await get('/api/v1/share/' + encodeURIComponent(token), {auth: false});
    } catch (err) {
        if (err instanceof ApiError) {
            container.innerHTML = unavailable(err.status === 404
                ? 'Ссылка не найдена, отозвана или срок ее действия истек.' : err.message);
            return;
        }
        throw err;
    }

    document.title = data.title + ' — Штурман AI';
    const interests = (data.interests || [])
        .map((i) => `<span class="rounded-full bg-brand-50 px-3 py-1 text-sm text-brand-700">${esc(i)}</span>`).join('');

    container.innerHTML = `
    <section class="fade-in mx-auto max-w-6xl px-4 py-8">
        <div class="${CLS.card} p-5 sm:p-6">
            <div class="flex flex-wrap items-start justify-between gap-3">
                <div>
                    <p class="mb-1 text-xs font-semibold uppercase tracking-wide text-fuchsia-600">
                        <i class="fa-regular fa-eye"></i> Режим просмотра
                    </p>
                    <h1 class="text-2xl font-bold">${esc(data.title)}</h1>
                    <div class="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-sm text-slate-600">
                        <span><i class="fa-solid fa-location-dot w-5 text-brand-600"></i>${esc(data.city)}</span>
                        <span><i class="fa-regular fa-calendar w-5 text-brand-600"></i>${esc(formatDateRange(data.startDate, data.endDate))}</span>
                        <span><i class="fa-solid fa-user-group w-5 text-brand-600"></i>${esc(data.peopleCount)} чел.</span>
                    </div>
                </div>
                ${statusBadge(data.status)}
            </div>
            ${interests ? `<div class="mt-3 flex flex-wrap gap-2">${interests}</div>` : ''}
        </div>
        <div class="mt-6 grid gap-6 lg:grid-cols-3">
            <div class="space-y-6 lg:col-span-2">
                <div id="map"></div>
                <div id="days" class="space-y-6"></div>
            </div>
            <aside class="space-y-6">
                <div id="budget"></div>
                <div class="rounded-2xl bg-gradient-to-br from-brand-600 to-fuchsia-500 p-5 text-white shadow-lg">
                    <div class="font-bold">Хочешь такой же маршрут?</div>
                    <p class="mt-1 text-sm text-white/85">Укажи город, даты и бюджет, а AI составит план за пару минут.</p>
                    <a href="/" class="${CLS.btn} mt-4 w-full bg-white text-brand-700 hover:bg-white/90">Создать свою поездку</a>
                </div>
            </aside>
        </div>
    </section>`;

    const ctx = {
        trip: {peopleCount: data.peopleCount, startDate: data.startDate, endDate: data.endDate},
        itinerary: {days: data.days, warnings: []},
        budget: data.budget,
        editable: false
    };
    createTripMap(container.querySelector('#map'), null).update(data.days);
    renderItinerary(container.querySelector('#days'), ctx);
    renderBudget(container.querySelector('#budget'), ctx);
}