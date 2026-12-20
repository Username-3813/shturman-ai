export function esc(value) {
    return String(value === null || value === undefined ? '' : value).replace(/[&<>"']/g, (ch) => ({
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;'
    }[ch]));
}

export const CLS = {
    btn: 'inline-flex items-center justify-center gap-2 rounded-xl px-5 py-2.5 font-semibold transition focus:outline-none focus:ring-2 focus:ring-brand-500 disabled:opacity-60 disabled:cursor-not-allowed',
    primary: 'bg-brand-600 text-white hover:bg-brand-700 shadow-sm',
    ghost: 'bg-white text-slate-700 border border-slate-200 hover:bg-slate-50',
    danger: 'bg-rose-600 text-white hover:bg-rose-700',
    input: 'w-full rounded-xl border border-slate-300 bg-white px-4 py-2.5 text-slate-800 placeholder-slate-400 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-100',
    label: 'block mb-1 text-sm font-medium text-slate-600',
    card: 'rounded-2xl bg-white shadow-sm border border-slate-100'
};

export const STATUS = {
    DRAFT: {label: 'Черновик', cls: 'bg-slate-100 text-slate-600'},
    PLANNING: {label: 'Планируется', cls: 'bg-amber-100 text-amber-700'},
    READY: {label: 'Готов', cls: 'bg-emerald-100 text-emerald-700'},
    ACTIVE: {label: 'В поездке', cls: 'bg-sky-100 text-sky-700'},
    COMPLETED: {label: 'Завершена', cls: 'bg-violet-100 text-violet-700'},
    CANCELED: {label: 'Отменена', cls: 'bg-rose-100 text-rose-700'},
    ARCHIVED: {label: 'В архиве', cls: 'bg-slate-200 text-slate-500'}
};

export function statusBadge(status) {
    const item = STATUS[status] || {label: status, cls: 'bg-slate-100 text-slate-600'};
    return `<span class="inline-block rounded-full px-3 py-1 text-xs font-semibold ${item.cls}">${esc(item.label)}</span>`;
}

export function toast(message, type = 'info') {
    const colors = {
        info: 'bg-slate-800',
        success: 'bg-emerald-600',
        error: 'bg-rose-600'
    };
    const el = document.createElement('div');
    el.className = `fade-in max-w-sm rounded-xl px-4 py-3 text-sm text-white shadow-lg ${colors[type] || colors.info}`;
    el.textContent = message;
    document.getElementById('toasts').appendChild(el);
    setTimeout(() => el.remove(), 4500);
}

export function formatMoney(value) {
    if (value == null) return 'Цена неизвестна';
    return Number(value).toLocaleString('ru-RU', {maximumFractionDigits: 2}) + ' ₽';
}

function parseIso(iso) {
    const [y, m, d] = iso.split('-').map(Number);
    return new Date(y, m - 1, d);
}

export function formatDate(iso) {
    if (!iso) {
        return '';
    }
    return parseIso(iso).toLocaleDateString('ru-RU', {day: 'numeric', month: 'long', year: 'numeric'});
}

export function formatDateRange(start, end) {
    if (!start || !end) {
        return '';
    }
    const s = parseIso(start).toLocaleDateString('ru-RU', {day: 'numeric', month: 'short'});
    const e = parseIso(end).toLocaleDateString('ru-RU', {day: 'numeric', month: 'short', year: 'numeric'});
    return start === end ? e : `${s} - ${e}`;
}

export function toIsoDate(date) {
    const m = String(date.getMonth() + 1).padStart(2, '0');
    const d = String(date.getDate()).padStart(2, '0');
    return `${date.getFullYear()}-${m}-${d}`;
}

export function daysBetween(startIso, endIso) {
    return Math.round((parseIso(endIso) - parseIso(startIso)) / 86400000) + 1;
}

export function addDays(date, days) {
    const result = new Date(date.getTime());
    result.setDate(result.getDate() + days);
    return result;
}

export function spinner(text = 'Загрузка...') {
    return `<div class="flex flex-col items-center justify-center gap-3 py-24 text-slate-500">
        <i class="fa-solid fa-circle-notch fa-spin text-3xl text-brand-600"></i><span>${esc(text)}</span></div>`;
}

export function clearFieldErrors(root) {
    root.querySelectorAll('[data-error-for]').forEach((el) => {
        el.textContent = '';
    });
    const box = root.querySelector('[data-form-error]');
    if (box) {
        box.classList.add('hidden');
        box.textContent = '';
    }
}

export function showFieldErrors(root, errors) {
    const unmatched = [];
    errors.forEach((item) => {
        const name = String(item.field || '').replace(/\[.*$/, '');
        const el = root.querySelector(`[data-error-for="${name}"]`);
        if (el) {
            el.textContent = item.message;
        } else {
            unmatched.push(item);
        }
    });
    return unmatched;
}

export function showFormError(root, message) {
    const box = root.querySelector('[data-form-error]');
    if (box) {
        box.textContent = message;
        box.classList.remove('hidden');
    } else {
        toast(message, 'error');
    }
}

export function setBusy(button, busy, busyText) {
    if (busy) {
        button.dataset.original = button.innerHTML;
        button.disabled = true;
        button.innerHTML = `<i class="fa-solid fa-circle-notch fa-spin"></i> ${esc(busyText || 'Подожди...')}`;
    } else {
        button.disabled = false;
        if (button.dataset.original) {
            button.innerHTML = button.dataset.original;
        }
    }
}
export const POINT_TYPES = {
    ATTRACTION: {label: 'Достопримечательность', icon: 'fa-landmark', cls: 'bg-indigo-100 text-indigo-600'},
    EVENT: {label: 'Событие', icon: 'fa-ticket', cls: 'bg-fuchsia-100 text-fuchsia-600'},
    FOOD: {label: 'Еда', icon: 'fa-utensils', cls: 'bg-amber-100 text-amber-600'},
    WALK: {label: 'Прогулка', icon: 'fa-person-walking', cls: 'bg-emerald-100 text-emerald-600'},
    SHOPPING: {label: 'Покупки', icon: 'fa-bag-shopping', cls: 'bg-rose-100 text-rose-600'},
    CUSTOM: {label: 'Другое', icon: 'fa-location-dot', cls: 'bg-slate-100 text-slate-600'}
};

export const TRANSPORT_MODES = {
    WALK: {label: 'Пешком', icon: 'fa-person-walking'},
    METRO: {label: 'Метро', icon: 'fa-train-subway'},
    BUS: {label: 'Автобус', icon: 'fa-bus'},
    TROLLEY: {label: 'Троллейбус', icon: 'fa-bus-simple'},
    TRAM: {label: 'Трамвай', icon: 'fa-train-tram'},
    TAXI: {label: 'Такси', icon: 'fa-taxi'},
    CAR: {label: 'На машине', icon: 'fa-car'},
    TRAIN: {label: 'Электричка', icon: 'fa-train'},
    BIKE: {label: 'Велосипед', icon: 'fa-bicycle'},
    OTHER: {label: 'Транспорт', icon: 'fa-route'}
};

export const PACKING_CATEGORIES = {
    DOCUMENTS: {label: 'Документы', icon: 'fa-id-card', cls: 'bg-sky-100 text-sky-600'},
    CLOTHES: {label: 'Одежда', icon: 'fa-shirt', cls: 'bg-indigo-100 text-indigo-600'},
    HYGIENE: {label: 'Гигиена', icon: 'fa-soap', cls: 'bg-teal-100 text-teal-600'},
    TECH: {label: 'Техника', icon: 'fa-plug', cls: 'bg-amber-100 text-amber-600'},
    MEDICINE: {label: 'Аптечка', icon: 'fa-briefcase-medical', cls: 'bg-rose-100 text-rose-600'},
    FOOD: {label: 'Еда в дорогу', icon: 'fa-cookie-bite', cls: 'bg-orange-100 text-orange-600'},
    OTHER: {label: 'Прочее', icon: 'fa-bag-shopping', cls: 'bg-slate-100 text-slate-600'}
};

export function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

export function eachDate(startIso, endIso, limit = 400) {
    const result = [];
    let current = parseIso(startIso);
    const end = parseIso(endIso);
    while (current <= end && result.length < limit) {
        result.push(toIsoDate(current));
        current = addDays(current, 1);
    }
    return result;
}

export function modal({title, body, wide = false}) {
    const overlay = document.createElement('div');
    overlay.className = 'fixed inset-0 z-50 flex items-end justify-center bg-slate-900/50 p-4 backdrop-blur-sm sm:items-center';
    overlay.innerHTML = `
        <div class="fade-in max-h-[90vh] w-full ${wide ? 'max-w-2xl' : 'max-w-lg'} overflow-y-auto rounded-2xl bg-white p-6 shadow-2xl">
            <div class="mb-4 flex items-start justify-between gap-4">
                <h2 class="text-lg font-bold">${esc(title)}</h2>
                <button type="button" data-close class="rounded-lg p-1 text-slate-400 hover:text-slate-700" aria-label="Закрыть">
                    <i class="fa-solid fa-xmark"></i>
                </button>
            </div>
            <div data-body></div>
        </div>`;
    overlay.querySelector('[data-body]').innerHTML = body;
    document.body.appendChild(overlay);

    const onKey = (event) => {
        if (event.key === 'Escape') {
            close();
        }
    };
    const close = () => {
        overlay.remove();
        document.removeEventListener('keydown', onKey);
    };
    document.addEventListener('keydown', onKey);
    overlay.addEventListener('click', (event) => {
        if (event.target === overlay || event.target.closest('[data-close]')) {
            close();
        }
    });
    return {el: overlay, root: overlay.querySelector('[data-body]'), close};
}

export function confirmDialog(message, options = {}) {
    return new Promise((resolve) => {
        const confirmCls = options.danger ? CLS.danger : CLS.primary;
        const m = modal({
            title: options.title || 'Подтверди действие',
            body: `<p class="text-slate-600">${esc(message)}</p>
                <div class="mt-6 flex justify-end gap-2">
                    <button type="button" data-no class="${CLS.btn} ${CLS.ghost}">Отмена</button>
                    <button type="button" data-yes class="${CLS.btn} ${confirmCls}">${esc(options.confirmText || 'Подтвердить')}</button>
                </div>`
        });
        let answered = false;
        const answer = (value) => {
            if (!answered) {
                answered = true;
                resolve(value);
            }
            m.close();
        };
        m.root.querySelector('[data-yes]').addEventListener('click', () => answer(true));
        m.root.querySelector('[data-no]').addEventListener('click', () => answer(false));
        new MutationObserver((records, observer) => {
            if (!m.el.isConnected) {
                observer.disconnect();
                answer(false);
            }
        }).observe(document.body, {childList: true});
    });
}