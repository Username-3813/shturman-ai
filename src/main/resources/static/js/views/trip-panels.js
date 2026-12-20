import {CLS, esc, formatMoney} from '../ui.js';

const CATEGORIES = [
    {key: 'FOOD', label: 'Еда', icon: 'fa-utensils', color: 'bg-amber-500'},
    {key: 'TICKETS', label: 'Билеты', icon: 'fa-ticket', color: 'bg-fuchsia-500'},
    {key: 'TRANSPORT', label: 'Транспорт', icon: 'fa-bus', color: 'bg-sky-500'},
    {key: 'OTHER', label: 'Прочее', icon: 'fa-bag-shopping', color: 'bg-emerald-500'}
];

export function renderBudget(root, ctx) {
    const b = ctx.budget;
    const total = Number(b.totalBudget);
    const planned = Number(b.plannedExpenses);
    const percent = total > 0 ? Math.min(100, Math.round((planned / total) * 100)) : (planned > 0 ? 100 : 0);
    const barColor = b.overBudget ? 'bg-rose-500' : (percent >= 80 ? 'bg-amber-500' : 'bg-emerald-500');
    const remainingCls = b.overBudget ? 'text-rose-600' : 'text-emerald-600';

    const rows = CATEGORIES.map((c) => {
        const value = Number((b.byCategory || {})[c.key] || 0);
        const share = planned > 0 ? Math.round((value / planned) * 100) : 0;
        return `
        <div>
            <div class="flex items-center justify-between text-sm">
                <span class="text-slate-600"><i class="fa-solid ${c.icon} w-5 text-slate-400"></i>${esc(c.label)}</span>
                <span class="font-medium">${esc(formatMoney(value))}</span>
            </div>
            <div class="mt-1 h-1.5 rounded-full bg-slate-100"><div class="h-1.5 rounded-full ${c.color}" style="width: ${share}%"></div></div>
        </div>`;
    }).join('');

        root.innerHTML = `
    <div class="${CLS.card} p-5">
        <h2 class="mb-4 text-lg font-bold"><i class="fa-solid fa-wallet text-brand-600"></i> Бюджет на группу</h2>
        <div class="flex items-end justify-between">
            <div>
                <div class="text-xs text-slate-500">Остаток</div>
                <div class="text-2xl font-extrabold ${remainingCls}">${esc(formatMoney(b.remaining))}</div>
            </div>
            <div class="text-right text-sm text-slate-500">из ${esc(formatMoney(total))}</div>
        </div>
        <div class="mt-3 h-2.5 rounded-full bg-slate-100"><div class="h-2.5 rounded-full ${barColor}" style="width: ${percent}%"></div></div>
        <div class="mt-1 text-xs text-slate-500">Запланировано: ${esc(formatMoney(planned))} (${percent}%)</div>
        ${b.overBudget ? `<p class="mt-3 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700"><i class="fa-solid fa-triangle-exclamation"></i> Расходы превышают бюджет</p>` : ''}
        <div class="mt-4 space-y-3">${rows}</div>
    </div>`;
}
