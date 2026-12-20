import {ApiError, get, post} from '../api.js';
import {idempotencyKey} from './idempotency.js';
import {CLS, esc, formatMoney, toast} from '../ui.js';

const PROMPTS = [
    'Замени ужин на более бюджетное место',
    'Почему выбран музей?',
    'Как добраться до музея?',
    'Замени дорогу до музея на метро',
    'Сколько осталось?'
];

function describeChange(change) {
    const before = change.before || {};
    const after = change.after || {};
    const bits = [];
    if (after.name !== undefined) {
        bits.push(`${before.name !== undefined ? before.name : ''} → ${after.name}`);
    }
    if (after.costEstimate !== undefined) {
        bits.push(`${formatMoney(before.costEstimate)} → ${formatMoney(after.costEstimate)}`);
    }
    if (after.transport !== undefined) {
        const was = before.transport && before.transport !== '—' ? before.transport : 'нет дороги';
        const now = after.transport || 'дорога убрана';
        bits.push(`Дорога: ${was} → ${now}`);
    }
    return bits.length ? bits.join(', ') : 'Точка №' + change.pointId;
}

function metaBlock(meta) {
    if (!meta) {
        return '';
    }
    const parts = [];
    const changes = Array.isArray(meta.changes) ? meta.changes : [];
    if (changes.length) {
        const shown = changes.slice(0, 5).map((c) => `<div class="mt-0.5">${esc(describeChange(c))}</div>`).join('');
        const more = changes.length > 5 ? `<div class="mt-0.5">и еще ${changes.length - 5}</div>` : '';
        parts.push(`<div class="mt-2 border-t border-slate-200 pt-2 text-xs text-slate-600">
            <div class="font-semibold text-emerald-700"><i class="fa-solid fa-pen"></i> Изменено точек: ${changes.length}</div>
            ${shown}${more}</div>`);
    }
    if (meta.rejectedChanges) {
        parts.push('<div class="mt-2 text-xs text-amber-700">Часть изменений AI отклонена проверкой.</div>');
    }
    // Предложение изменения (ТЗ 5.0, 0.6): применяется только с согласия владельца
    if (meta.proposal) {
        const status = String(meta.proposal.status || 'PENDING');
        const applied = String(meta.proposal.status || '') === 'APPLIED';
        const rejected = status === 'REJECTED';
        parts.push(`
        <div class="mt-2 rounded-xl bg-white/60 p-2 text-xs">
            <div class="font-medium ${applied ? 'text-emerald-700' : rejected ? 'text-slate-500' : 'text-brand-700'}">
                <i class="fa-solid ${applied ? 'fa-check' : rejected ? 'fa-ban' : 'fa-lightbulb'} mr-1"></i>
                Предложение ИИ: правок ${esc(String(meta.proposal.changesCount || meta.changes ? (meta.changes || []).length : meta.proposal.changesCount || 0))}
                ${applied ? '· применено' : rejected ? '· отклонено' : '· ждёт согласия'}
            </div>
            ${status === 'PENDING' && ctx.trip && ctx.trip.myRole === 'OWNER'
            ? `<div class="mt-2 flex gap-2">
                    <button data-apply-proposal="${esc(String(message.id))}" class="rounded-lg bg-brand-600 px-3 py-1.5 text-white hover:bg-brand-700">Применить</button>
                    <button data-reject-proposal="${esc(String(message.id))}" class="rounded-lg border border-slate-300 px-3 py-1.5 text-slate-600 hover:bg-slate-50">Отклонить</button>
                </div>` : ''}
        </div>`);
    }
    return parts.join('');
}

function bubble(message) {
    const mine = message.senderType === 'USER';
    const cls = mine
        ? 'rounded-br-md bg-brand-600 text-white'
        : 'rounded-bl-md bg-slate-100 text-slate-800';
    return `<div class="flex ${mine ? 'justify-end' : 'justify-start'}">
        <div class="max-w-[85%] rounded-2xl px-4 py-2.5 text-sm ${cls}">
            <div class="whitespace-pre-wrap break-words">${esc(message.content)}</div>
            ${mine ? '' : metaBlock(message.metadata)}
        </div></div>`;
}

export function initChat(container, ctx) {
    const root = document.createElement('div');
    root.innerHTML = `
    <button id="chat-fab" class="fixed bottom-6 right-6 z-40 flex h-14 w-14 items-center justify-center rounded-full bg-gradient-to-br from-brand-600 to-fuchsia-500 text-xl text-white shadow-xl transition hover:scale-105" aria-label="Чат с AI">
        <i class="fa-solid fa-comments"></i>
    </button>
    <aside id="chat-panel" class="fixed inset-y-0 right-0 z-50 hidden w-full max-w-md flex-col bg-white shadow-2xl">
        <div class="flex items-center justify-between bg-gradient-to-r from-brand-600 to-fuchsia-500 px-5 py-4 text-white">
            <div class="font-bold"><i class="fa-solid fa-wand-magic-sparkles"></i> Ассистент поездки</div>
            <button data-close class="rounded-lg p-1 text-white/80 hover:text-white" aria-label="Закрыть"><i class="fa-solid fa-xmark"></i></button>
        </div>
        <div id="chat-list" class="flex-1 space-y-3 overflow-y-auto bg-white p-4"></div>
        <form id="chat-form" class="border-t border-slate-100 p-3">
            <select id="chat-day" class="${CLS.input} mb-2 py-1.5 text-sm"></select>
            <p id="chat-note" class="mb-2 hidden text-xs text-amber-700"></p>
            <div class="flex items-end gap-2">
                <textarea id="chat-text" rows="2" maxlength="2000" class="${CLS.input} resize-none" placeholder="Напиши, что изменить"></textarea>
                <button type="submit" class="${CLS.btn} ${CLS.primary} h-11 w-11 shrink-0 p-0" aria-label="Отправить"><i class="fa-solid fa-paper-plane"></i></button>
            </div>
        </form>
    </aside>`;
    container.appendChild(root);

    const fab = root.querySelector('#chat-fab');
    const panel = root.querySelector('#chat-panel');
    const list = root.querySelector('#chat-list');

    // Применение и отклонение предложений ИИ (ТЗ 0.6, КА-033): только владелец
    list.addEventListener('click', async (event) => {
        const applyBtn = event.target.closest('[data-apply-proposal]');
        const rejectBtn = event.target.closest('[data-reject-proposal]');
        if (!applyBtn && !rejectBtn) return;
        const messageId = Number((applyBtn || rejectBtn).dataset.applyProposal
            || (applyBtn || rejectBtn).dataset.rejectProposal);
        try {
            if (applyBtn) {
                const version = ctx.trip ? ctx.trip.version : null;
                const confirmed = version !== null
                    ? prompt('Подтверди применение. Ожидаемая версия маршрута:', String(version))
                    : null;
                if (confirmed === null && version !== null) return;
                await post(`/api/v1/trips/${ctx.id}/chat/messages/proposals/${messageId}/apply`,
                    {expectedRouteVersion: version === null ? null : Number(confirmed)});
                toast('Изменение применено, маршрут пересчитан', 'success');
            } else {
                await post(`/api/v1/trips/${ctx.id}/chat/messages/proposals/${messageId}/reject`, {});
                toast('Предложение отклонено, маршрут не менялся', 'info');
            }
            await ctx.refresh();
            await loadHistory();
        } catch (err) {
            if (err instanceof ApiError) toast(err.message, 'error');
            else throw err;
        }
    });
    const form = root.querySelector('#chat-form');
    const text = root.querySelector('#chat-text');
    const daySelect = root.querySelector('#chat-day');
    const note = root.querySelector('#chat-note');
    const submit = form.querySelector('button[type="submit"]');

    let messages = [];
    let loaded = false;
    let sending = false;

    function renderDays() {
        const current = daySelect.value;
        daySelect.innerHTML = '<option value="">Весь маршрут</option>' + ctx.itinerary.days
            .map((d) => `<option value="${d.id}">День ${esc(d.dayNumber)}</option>`).join('');
        daySelect.value = ctx.itinerary.days.some((d) => String(d.id) === current) ? current : '';
    }

    function renderControls() {
        const locked = !ctx.editable || sending;
        text.disabled = locked;
        submit.disabled = locked;
        daySelect.disabled = locked;
        if (!ctx.editable) {
            note.textContent = 'История доступна, но писать можно, пока маршрут разрешено редактировать.';
            note.classList.remove('hidden');
        } else {
            note.classList.add('hidden');
        }
    }

    function renderMessages() {
        if (!messages.length) {
            list.innerHTML = `
                <div class="py-6 text-center text-slate-500">
                    <i class="fa-solid fa-comments mb-2 text-3xl text-slate-300"></i>
                    <p class="text-sm">Попроси изменить маршрут или задай вопрос. Например:</p>
                    <div class="mt-4 flex flex-col gap-2">
                        ${PROMPTS.map((p) => `<button type="button" data-prompt="${esc(p)}" class="rounded-xl border border-slate-200 px-3 py-2 text-sm text-slate-700 transition hover:border-brand-500 hover:text-brand-700">${esc(p)}</button>`).join('')}
                    </div>
                </div>`;
            return;
        }
        list.innerHTML = messages.map(bubble).join('') + (sending
            ? '<div class="flex justify-start"><div class="rounded-2xl rounded-bl-md bg-slate-100 px-4 py-2.5 text-sm text-slate-500"><i class="fa-solid fa-circle-notch fa-spin"></i> Ассистент думает...</div></div>'
            : '');
        list.scrollTop = list.scrollHeight;
    }

    async function loadHistory() {
        try {
            let page = await get(`/api/v1/trips/${ctx.id}/chat/messages?page=0&size=50`);
            if (page.totalPages > 1) {
                page = await get(`/api/v1/trips/${ctx.id}/chat/messages?page=${page.totalPages - 1}&size=50`);
            }
            messages = page.content;
            loaded = true;
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            toast(err.message, 'error');
        }
        renderMessages();
    }

    async function send(raw) {
        const content = raw.trim();
        if (!content || sending) {
            return;
        }
        if (!ctx.editable) {
            toast('В этом статусе поездки писать в чат нельзя', 'error');
            return;
        }
        sending = true;
        messages.push({senderType: 'USER', content, metadata: null, temp: true});
        text.value = '';
        renderControls();
        renderMessages();

        try {
            const body = {content};
            if (daySelect.value) {
                body.dayPlanId = Number(daySelect.value);
            }
            const result = await post(`/api/v1/trips/${ctx.id}/chat/messages`, body,
                {headers: {'Idempotency-Key': idempotencyKey()}});
            messages = messages.filter((m) => !m.temp);
            messages.push(result.userMessage, result.aiMessage);
            sending = false;
            renderMessages();
            // ТЗ 0.6: изменения ИИ — предложение. Применение отдельным действием
            const meta = result.aiMessage.metadata;
            if (meta && meta.proposal && meta.proposal.status === 'PENDING') {
                toast('Ассистент подготовил изменение. Проверь и подтверди', 'info');
            }
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            toast(err.message, 'error');
            if (err.status !== 503) {
                text.value = content;
            }
            sending = false;
            await loadHistory();
        } finally {
            sending = false;
            renderControls();
            renderMessages();
        }
    }

    function open() {
        renderDays();
        renderControls();
        panel.classList.remove('hidden');
        panel.classList.add('flex');
        fab.classList.add('hidden');
        if (!loaded) {
            list.innerHTML = '<div class="py-10 text-center text-slate-500"><i class="fa-solid fa-circle-notch fa-spin"></i></div>';
            loadHistory();
        } else {
            renderMessages();
        }
        text.focus();
    }

    function close() {
        panel.classList.add('hidden');
        panel.classList.remove('flex');
        fab.classList.remove('hidden');
    }

    fab.addEventListener('click', open);
    panel.querySelector('[data-close]').addEventListener('click', close);
    list.addEventListener('click', (event) => {
        const prompt = event.target.closest('[data-prompt]');
        if (prompt) {
            send(prompt.dataset.prompt);
        }
    });
    form.addEventListener('submit', (event) => {
        event.preventDefault();
        send(text.value);
    });
    text.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' && !event.shiftKey) {
            event.preventDefault();
            send(text.value);
        }
    });
}