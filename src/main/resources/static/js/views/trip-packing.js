import {ApiError, del, get, patch, post} from '../api.js';
import {CLS, PACKING_CATEGORIES, confirmDialog, esc, toast} from '../ui.js';

const CATEGORY_ORDER = ['DOCUMENTS', 'CLOTHES', 'HYGIENE', 'TECH', 'MEDICINE', 'FOOD', 'OTHER'];

export function initPacking(container, ctx) {
    const root = document.createElement('div');
    root.id = 'packing';
    container.appendChild(root);

    let packing = null;
    let busy = false;

    async function load() {
        try {
            packing = await get(`/api/v1/trips/${ctx.id}/packing`);
        } catch (err) {
            if (err instanceof ApiError) {
                root.innerHTML = emptyCard(err.message);
                return;
            }
            throw err;
        }
        render();
    }

    function emptyCard(message) {
        return `<div class="${CLS.card} p-5">
            <h2 class="mb-2 text-lg font-bold"><i class="fa-solid fa-suitcase text-brand-600"></i> Сборы</h2>
            <p class="text-sm text-slate-500">${esc(message)}</p></div>`;
    }

    function categoryLabel(key) {
        return PACKING_CATEGORIES[key] || PACKING_CATEGORIES.OTHER;
    }

    function itemRow(item) {
        const cat = categoryLabel(item.category);
        return `
        <li class="flex items-start gap-3 py-2" data-item="${item.id}">
            <label class="mt-0.5 flex h-5 w-5 shrink-0 cursor-pointer items-center justify-center">
                <input type="checkbox" data-act="toggle" data-id="${item.id}" ${item.packed ? 'checked' : ''} ${ctx.editable ? '' : 'disabled'}
                    class="h-5 w-5 rounded border-slate-300 text-brand-600 focus:ring-brand-500">
            </label>
            <div class="min-w-0 flex-1">
                <div class="flex items-center gap-2">
                    <span class="text-sm font-medium ${item.packed ? 'text-slate-400 line-through' : 'text-slate-800'}">${esc(item.name)}</span>
                    ${item.quantity > 1 ? `<span class="rounded-full bg-slate-100 px-1.5 py-0.5 text-[11px] text-slate-500">× ${esc(item.quantity)}</span>` : ''}
                    ${item.source === 'AI' ? '<span class="text-fuchsia-500 text-xs" title="Предложено нейросетью"><i class="fa-solid fa-wand-magic-sparkles"></i></span>' : ''}
                </div>
                ${item.note ? `<div class="mt-0.5 text-xs text-slate-500">${esc(item.note)}</div>` : ''}
            </div>
            <span class="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-medium ${cat.cls}">
                <i class="fa-solid ${cat.icon}"></i>${esc(cat.label)}</span>
            ${ctx.editable ? `<button data-act="remove" data-id="${item.id}" class="text-slate-300 transition hover:text-rose-600" aria-label="Удалить">
                <i class="fa-regular fa-trash-can"></i></button>` : ''}
        </li>`;
    }

    function render() {
        if (!packing) return;
        const items = packing.items || [];
        const total = packing.totalCount || 0;
        const packed = packing.packedCount || 0;
        const percent = total ? Math.round((packed / total) * 100) : 0;

        const grouped = CATEGORY_ORDER
            .map((key) => ({key, items: items.filter((i) => i.category === key)}))
            .filter((g) => g.items.length);

        const listHtml = items.length
            ? grouped.map((g) => {
                const cat = categoryLabel(g.key);
                const allPacked = g.items.every((i) => i.packed);
                return `<div>
                    <div class="mt-3 mb-1 flex items-center gap-2 text-xs font-semibold uppercase tracking-wide text-slate-400">
                        <i class="fa-solid ${cat.icon}"></i>${esc(cat.label)}
                        ${allPacked ? '<span class="text-emerald-500 normal-case"><i class="fa-solid fa-circle-check"></i></span>' : ''}
                    </div>
                    <ul class="divide-y divide-slate-50">${g.items.map(itemRow).join('')}</ul>
                </div>`;
            }).join('')
            : '<p class="py-4 text-center text-sm text-slate-500">Список пуст. Добавь вещи вручную или попроси нейросеть собрать список.</p>';

        root.innerHTML = `
        <div class="${CLS.card} p-5">
            <div class="flex items-center justify-between">
                <h2 class="text-lg font-bold"><i class="fa-solid fa-suitcase-rolling text-brand-600"></i> Сборы</h2>
                ${ctx.editable ? `<button data-act="ai" class="text-sm font-medium text-brand-600 hover:text-brand-700" ${busy || !ctx.editable ? 'disabled' : ''}>
                    <i class="fa-solid fa-wand-magic-sparkles"></i> Сформировать с AI</button>` : ''}
            </div>
            ${items.length ? `
            <div class="mt-3">
                <div class="flex items-center justify-between text-sm">
                    <span class="text-slate-500">Собрано ${packed} из ${total}</span>
                    <span class="font-semibold ${percent === 100 ? 'text-emerald-600' : 'text-slate-600'}">${percent}%</span>
                </div>
                <div class="mt-1 h-2 rounded-full bg-slate-100">
                    <div class="h-2 rounded-full ${percent === 100 ? 'bg-emerald-500' : 'bg-brand-500'}" style="width:${percent}%"></div>
                </div>
            </div>` : ''}
            <div class="mt-1">${listHtml}</div>
            ${ctx.editable ? `<form data-act="add-form" class="mt-4 flex items-center gap-2">
                <input name="name" maxlength="255" placeholder="Добавить вещь..." class="${CLS.input} py-2 text-sm">
                <input type="hidden" name="category" value="OTHER">
                <button type="submit" class="${CLS.btn} ${CLS.primary} shrink-0 px-3 py-2" aria-label="Добавить"><i class="fa-solid fa-plus"></i></button>
            </form>` : ''}
        </div>`;
    }

    async function generate() {
        if(busy||!ctx.editable)return;
        busy=true;
        const hasItems = packing && (packing.items || []).length > 0;
        if(!hasItems&&!await confirmDialog('Сформировать список вещей с ИИ? Используется квота генерации.',{confirmText:'Сформировать'})){busy=false;return;}
        if (hasItems) {
            const ok = await confirmDialog(
                'Нейросеть составит список вещей заново: текущий список будет полностью заменён. Продолжить?',
                {confirmText: 'Сформировать'});
            if (!ok) {busy=false;return;}
        }
        if(!root.isConnected||!ctx.editable){busy=false;return;}
        busy = true;
        root.querySelectorAll('[data-act="ai"]').forEach((b) => b.disabled = true);
        const card = root.firstElementChild;
        if (card) card.classList.add('opacity-60', 'pointer-events-none');
        try {
            packing = await post(`/api/v1/trips/${ctx.id}/packing/generate`, {withChildren: ctx.trip.childrenCount > 0},{retry:false});
            render();
            toast('Чек-лист собран нейросетью', 'success');
        } catch (err) {
            if (err instanceof ApiError) toast(err.message, 'error');
            else throw err;
        } finally {
            busy = false;
            render();
        }
    }

    root.addEventListener('click', async (event) => {
        const button = event.target.closest('[data-act="remove"], [data-act="ai"]');
        if (!button || !ctx.editable) return;
        if (button.dataset.act === 'ai') {
            await generate();
            return;
        }
        try {
            await del(`/api/v1/trips/${ctx.id}/packing/${button.dataset.id}`);
            await load();
        } catch (err) {
            if (err instanceof ApiError) toast(err.message, 'error');
            else throw err;
        }
    });

    root.addEventListener('change', async (event) => {
        const checkbox = event.target.closest('[data-act="toggle"]');
        if (!checkbox || !ctx.editable) return;
        try {
            await patch(`/api/v1/trips/${ctx.id}/packing/${checkbox.dataset.id}`, {packed: checkbox.checked});
            await load();
        } catch (err) {
            if (err instanceof ApiError) toast(err.message, 'error');
            else throw err;
        }
    });

    root.addEventListener('submit', async (event) => {
        const form = event.target.closest('[data-act="add-form"]');
        if (!form || !ctx.editable) return;
        event.preventDefault();
        const name = form.name.value.trim();
        if (!name) return;
        try {
            await post(`/api/v1/trips/${ctx.id}/packing`, {name, category: 'OTHER', quantity: 1});
            form.reset();
            await load();
        } catch (err) {
            if (err instanceof ApiError) toast(err.message, 'error');
            else throw err;
        }
    });

    load();
}
