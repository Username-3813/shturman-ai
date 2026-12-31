import {get, post, del, ApiError} from '../api.js';
import {CLS, esc, spinner} from '../ui.js';
import {idempotencyKey} from './idempotency.js';
import {PreparationSession, QUESTIONS, MODES, readFields} from './preparation-session.js';

const selected = (value, opt) => value === opt ? ' selected' : '';
const options = (value, choices) => choices.map(([k,label]) => '<option value="' + esc(k) + '"' +
    selected(value || '', k) + '>' + esc(label) + '</option>').join('');
const input = (f, name, label, type, attrs = '') =>
    '<label class="block"><span class="' + CLS.label + '">' + esc(label) + '</span><input class="' + CLS.input +
    '" name="' + name + '" type="' + type + '" value="' + esc(f[name]) + '" ' + attrs + '></label>';
const select = (f, name, label, choices) =>
    '<label class="block"><span class="' + CLS.label + '">' + esc(label) + '</span><select class="' + CLS.input +
    '" name="' + name + '">' + options(f[name], choices) + '</select></label>';
const btn = (label, action, cls = CLS.ghost, disabled = false) => '<button type="button" data-action="' + action +
    '" class="' + CLS.btn + ' ' + cls + '"' + (disabled?' disabled':'') + '>' + label + '</button>';

export async function render(container, params = []) {
    const root = document.createElement('section');
    root.className = 'mx-auto max-w-5xl px-4 py-8';
    container.replaceChildren(root);
    root.innerHTML = spinner('Открываем черновик...');
    let storage; try { storage = sessionStorage; } catch (_) {}
    const session = new PreparationSession({get, post, del, key:idempotencyKey, storage});
    let dirty = false, message = '', consent = false, acknowledge = false, busy = false, alert = '';
    let formFields = null, needsRefresh = false, lastSent = '';
    const active = () => root.isConnected;
    const button = action => root.querySelector('[data-action="' + action + '"]');

    function draw() {
        if (!active()) return;
        const v = session.view;
        if (!v) return;
        if (v.state !== 'OPEN') {
            root.innerHTML = '<div class="' + CLS.card + ' p-6"><h1 class="text-xl font-bold">' +
                (v.state === 'CREATED' ? 'Поездка создана' : 'Черновик закрыт') + '</h1><p class="mt-2 text-slate-600">' +
                (v.state === 'CREATED' ? 'Маршрут ещё не сгенерирован. Открой поездку и настрой её перед отдельным запуском.' : 'Можно начать новую подготовку.') +
                '</p><a class="' + CLS.btn + ' ' + CLS.primary + ' mt-5" href="' +
                (v.state === 'CREATED' && Number.isSafeInteger(v.createdTripId) ? '#/trips/' + v.createdTripId : '#/prepare') + '">' +
                (v.state === 'CREATED' ? 'Открыть поездку' : 'Начать заново') + '</a></div>';
            return;
        }
        const f = formFields || v.fields || {};
        const interests = Array.isArray(f.interests) ? f.interests.join(', ') : '';
        const unresolved = (v.questions || []).includes('REVIEW_UNRESOLVED_REQUIREMENTS');
        const questions = (v.questions || []).map(q => '<li>' + esc(QUESTIONS[q] || 'Уточни параметры поездки (' + q + ')') + '</li>').join('');
        const hints = (v.searchHints || []).map(h => '<li>' + esc(h.text) + (h.kind === 'NAME' ? ' (название для поиска)' : ' (категория поиска)') + '</li>').join('');
        const pending = session.pending;
        const locked = busy || !!pending || needsRefresh;
        root.innerHTML = '<a href="#/" class="text-brand-700 text-sm">← К ручной форме</a>' +
            '<h1 class="mt-3 text-3xl font-bold">Подготовка поездки</h1><p class="mt-2 text-slate-600">Расскажи о путешествии или заполни форму. Мы не создаём маршрут без отдельного подтверждения.</p>' +
            '<p class="mt-2 text-sm text-slate-500">Сохранённая версия ' + esc(v.version) + ' · Черновик хранится 24 часа после изменения.</p>' +
            (alert ? '<p class="mt-4 rounded-xl bg-amber-50 p-4 text-amber-900" role="alert">' + esc(alert) + '</p>' : '') +
            (pending ? '<div class="mt-4 rounded-xl border border-amber-200 bg-amber-50 p-4"><p>Результат предыдущего запроса не подтверждён. Не отправляй новое сообщение, пока не проверишь черновик. Повтор использует прежний ключ, а не новый платный запрос.</p><div class="mt-3 flex flex-wrap gap-2">' +
             btn('Проверить состояние','refresh',CLS.ghost,busy) + (pending.body ? btn('Повторить тот же запрос','retry',CLS.ghost,busy) : '') +
             btn('Продолжить вручную','abandon',CLS.ghost,busy) + '</div></div>' : '') +
            '<div class="mt-5 grid gap-5 lg:grid-cols-2"><div class="' + CLS.card + ' p-5"><h2 class="text-xl font-bold">Диалог с ИИ</h2>' +
            '<p class="mt-2 text-sm text-slate-600">Например: «Казань, с 10 по 12 мая, двое взрослых без детей, 25 000 ₽, музеи и прогулки». Не вводи контакты, адреса проживания, пароли и ключи.</p>' +
            (lastSent ? '<div class="mt-4 rounded-xl bg-brand-50 p-3 whitespace-pre-wrap break-words"><p class="mb-1 text-xs font-semibold text-brand-700">Последнее сообщение (только на этом экране)</p>' + esc(lastSent) + '</div>' : '') +
            '<label class="mt-4 block"><span class="' + CLS.label + '">Сообщение (до 2000 символов)</span>' +
            '<textarea id="preparation-message" rows="5" maxlength="2000" class="' + CLS.input + '"' +(locked?' disabled':'')+'>' + esc(message) + '</textarea></label>' +
            '<p id="preparation-count" class="text-right text-xs text-slate-500">' + [...message].length + '/2000</p>' +
            '<label class="mt-3 flex gap-2 text-sm"><input type="checkbox" id="preparation-consent"' + (consent?' checked':'') + (locked?' disabled':'') + '> Согласен отправить этот текст ИИ. Используется личная квота.</label>' +
            '<div class="mt-4">' + btn('Отправить ИИ','ai',CLS.primary,locked || !consent || !message.trim()) + '</div>' +
            (MODES[v.mode] ? '<p role="status" class="mt-4 text-sm text-slate-600">' + esc(MODES[v.mode]) + '</p>' : '') +
            '<div class="mt-5"><h3 class="font-semibold">Что нужно уточнить</h3>' +
            (questions ? '<ul class="mt-2 list-disc space-y-1 pl-5 text-sm text-slate-700">' + questions + '</ul>' : '<p class="mt-2 text-sm text-emerald-700">Обязательные параметры уточнены.</p>') + '</div>' +
            '<h3 class="mt-5 font-semibold">Поисковые подсказки</h3><p class="text-xs text-slate-500">Это запросы для поиска, не подтверждённые места маршрута.</p>' +
            (hints ? '<ul class="mt-2 list-disc pl-5 text-sm">' + hints + '</ul>' + btn('Очистить подсказки','clear',CLS.ghost,locked || dirty) : '<p class="mt-2 text-sm text-slate-500">Пока нет.</p>') + '</div>' +
            '<form id="preparation-form" class="' + CLS.card + ' p-5"><h2 class="text-xl font-bold">Параметры поездки</h2>' +
            '<p class="mb-4 mt-2 text-sm text-slate-600">Пустые поля означают «неизвестно». Бюджет на всю группу без проживания и междугородних билетов.</p>' +
            '<fieldset class="grid gap-3 sm:grid-cols-2"' + (locked?' disabled':'') + '>' +
            input(f,'city','Город','text','maxlength="100"') + input(f,'startDate','Дата начала','date') +
            input(f,'endDate','Дата окончания','date') + input(f,'budget','Бюджет, ₽','number','min="0" max="9999999999.99" step="0.01"') +
            input(f,'adultsCount','Взрослых','number','min="1" max="20" step="1"') +
            input(f,'childrenCount','Детей (0, если нет)','number','min="0" max="19" step="1"') +
            select(f,'pace','Темп',[['','Не выбран'],['SLOW','Спокойный'],['MODERATE','Умеренный'],['INTENSE','Насыщенный']]) +
            select(f,'transportPreference','Транспорт',[['','Не выбран'],['WALK','Пешком'],['PUBLIC_TRANSPORT','Общественный'],['TAXI','Такси'],['CARSHARING','Каршеринг'],['COMBINED','Смешанный']]) +
            input(f,'maxDailyWalkingKm','Макс. пешком, км/день','number','min="1" max="50" step="1"') +
            '<label class="block sm:col-span-2"><span class="' + CLS.label + '">Интересы через запятую (до 20)</span><input class="' + CLS.input + '" name="interests" value="' + esc(interests) + '"></label></fieldset>' +
            (unresolved ? '<label class="mt-4 flex gap-2 text-sm"><input type="checkbox" id="preparation-ack"' + (acknowledge?' checked':'') + (locked?' disabled':'') + '> Я проверил ограничения. Подтверждаю ручные параметры вместо неразобранных пожеланий.</label>' : '') +
            '<div class="mt-5 flex flex-wrap gap-2">' + btn('Сохранить без ИИ','save',CLS.ghost,locked) +
            btn('Подтвердить поездку','confirm',CLS.primary,locked || dirty || !session.canConfirm) + '</div>' +
            '<p id="preparation-save-hint" class="mt-2 text-xs text-slate-500">' + (dirty?'Сначала сохрани изменённые параметры.':'Подтверждение создаёт только черновик поездки, без генерации.') + '</p>' +
            '</form></div><div class="mt-5 flex flex-wrap gap-3">' + btn('Обновить черновик','refresh',CLS.ghost,busy) + btn('Отменить черновик','cancel',CLS.ghost,locked) + '</div>';

        const form = root.querySelector('#preparation-form');
        const refreshButtons = () => {
            if (button('confirm')) button('confirm').disabled = dirty || !session.canConfirm || busy || needsRefresh;
            if (button('ai')) button('ai').disabled = busy || !!session.pending || needsRefresh || !consent || !message.trim();
            if (button('clear')) button('clear').disabled = dirty || busy || !!session.pending || needsRefresh;
            root.querySelector('#preparation-save-hint').textContent = dirty ? 'Сначала сохрани изменённые параметры.' : 'Подтверждение создаёт только черновик поездки, без генерации.';
        };
        form.addEventListener('submit', event => event.preventDefault());
        form.addEventListener('input', () => { dirty = true; formFields = readFields(form); refreshButtons(); });
        root.querySelector('#preparation-message').addEventListener('input', event => {
            message = event.target.value; root.querySelector('#preparation-count').textContent = [...message].length + '/2000'; refreshButtons();
        });
        root.querySelector('#preparation-consent').addEventListener('change', event => { consent = event.target.checked; refreshButtons(); });
        root.querySelector('#preparation-ack')?.addEventListener('change', event => { acknowledge = event.target.checked; refreshButtons(); });
        root.querySelectorAll('[data-action]').forEach(el => el.addEventListener('click', () => act(el.dataset.action, form)));
    }

    async function act(action, form) {
        if (busy || !active() || (needsRefresh && action !== 'refresh')) return;
        if ((action === 'save' || action === 'ai') && !form.reportValidity()) return;
        if (action === 'confirm' && (dirty || !session.canConfirm)) return;
        if (action === 'cancel' && !window.confirm('Отменить текущий черновик подготовки?')) return;
        if (action === 'refresh' && dirty && !window.confirm('Загрузить сохранённую версию без несохранённых правок?')) return;
        if (action === 'abandon' && !window.confirm('Исход предыдущего запроса может быть неизвестен. Продолжить вручную после проверки состояния? Не повторяй тот же запрос ИИ с новым ключом.')) return;
        busy = true; alert = '';
        const sentMessage = action === 'ai' ? message : action === 'retry' ? session.pending?.body?.message : null;
        draw();
        try {
            let result;
            if (action === 'save') result = await session.turn(formFields || readFields(form), null, acknowledge);
            else if (action === 'ai') result = await session.turn(dirty ? formFields : null, message, false);
            else if (action === 'confirm') result = await session.confirm();
            else if (action === 'retry') result = await session.retry();
            else if (action === 'refresh') result = await session.refresh();
            else if (action === 'cancel') result = await session.cancel();
            else if (action === 'clear') result = await session.turn(null, null, false, true);
            else if (action === 'abandon') {
                result = await session.refresh();
                if (session.pending) session.abandon();
            }
            if (result) {
                dirty = false; formFields = null; acknowledge = false; needsRefresh = false;
                if (sentMessage) lastSent = sentMessage;
                if (action === 'ai' || action === 'retry' || action === 'abandon') {message = ''; consent = false;}
            }
        } catch (error) {
            alert = error.message || 'Не удалось выполнить запрос';
            if (error instanceof ApiError && error.status === 409 && !session.pending) {
                alert += ' Загрузи актуальную версию; не подтверждай устаревшие параметры.';
                needsRefresh = true;
            }
            if (session.pending) alert += ' Проверь состояние черновика или повтори только предыдущий запрос.';
            if (error instanceof ApiError && error.retryAfter) alert += ' Повтор возможен не ранее чем через ' + error.retryAfter + ' сек.';
        } finally { busy = false; draw(); }
    }

    try {
        await session.open(params[0]);
        if (!active()) return;
        if (!params[0]) history.replaceState(null, '', '#/prepare/' + encodeURIComponent(session.view.id));
        draw();
    } catch (error) {
        if (active()) root.innerHTML = '<div role="alert" class="rounded-xl bg-rose-50 p-5 text-rose-700">' + esc(error.message) +
            '</div><a href="#/prepare" class="' + CLS.btn + ' ' + CLS.ghost + ' mt-3">Открыть текущий черновик</a> <a href="#/">Ручная форма</a>';
    }
}
