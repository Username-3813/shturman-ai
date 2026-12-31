import {ApiError, get, post} from '../api.js';
import {CLS, esc, formatDate, toast, confirmDialog} from '../ui.js';

const VERDICTS = {
    OK: {label: 'Хорошо', cls: 'bg-emerald-100 text-emerald-700', icon: 'fa-circle-check'},
    WATCH: {label: 'Насторожиться', cls: 'bg-amber-100 text-amber-700', icon: 'fa-triangle-exclamation'},
    BAD: {label: 'Плохо', cls: 'bg-rose-100 text-rose-700', icon: 'fa-circle-xmark'}
};

export function initWeatherAdvice(container, ctx) {
    const root = document.createElement('div');
    root.id = 'weather-advice';
    container.appendChild(root);

    let advice = null;
    let loading = false;

    function verdictOf(key) {
        return VERDICTS[key] || VERDICTS.WATCH;
    }

    function renderLoading(text) {
        root.innerHTML = `<div class="${CLS.card} p-5">
            <div class="flex items-center justify-between">
                <h2 class="text-lg font-bold"><i class="fa-solid fa-cloud-sun text-brand-600"></i> Советы по погоде</h2>
            </div>
            <div class="mt-3 flex items-center gap-3 text-sm text-slate-500">
                <i class="fa-solid fa-circle-notch fa-spin text-brand-600"></i> ${esc(text)}...
            </div></div>`;
    }

    function render() {
        const days = (advice && advice.days) || [];
        const hasAdvice = days.length > 0;
        const general = advice && advice.general;

        root.innerHTML = `
        <div class="${CLS.card} p-5">
            <div class="flex items-center justify-between gap-2">
                <h2 class="text-lg font-bold"><i class="fa-solid fa-cloud-sun text-brand-600"></i> Советы по погоде</h2>
                <button data-act="refresh" class="${CLS.btn} ${CLS.ghost} px-3 py-1.5 text-sm" ${loading || !ctx.owner ? 'disabled' : ''}>
                    <i class="fa-solid ${hasAdvice ? 'fa-rotate' : 'fa-wand-magic-sparkles'}"></i>
                    ${hasAdvice ? 'Обновить' : 'Спросить AI'}</button>
            </div>
            ${hasAdvice ? `<div class="mt-4 space-y-3">
                ${days.map((d) => {
                    const v = verdictOf(d.verdict);
                    return `<div class="rounded-xl border border-slate-100 p-3">
                        <div class="flex items-center justify-between gap-2">
                            <span class="text-sm font-semibold text-slate-700">${esc(formatDate(d.date))}</span>
                            <span class="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold ${v.cls}">
                                <i class="fa-solid ${v.icon}"></i>${esc(v.label)}</span>
                        </div>
                        <p class="mt-1 text-sm text-slate-600">${esc(d.advice || '')}</p>
                    </div>`;
                }).join('')}
                ${general ? `<div class="mt-3 rounded-xl bg-sky-50 px-4 py-3 text-sm text-sky-800">
                    <span class="font-semibold"><i class="fa-solid fa-lightbulb"></i> Общий совет:</span> ${esc(general)}</div>` : ''}
                ${advice.generatedAt ? `<div class="mt-2 text-xs text-slate-400">Сформировано ${esc(new Date(advice.generatedAt).toLocaleString('ru-RU'))}</div>` : ''}
            </div>` : `<p class="mt-3 text-sm text-slate-500">
                Нейросеть сверит план поездки с прогнозом погоды и подскажет, какие дни стоит скорректировать.</p>`}
        </div>`;
    }

    async function load() {
        try {
            advice = await get(`/api/v1/trips/${ctx.id}/weather-advice`);
        } catch (err) {
            if (err instanceof ApiError && err.status === 404) {
                advice = null;
            } else if (err instanceof ApiError) {
                root.innerHTML = `<div class="${CLS.card} p-5">
                    <h2 class="text-lg font-bold"><i class="fa-solid fa-cloud-sun text-brand-600"></i> Советы по погоде</h2>
                    <p class="mt-2 text-sm text-slate-500">${esc(err.message)}</p></div>`;
                return;
            } else {
                throw err;
            }
        }
        render();
    }

    async function generate() {
        if(loading || !ctx.owner || !ctx.editable) return;
        loading = true;
        if(!await confirmDialog('Спросить ИИ о погоде? Используется квота погодных советов. Маршрут не изменится.',{confirmText:'Спросить'})){loading=false;return;}
        if(!root.isConnected||!ctx.editable){loading=false;return;}
        renderLoading('Нейросеть сверяет план с прогнозом');
        try {
            advice = await post(`/api/v1/trips/${ctx.id}/weather-advice`,undefined,{retry:false});
            render();
            toast('Совет по погоде готов', 'success');
        } catch (err) {
            if (err instanceof ApiError) {
                toast(err.message, 'error');
                render();
            } else {
                throw err;
            }
        } finally {
            loading = false;
            if(root.isConnected)render();
        }
    }

    root.addEventListener('click', async (event) => {
        if (!ctx.owner || !event.target.closest('[data-act="refresh"]')) return;
        await generate();
    });

    load();
}
