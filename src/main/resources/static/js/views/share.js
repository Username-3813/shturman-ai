import {ApiError, del, post} from '../api.js';
import {CLS, esc, formatDate, modal, setBusy, toast} from '../ui.js';

const storageKey = (tripId) => 'tp.share.' + tripId;

function loadLinks(tripId) {
    try {
        const links = JSON.parse(localStorage.getItem(storageKey(tripId))) || [];
        const now = Date.now();
        return links.filter((link) => !link.expiresAt || new Date(link.expiresAt).getTime() > now);
    } catch (e) {
        return [];
    }
}

function saveLinks(tripId, links) {
    localStorage.setItem(storageKey(tripId), JSON.stringify(links));
}

async function copyText(text) {
    try {
        await navigator.clipboard.writeText(text);
        toast('Ссылка скопирована', 'success');
    } catch (e) {
        window.prompt('Скопируй ссылку вручную:', text);
    }
}

export function openShareModal(ctx) {
    const m = modal({
        title: 'Поделиться маршрутом',
        wide: true,
        body: `
        <p class="mb-4 rounded-xl bg-brand-50 px-4 py-3 text-sm text-brand-700">
            <i class="fa-solid fa-circle-info"></i>
            Гость увидит маршрут, карту и бюджет без входа в аккаунт. Чат, предложения транспорта и твои данные ему недоступны.
        </p>
        <form class="flex flex-wrap items-end gap-3" novalidate>
            <div class="min-w-[12rem] flex-1">
                <label class="${CLS.label}">Срок действия</label>
                <select name="days" class="${CLS.input}">
                    <option value="">Бессрочно</option>
                    <option value="1">1 день</option>
                    <option value="7" selected>7 дней</option>
                    <option value="30">30 дней</option>
                    <option value="365">1 год</option>
                </select>
            </div>
            <button type="submit" class="${CLS.btn} ${CLS.primary}"><i class="fa-solid fa-link"></i> Создать ссылку</button>
        </form>
        <h3 class="mb-2 mt-6 font-semibold">Созданные ссылки</h3>
        <div data-list class="space-y-2"></div>
        <p class="mt-3 text-xs text-slate-500">Список ссылок хранится в этом браузере.</p>`
    });

    const list = m.root.querySelector('[data-list]');

    function renderList() {
        const links = loadLinks(ctx.id);
        if (!links.length) {
            list.innerHTML = '<p class="text-sm text-slate-500">Пока нет ни одной ссылки.</p>';
            return;
        }
        list.innerHTML = links.map((link) => `
            <div class="rounded-xl border border-slate-200 p-3" data-link="${esc(link.id)}">
                <div class="break-all text-sm font-medium">${esc(link.url)}</div>
                <div class="mt-1 text-xs text-slate-500">${link.expiresAt ? 'Действует до ' + esc(formatDate(link.expiresAt.slice(0, 10))) : 'Бессрочная'}</div>
                <div class="mt-2 flex flex-wrap gap-2">
                    <button data-copy="${esc(link.url)}" class="${CLS.btn} ${CLS.ghost} py-1.5 text-sm"><i class="fa-regular fa-copy"></i> Копировать</button>
                    <a href="${esc(link.url)}" target="_blank" rel="noopener" class="${CLS.btn} ${CLS.ghost} py-1.5 text-sm"><i class="fa-solid fa-arrow-up-right-from-square"></i> Открыть</a>
                    <button data-revoke="${esc(link.id)}" class="${CLS.btn} ${CLS.ghost} py-1.5 text-sm text-rose-600"><i class="fa-solid fa-ban"></i> Отозвать</button>
                </div>
            </div>`).join('');
    }

    const form = m.root.querySelector('form');
    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        const button = form.querySelector('button[type="submit"]');
        const days = form.days.value;
        setBusy(button, true, 'Создаем...');
        try {
            const link = await post(`/api/v1/trips/${ctx.id}/share-links`,
                days ? {expiresInDays: Number(days)} : {});
            const links = loadLinks(ctx.id);
            links.unshift({id: link.id, url: link.url, expiresAt: link.expiresAt});
            saveLinks(ctx.id, links);
            renderList();
            await copyText(link.url);
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            toast(err.message, 'error');
        } finally {
            setBusy(button, false);
        }
    });

    list.addEventListener('click', async (event) => {
        const copy = event.target.closest('[data-copy]');
        if (copy) {
            copyText(copy.dataset.copy);
            return;
        }
        const revoke = event.target.closest('[data-revoke]');
        if (!revoke) {
            return;
        }
        const id = revoke.dataset.revoke;
        revoke.disabled = true;
        try {
            await del(`/api/v1/trips/${ctx.id}/share-links/${id}`);
            toast('Ссылка отозвана', 'success');
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            if (err.status !== 404) {
                toast(err.message, 'error');
                revoke.disabled = false;
                return;
            }
        }
        saveLinks(ctx.id, loadLinks(ctx.id).filter((link) => String(link.id) !== id));
        renderList();
    });

    renderList();
}