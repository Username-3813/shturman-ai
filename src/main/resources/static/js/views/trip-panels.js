import {CLS, esc, formatMoney} from '../ui.js';
import {del, get, patch, post} from '../api.js';
import {toast} from '../ui.js';

const CATEGORIES = [
    {key: 'FOOD', label: 'Еда', icon: 'fa-utensils', color: 'bg-amber-500'},
    {key: 'TICKETS', label: 'Билеты', icon: 'fa-ticket', color: 'bg-fuchsia-500'},
    {key: 'TRANSPORT', label: 'Транспорт', icon: 'fa-bus', color: 'bg-sky-500'},
    {key: 'ENTERTAINMENT', label: 'Развлечения', icon: 'fa-ticket', color: 'bg-violet-500'},
    {key: 'OTHER', label: 'Прочее', icon: 'fa-bag-shopping', color: 'bg-emerald-500'}
];

export function renderBudget(root, ctx) {
    const b = ctx.budget;
    const total = Number(b.totalBudget);
    const forecast = Number(b.forecast !== undefined ? b.forecast : b.plannedExpenses);
    const percent = total > 0 ? Math.min(100, Math.round((forecast / total) * 100)) : (forecast > 0 ? 100 : 0);

    // Пороги бюджета ТЗ 0.5: GREEN до 90%, YELLOW до 100%, ORANGE до 110% (нужно подтверждение), RED свыше 110%
    const STATE_STYLES = {
        GREEN: {bar: 'bg-emerald-500', badge: 'bg-emerald-50 text-emerald-700', icon: 'fa-circle-check'},
        YELLOW: {bar: 'bg-amber-400', badge: 'bg-amber-50 text-amber-700', icon: 'fa-circle-half-stroke'},
        ORANGE: {bar: 'bg-orange-500', badge: 'bg-orange-50 text-orange-700', icon: 'fa-circle-exclamation'},
        RED: {bar: 'bg-rose-500', badge: 'bg-rose-50 text-rose-700', icon: 'fa-triangle-exclamation'}
    };
    const state = (b.state || 'GREEN');
    const style = STATE_STYLES[state] || STATE_STYLES.GREEN;
    const remainingCls = Number(b.remaining) < 0 ? 'text-rose-600' : 'text-slate-800';

    const rows = CATEGORIES.map((c) => {
        const planned = Number((b.plannedByCategory || b.byCategory || {})[c.key] || 0);
        const fact = Number((b.factByCategory || {})[c.key] || 0);
        const unknown = Number((b.unknownByCategory || {})[c.key] || 0);
        const share = forecast > 0 ? Math.round(((Number(b.breakdown?.categories?.[c.key]?.forecast ?? (planned + fact))) / forecast) * 100) : 0;
        return `
        <div>
            <div class="flex items-center justify-between text-sm">
                <span class="text-slate-600"><i class="fa-solid ${c.icon} w-5 text-slate-400"></i>${esc(c.label)}
                    ${unknown > 0 ? `<span class="ml-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs text-slate-500" title="Неизвестных статей: ${unknown}">?${unknown}</span>` : ''}
                </span>
                <span class="font-medium">${esc(formatMoney(fact))} <span class="text-xs text-slate-400">/ ${esc(formatMoney(planned))}</span></span>
            </div>
            <div class="mt-1 h-1.5 rounded-full bg-slate-100"><div class="h-1.5 rounded-full ${c.color}" style="width: ${share}%"></div></div>
        </div>`;
    }).join('');

    const warnings = (b.warnings || []).map((w) => `
        <p class="rounded-lg bg-slate-50 px-3 py-2 text-sm text-slate-600"><i class="fa-solid fa-circle-info mr-1"></i>${esc(w)}</p>`).join('');

    root.innerHTML = `
    <div class="${CLS.card} p-5">
        <div class="mb-3 flex items-center justify-between">
            <h2 class="text-lg font-bold"><i class="fa-solid fa-wallet text-brand-600"></i> Бюджет на группу</h2>
            <span class="rounded-full px-3 py-1 text-xs font-medium ${style.badge}">
                <i class="fa-solid ${style.icon} mr-1"></i>${(b.breakdown ? !b.breakdown.forecastComplete : b.unknownArticles > 0) && state === 'GREEN' ? 'Неполный расчёт' : esc(b.stateLabel || '')}
            </span>
        </div>
        <div class="flex items-end justify-between">
            <div>
                <div class="text-xs text-slate-500">Остаток = бюджет − факт</div>
                <div class="text-2xl font-extrabold ${remainingCls}">${esc(formatMoney(b.remaining))}</div>
            </div>
            <div class="text-right text-sm text-slate-500">из ${esc(formatMoney(total))}</div>
        </div>
        <div class="mt-3 h-2.5 rounded-full bg-slate-100"><div class="h-2.5 rounded-full ${style.bar}" style="width: ${percent}%"></div></div>
        <div class="mt-1 flex items-center justify-between text-xs text-slate-500">
            <span>Факт: ${esc(formatMoney(b.factTotal || 0))} · ${(b.breakdown ? !b.breakdown.forecastComplete : b.unknownArticles > 0) ? 'Известная часть прогноза' : 'Прогноз'}: ${esc(formatMoney(b.forecast ?? b.plannedExpenses))} (${percent}%)</span>
            <span>${esc(b.knownShares || '')}</span>
        </div>
        ${b.requiresOwnerConfirmation ? `
        <div class="mt-3 rounded-xl bg-orange-50 p-4">
            <p class="text-sm text-orange-800"><i class="fa-solid fa-circle-exclamation mr-1"></i>
                Превышение до 10%: подтверди текущий расчёт бюджета.</p>
            <button data-confirm-budget class="${CLS.btn} bg-orange-600 text-white hover:bg-orange-700 mt-2 w-full">
                Подтвердить превышение</button>
        </div>` : ''}
        ${warnings ? `<div class="mt-3 space-y-2">${warnings}</div>` : ''}
        <div class="mt-4 space-y-3">${rows}</div>
        <div class="mt-4 border-t border-slate-100 pt-3">
            <div class="mb-2 flex items-center justify-between">
                <h3 class="text-sm font-semibold text-slate-700">Фактические расходы</h3>
                ${ctx.editable ? `<button data-add-expense class="text-sm font-medium text-brand-600 hover:text-brand-700">+ Добавить</button>` : ''}
            </div>
            <div data-expense-list class="space-y-1"></div>
            <form data-expense-form class="mt-3 hidden grid grid-cols-2 gap-2">
                <select name="category" class="${CLS.input}">
                    ${CATEGORIES.map((c) => `<option value="${c.key}">${esc(c.label)}</option>`).join('')}
                </select>
                <input name="amount" type="number" min="0.01" step="0.01" placeholder="Сумма, ₽" class="${CLS.input}">
                <input name="note" placeholder="Заметка" class="${CLS.input} col-span-2">
                <button type="submit" class="${CLS.btn} ${CLS.primary} col-span-2">Записать расход</button>
                <p class="col-span-2 text-xs text-slate-400">Проживание и билеты до города в бюджет не входят (ФТ-070)</p>
            </form>
        </div>
    </div>`;

    const listEl = root.querySelector('[data-expense-list]');
    const formEl = root.querySelector('[data-expense-form]');
    if (ctx.editable) {
        const addBtn = root.querySelector('[data-add-expense]');
        if (addBtn) addBtn.addEventListener('click', () => formEl.classList.toggle('hidden'));
        let pendingExpense = null;
        formEl.addEventListener('submit', async (event) => {
            event.preventDefault();
            const amount = Number(formEl.amount.value);
            if (!amount || amount <= 0) {
                toast('Укажи сумму расхода', 'error');
                return;
            }
            try {
                const body = {category: formEl.category.value, amount, note: formEl.note.value.trim() || null};
                const fingerprint = JSON.stringify(body);
                if (!pendingExpense || pendingExpense.fingerprint !== fingerprint)
                    pendingExpense = {fingerprint, key: crypto.randomUUID()};
                await post(`/api/v1/trips/${ctx.id}/expenses`, body, {headers: {'Idempotency-Key': pendingExpense.key}});
                pendingExpense = null;
                toast('Расход записан, бюджет пересчитан', 'success');
                formEl.reset();
                formEl.classList.add('hidden');
                await ctx.refresh();
            } catch (err) {
                toast(err.message, 'error');
            }
        });
    }
    const confirmBtn = root.querySelector('[data-confirm-budget]');
    if (confirmBtn) {
        confirmBtn.addEventListener('click', async () => {
            setBusy(confirmBtn, true, 'Подтверждаем...');
            try {
                await post(`/api/v1/trips/${ctx.id}/budget/confirm`, {expectedBudgetRevision: b.revision});
                toast('Превышение подтверждено', 'success');
                await ctx.refresh();
            } catch (err) {
                toast(err.message, 'error');
                setBusy(confirmBtn, false);
            }
        });
    }
    // Список расходов (просмотр доступен участникам, удаление — владельцу)
    get(`/api/v1/trips/${ctx.id}/expenses`).then((expenses) => {
        if (!Array.isArray(expenses) || !expenses.length) {
            listEl.innerHTML = '<p class="text-sm text-slate-400">Расходов пока нет</p>';
            return;
        }
        listEl.innerHTML = expenses.map((e) => `
        <div class="flex items-center justify-between rounded-lg bg-slate-50 px-3 py-1.5 text-sm">
            <span class="text-slate-600">${esc(CATEGORIES.find((c) => c.key === e.category)?.label || e.category)}${e.note ? ' · ' + esc(e.note) : ''}</span>
            <span class="flex items-center gap-2">
                <span class="font-medium">${esc(formatMoney(e.amount))}</span>
                ${ctx.trip && ctx.trip.myRole === 'OWNER'
            ? `<button data-del-expense="${e.id}" class="text-xs text-rose-500 hover:text-rose-600">удалить</button>` : ''}
            </span>
        </div>`).join('');
        listEl.querySelectorAll('[data-del-expense]').forEach((btn) => btn.addEventListener('click', async () => {
            try {
                await del(`/api/v1/trips/${ctx.id}/expenses/${btn.dataset.delExpense}`);
                toast('Расход удалён', 'success');
                await ctx.refresh();
            } catch (err) {
                toast(err.message, 'error');
            }
        }));
    }).catch(() => {
        listEl.innerHTML = '';
    });
}
