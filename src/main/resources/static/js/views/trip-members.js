import {CLS, esc, setBusy, toast} from '../ui.js';
import {del, get, post} from '../api.js';
import {idempotencyKey} from './idempotency.js';

/**
 * Совместные поездки (ТЗ 5.0, 0.7): участники, приглашения на 24 часа,
 * отзыв и выход. Участник видит план и чат, но не меняет маршрут.
 */
export async function renderMembers(root, ctx) {
    if (!ctx.trip || !ctx.trip.myRole) {
        root.innerHTML = '';
        return;
    }
    let members = [];
    let invitations = [];
    try {
        members = await get(`/api/v1/trips/${ctx.id}/members`);
        if (ctx.trip.myRole === 'OWNER') {
            invitations = await get(`/api/v1/trips/${ctx.id}/invitations`).catch(() => []);
        }
    } catch (e) {
        root.innerHTML = '';
        return;
    }

    const roleLabel = (role) => role === 'OWNER' ? 'Владелец' : 'Участник';
    const rows = members.map((m) => `
        <div class="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2">
            <div>
                <div class="text-sm font-medium text-slate-800">${esc(m.displayName || 'Участник')}</div>
                <div class="text-xs text-slate-500">${esc(roleLabel(m.role))}</div>
            </div>
            ${ctx.trip.myRole === 'OWNER' && m.role === 'PARTICIPANT'
        ? `<button data-remove="${m.userId}" class="text-sm text-rose-600 hover:text-rose-700">Исключить</button>` : ''}
        </div>`).join('');

    const invites = (ctx.trip.myRole === 'OWNER' && invitations.length)
        ? invitations.slice(0, 5).map((i) => `
        <div class="flex items-center justify-between text-sm text-slate-600">
            <span>Приглашение №${i.invitationId}</span>
            <span class="rounded-full px-2 py-0.5 text-xs ${i.status === 'PENDING' ? 'bg-emerald-50 text-emerald-700' : 'bg-slate-100 text-slate-500'}">${esc(i.status)}</span>
            ${i.status === 'PENDING' ? `<button data-revoke="${i.invitationId}" class="text-rose-600 hover:text-rose-700">Отозвать</button>` : ''}
        </div>`).join('')
        : '';

    root.innerHTML = `
    <div class="${CLS.card} p-5">
        <div class="mb-3 flex items-center justify-between">
            <h2 class="text-lg font-bold"><i class="fa-solid fa-user-group text-brand-600"></i> Участники</h2>
            ${ctx.trip.myRole === 'OWNER' ? `<button data-invite class="${CLS.btn} ${CLS.primary} px-3 py-1.5 text-sm">Пригласить</button>` : ''}
        </div>
        <div class="space-y-2">${rows}</div>
        ${invites ? `<div class="mt-3 space-y-2 border-t border-slate-100 pt-3">${invites}</div>` : ''}
        ${ctx.trip.myRole === 'PARTICIPANT' ? `<button data-leave class="mt-3 text-sm text-rose-600 hover:text-rose-700">Покинуть поездку</button>` : ''}
    </div>`;

    root.querySelectorAll('[data-invite]').forEach((b) => b.addEventListener('click', async () => {
        setBusy(b, true, '...');
        try {
            const invitation = await post(`/api/v1/trips/${ctx.id}/invitations`, {});
            const link = `${location.origin}/#/invite/${invitation.token}`;
            try {
                await navigator.clipboard.writeText(link);
                toast('Ссылка-приглашение скопирована. Действует 24 часа', 'success');
            } catch (e) {
                toast('Ссылка: ' + link, 'info');
            }
            renderMembers(root, ctx);
        } catch (err) {
            toast(err.message, 'error');
            setBusy(b, false);
        }
    }));
    root.querySelectorAll('[data-revoke]').forEach((b) => b.addEventListener('click', async () => {
        try {
            await del(`/api/v1/trips/${ctx.id}/invitations/${b.dataset.revoke}`);
            toast('Приглашение отозвано', 'success');
            renderMembers(root, ctx);
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
    root.querySelectorAll('[data-remove]').forEach((b) => b.addEventListener('click', async () => {
        try {
            await del(`/api/v1/trips/${ctx.id}/members/${b.dataset.remove}`);
            toast('Участник исключён', 'success');
            renderMembers(root, ctx);
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
    root.querySelectorAll('[data-leave]').forEach((b) => b.addEventListener('click', async () => {
        try {
            await del(`/api/v1/trips/${ctx.id}/membership`);
            toast('Ты покинул поездку', 'success');
            location.hash = '#/trips';
        } catch (err) {
            toast(err.message, 'error');
        }
    }));
}
