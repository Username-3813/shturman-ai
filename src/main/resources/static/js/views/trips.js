import {ApiError, del, get} from '../api.js';
import {CLS, esc, formatDateRange, formatMoney, spinner, statusBadge, toast} from '../ui.js';

const PAGE_SIZE = 9;

function tripCard(trip) {
    const interests = (trip.interests || []).slice(0, 3)
        .map((i) => `<span class="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs text-slate-600">${esc(i)}</span>`).join('');
    return `
    <a href="#/trips/${trip.id}" class="${CLS.card} fade-in group block p-5 transition hover:-translate-y-0.5 hover:shadow-md">
        <div class="flex items-start justify-between gap-3">
            <h3 class="text-lg font-semibold leading-snug group-hover:text-brand-700">${esc(trip.title)}</h3>
            ${statusBadge(trip.status)}
        </div>
        <div class="mt-3 space-y-1.5 text-sm text-slate-600">
            <div><i class="fa-solid fa-location-dot w-5 text-brand-600"></i>${esc(trip.city)}</div>
            <div><i class="fa-regular fa-calendar w-5 text-brand-600"></i>${esc(formatDateRange(trip.startDate, trip.endDate))}</div>
            <div><i class="fa-solid fa-user-group w-5 text-brand-600"></i>${esc(trip.peopleCount)} чел.
                <span class="mx-1 text-slate-300">|</span>
                <i class="fa-solid fa-wallet text-brand-600"></i> ${esc(formatMoney(trip.budget))}</div>
        </div>
        ${interests ? `<div class="mt-3 flex flex-wrap gap-1.5">${interests}</div>` : ''}
    </a>`;
}

export async function renderList(container) {
    let page = 0;

    async function load() {
        container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">${spinner('Загружаем поездки...')}</section>`;
        let data;
        try {
            data = await get(`/api/v1/trips?page=${page}&size=${PAGE_SIZE}&sort=createdAt,desc`);
        } catch (err) {
            if (err instanceof ApiError) {
                container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">
                    <p class="rounded-xl bg-rose-50 px-4 py-3 text-rose-700">${esc(err.message)}</p></section>`;
                return;
            }
            throw err;
        }

        const header = `
            <div class="flex flex-wrap items-center justify-between gap-3">
                <div>
                    <h1 class="text-2xl font-bold">Мои поездки</h1>
                    <p class="text-slate-500">Всего: ${esc(data.totalElements)}</p>
                </div>
                <a href="#/prepare" class="${CLS.btn} ${CLS.primary}"><i class="fa-solid fa-plus"></i> Новая поездка</a>
            </div>`;

        if (!data.content.length) {
            container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">${header}
                <div class="${CLS.card} mt-8 p-10 text-center">
                    <div class="mx-auto mb-4 flex h-16 w-16 items-center justify-center rounded-2xl bg-brand-50 text-2xl text-brand-600">
                        <i class="fa-solid fa-suitcase-rolling"></i>
                    </div>
                    <h2 class="text-lg font-semibold">Пока нет ни одной поездки</h2>
                    <p class="mt-1 text-slate-500">Создай первую, и AI составит маршрут.</p>
                    <a href="#/prepare" class="${CLS.btn} ${CLS.primary} mt-5">Создать поездку</a>
                </div></section>`;
            return;
        }

        const pager = data.totalPages > 1 ? `
            <div class="mt-8 flex items-center justify-center gap-3">
                <button id="prev" class="${CLS.btn} ${CLS.ghost}" ${page === 0 ? 'disabled' : ''}><i class="fa-solid fa-chevron-left"></i></button>
                <span class="text-sm text-slate-500">Страница ${page + 1} из ${data.totalPages}</span>
                <button id="next" class="${CLS.btn} ${CLS.ghost}" ${page + 1 >= data.totalPages ? 'disabled' : ''}><i class="fa-solid fa-chevron-right"></i></button>
            </div>` : '';

        container.innerHTML = `<section class="mx-auto max-w-6xl px-4 py-10">${header}
            <div class="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">${data.content.map(tripCard).join('')}</div>
            ${pager}</section>`;

        const prev = container.querySelector('#prev');
        const next = container.querySelector('#next');
        if (prev) {
            prev.addEventListener('click', () => {
                page -= 1;
                load();
            });
        }
        if (next) {
            next.addEventListener('click', () => {
                page += 1;
                load();
            });
        }
    }

    await load();
}

export async function render(container, params) {
    const id = params[0];
    container.innerHTML = `<section class="mx-auto max-w-4xl px-4 py-10">${spinner('Загружаем поездку...')}</section>`;

    let trip;
    try {
        trip = await get('/api/v1/trips/' + id);
    } catch (err) {
        if (err instanceof ApiError) {
            container.innerHTML = `<section class="mx-auto max-w-4xl px-4 py-10">
                <p class="rounded-xl bg-rose-50 px-4 py-3 text-rose-700">${esc(err.message)}</p>
                <a href="#/trips" class="${CLS.btn} ${CLS.ghost} mt-4">К списку поездок</a></section>`;
            return;
        }
        throw err;
    }

    const interests = (trip.interests || [])
        .map((i) => `<span class="rounded-full bg-brand-50 px-3 py-1 text-sm text-brand-700">${esc(i)}</span>`).join('');

    container.innerHTML = `
    <section class="fade-in mx-auto max-w-4xl px-4 py-10">
        <a href="#/trips" class="text-sm text-slate-500 hover:text-brand-700"><i class="fa-solid fa-arrow-left"></i> Мои поездки</a>
        <div class="${CLS.card} mt-4 p-6 sm:p-8">
            <div class="flex flex-wrap items-start justify-between gap-3">
                <h1 class="text-2xl font-bold">${esc(trip.title)}</h1>
                ${statusBadge(trip.status)}
            </div>
            <div class="mt-5 grid gap-3 text-slate-600 sm:grid-cols-2">
                <div><i class="fa-solid fa-location-dot w-6 text-brand-600"></i>${esc(trip.city)}</div>
                <div><i class="fa-regular fa-calendar w-6 text-brand-600"></i>${esc(formatDateRange(trip.startDate, trip.endDate))}</div>
                <div><i class="fa-solid fa-user-group w-6 text-brand-600"></i>${esc(trip.peopleCount)} чел.</div>
                <div><i class="fa-solid fa-wallet w-6 text-brand-600"></i>${esc(formatMoney(trip.budget))}</div>
            </div>
            ${interests ? `<div class="mt-4 flex flex-wrap gap-2">${interests}</div>` : ''}
            <div class="mt-6 rounded-xl border border-dashed border-slate-300 bg-slate-50 p-5 text-center text-slate-500">
                <i class="fa-solid fa-route mb-2 text-2xl text-slate-400"></i>
                <p>Маршрут, генерация, бюджет и чат появятся на этом экране в следующей части.</p>
            </div>
            <div class="mt-6 flex justify-end">
                ${trip.myRole === 'OWNER' ? `<button id="delete-trip" class="${CLS.btn} ${CLS.ghost} text-rose-600"><i class="fa-regular fa-trash-can"></i> Удалить поездку</button>` : ''}
            </div>
        </div>
    </section>`;

    container.querySelector('#delete-trip')?.addEventListener('click', async () => {
        if (!window.confirm('Удалить поездку вместе со всеми данными? Это действие нельзя отменить.')) {
            return;
        }
        try {
            await del('/api/v1/trips/' + id);
            toast('Поездка удалена', 'success');
            location.hash = '#/trips';
        } catch (err) {
            if (err instanceof ApiError) {
                toast(err.message, 'error');
                return;
            }
            throw err;
        }
    });
}