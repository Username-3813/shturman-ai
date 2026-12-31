import {ApiError, isLoggedIn, post} from '../api.js';
import {
    CLS, addDays, clearFieldErrors, daysBetween, esc, formatMoney, setBusy,
    showFieldErrors, toIsoDate, toast
} from '../ui.js';

const DRAFT_KEY = 'tp.draft';
const SUGGESTED = ['история', 'еда', 'природа', 'музеи', 'прогулки', 'шопинг', 'архитектура'];

const POPULAR = [
    {city: 'Казань', note: 'Кремль, татарская кухня, набережная', icon: 'fa-mosque'},
    {city: 'Санкт-Петербург', note: 'Музеи, мосты, белые ночи', icon: 'fa-landmark'},
    {city: 'Сочи', note: 'Море, горы, парки', icon: 'fa-umbrella-beach'},
    {city: 'Калининград', note: 'Янтарь, готика, побережье', icon: 'fa-water'},
    {city: 'Нижний Новгород', note: 'Кремль, Волга, Покровка', icon: 'fa-city'},
    {city: 'Екатеринбург', note: 'Граница Европы и Азии, арт-объекты', icon: 'fa-building'}
];

const EXAMPLE_DAYS = [
    {title: 'День 1. Знакомство', items: ['Казанский Кремль и мечеть Кул-Шариф', 'Обед в Старо-Татарской слободе', 'Закат на набережной Казанки']},
    {title: 'День 2. Город изнутри', items: ['Музей и улица Баумана', 'Прогулка по Кабану', 'Ужин с татарской кухней']},
    {title: 'День 3. Лёгкий финал', items: ['Утренний кофе и сувениры', 'Остров-град Свияжск', 'Дорога домой']}
];

function loadDraft() {
    try {
        return JSON.parse(sessionStorage.getItem(DRAFT_KEY));
    } catch (e) {
        return null;
    }
}

function nextFriday() {
    const today = new Date();
    return addDays(today, (5 - today.getDay() + 7) % 7);
}

export async function render(container) {
    const draft = loadDraft() || {};
    const state = {
        interests: Array.isArray(draft.interests) ? [...draft.interests] : [],
        withChildren: Boolean(draft.withChildren)
    };
    const todayIso = toIsoDate(new Date());

    container.innerHTML = `
    <section class="relative overflow-hidden bg-gradient-to-br from-indigo-600 via-violet-600 to-fuchsia-500 text-white">
        <div class="pointer-events-none absolute inset-0 opacity-20"
             style="background-image: radial-gradient(circle at 20% 20%, white 0, transparent 40%), radial-gradient(circle at 85% 65%, white 0, transparent 35%);"></div>
        <div class="relative mx-auto max-w-6xl px-4 pb-32 pt-14 text-center">
            <p class="inline-flex items-center gap-2 rounded-full bg-white/15 px-4 py-1 text-sm backdrop-blur">
                <i class="fa-solid fa-wand-magic-sparkles"></i> AI-помощник для путешествий по России
            </p>
            <h1 class="mt-5 text-4xl font-extrabold tracking-tight sm:text-5xl">Спланируй идеальную поездку за пару минут</h1>
            <p class="mx-auto mt-4 max-w-2xl text-lg text-white/85">
                Укажи город, даты и бюджет. Мы составим маршрут по дням, посчитаем расходы на всю группу и подготовим PDF.
            </p>
        </div>
    </section>

    <section class="relative mx-auto -mt-24 max-w-4xl px-4">
        <div class="${CLS.card} mb-4 p-5 flex flex-wrap items-center justify-between gap-3"><div><h2 class="text-xl font-bold">Подготовь поездку в диалоге</h2><p class="text-sm text-slate-600">Расскажи о планах ИИ или уточни параметры без ИИ. Поездка создаётся только после подтверждения.</p></div><a href="#/prepare" class="${CLS.btn} ${CLS.primary}">Начать диалог</a></div>
        <div class="${CLS.card} mb-4 p-5 flex flex-wrap items-center justify-between gap-3"><div><h2 class="text-xl font-bold">Попробуй деморежим</h2><p class="text-sm text-slate-600">Пять готовых маршрутов, условные расходы и имитация ИИ. Без регистрации и платных API.</p></div><a href="#/demo" class="${CLS.btn} ${CLS.ghost}">Открыть демо</a></div>
        <form id="trip-form" class="${CLS.card} fade-in p-6 shadow-xl sm:p-8" novalidate>
            <h2 class="mb-4 text-xl font-bold">Ручная форма без диалога</h2>
            <div class="mb-5 flex flex-wrap items-center gap-2" id="quick-filters">
                <span class="mr-1 text-sm font-medium text-slate-500">Быстрый выбор:</span>
                <button type="button" data-quick="weekend" class="rounded-full border border-slate-200 px-4 py-1.5 text-sm transition hover:border-brand-500 hover:text-brand-700">Выходные</button>
                <button type="button" data-quick="week" class="rounded-full border border-slate-200 px-4 py-1.5 text-sm transition hover:border-brand-500 hover:text-brand-700">Неделя</button>
                <button type="button" data-quick="budget" class="rounded-full border border-slate-200 px-4 py-1.5 text-sm transition hover:border-brand-500 hover:text-brand-700">Бюджетно</button>
                <button type="button" data-quick="kids" id="kids-chip" class="rounded-full border border-slate-200 px-4 py-1.5 text-sm transition hover:border-brand-500 hover:text-brand-700">С детьми</button>
            </div>

            <div class="grid gap-4 sm:grid-cols-2">
                <div class="sm:col-span-2">
                    <label class="${CLS.label}" for="city">Куда едем?</label>
                    <input id="city" name="city" list="city-list" class="${CLS.input}" placeholder="Например, Казань" autocomplete="off" value="${esc(draft.city || '')}">
                    <datalist id="city-list">${POPULAR.map((p) => `<option value="${esc(p.city)}"></option>`).join('')}</datalist>
                    <p class="mt-1 text-sm text-rose-600" data-error-for="city"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="startDate">Дата начала</label>
                    <input id="startDate" name="startDate" type="date" min="${todayIso}" class="${CLS.input}" value="${esc(draft.startDate || '')}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="startDate"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="endDate">Дата окончания</label>
                    <input id="endDate" name="endDate" type="date" min="${todayIso}" class="${CLS.input}" value="${esc(draft.endDate || '')}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="endDate"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="adultsCount">Взрослых</label>
                    <input id="adultsCount" name="adultsCount" type="number" min="1" max="20" class="${CLS.input}" value="${esc(draft.adultsCount || 2)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="adultsCount"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="childrenCount">Детей (для ставок и темпа)</label>
                    <input id="childrenCount" name="childrenCount" type="number" min="0" max="20" class="${CLS.input}" value="${esc(draft.childrenCount || 0)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="childrenCount"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="budget">Бюджет на всю группу, ₽</label>
                    <input id="budget" name="budget" type="number" min="0" step="100" class="${CLS.input}" placeholder="25000" value="${esc(draft.budget || '')}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="budget"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="pace">Темп поездки (ТЗ 0.4)</label>
                    <select id="pace" name="pace" class="${CLS.input}">
                        <option value="SLOW">Спокойный (3–5 мест в день)</option>
                        <option value="MODERATE" selected>Умеренный (5–7 мест в день)</option>
                        <option value="INTENSE">Насыщенный (7–10 мест в день)</option>
                        <option value="INDIVIDUAL">Индивидуальный</option>
                    </select>
                    <p class="mt-1 text-sm text-rose-600" data-error-for="pace"></p>
                </div>
                <div class="sm:col-span-2">
                    <label class="${CLS.label}" for="title">Название (необязательно)</label>
                    <input id="title" name="title" class="${CLS.input}" maxlength="255" placeholder="Выходные в Казани" value="${esc(draft.title || '')}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="title"></p>
                </div>
                <div class="sm:col-span-2">
                    <label class="${CLS.label}" for="interest-input">Интересы</label>
                    <div id="interest-chips" class="mb-2 flex flex-wrap gap-2"></div>
                    <input id="interest-input" class="${CLS.input}" maxlength="50" placeholder="Напиши интерес и нажми Enter">
                    <div class="mt-2 flex flex-wrap gap-2">
                        ${SUGGESTED.map((s) => `<button type="button" data-suggest="${esc(s)}" class="rounded-full bg-slate-100 px-3 py-1 text-xs text-slate-600 transition hover:bg-brand-100 hover:text-brand-700">+ ${esc(s)}</button>`).join('')}
                    </div>
                    <p class="mt-1 text-sm text-rose-600" data-error-for="interests"></p>
                </div>
            </div>

            <p class="mt-4 hidden rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700" data-form-error></p>
            <button type="submit" class="${CLS.btn} ${CLS.primary} mt-6 w-full py-3.5 text-lg">
                <i class="fa-solid fa-route"></i> Создать поездку
            </button>
        </form>
    </section>

    <section class="mx-auto mt-12 grid max-w-4xl gap-4 px-4 text-center sm:grid-cols-3">
        <div class="${CLS.card} p-5">
            <div class="text-3xl font-extrabold text-brand-600">1–14</div>
            <div class="mt-1 text-sm text-slate-500">дней в одной поездке</div>
        </div>
        <div class="${CLS.card} p-5">
            <div class="text-3xl font-extrabold text-brand-600">Россия</div>
            <div class="mt-1 text-sm text-slate-500">планирование по городам</div>
        </div>
        <div class="${CLS.card} p-5">
            <div class="text-3xl font-extrabold text-brand-600">PDF</div>
            <div class="mt-1 text-sm text-slate-500">и ссылка для друзей</div>
        </div>
    </section>

    <section class="mx-auto mt-16 max-w-6xl px-4">
        <h2 class="text-2xl font-bold">Популярные направления</h2>
        <p class="mt-1 text-slate-500">Нажми на карточку, и город подставится в форму.</p>
        <div class="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            ${POPULAR.map((p) => `
            <button type="button" data-city="${esc(p.city)}" class="${CLS.card} group p-5 text-left transition hover:-translate-y-0.5 hover:shadow-md">
                <div class="flex h-11 w-11 items-center justify-center rounded-xl bg-brand-50 text-brand-600 transition group-hover:bg-brand-600 group-hover:text-white">
                    <i class="fa-solid ${esc(p.icon)}"></i>
                </div>
                <div class="mt-3 text-lg font-semibold">${esc(p.city)}</div>
                <div class="text-sm text-slate-500">${esc(p.note)}</div>
            </button>`).join('')}
        </div>
    </section>

    <section class="mx-auto mt-16 max-w-6xl px-4">
        <h2 class="text-2xl font-bold">Пример маршрута на выходные</h2>
        <p class="mt-1 text-slate-500">Иллюстративный пример на три дня, не проверенный маршрут.</p>
        <div class="mt-6 grid gap-4 md:grid-cols-3">
            ${EXAMPLE_DAYS.map((day) => `
            <div class="${CLS.card} p-5">
                <div class="mb-3 font-semibold text-brand-700">${esc(day.title)}</div>
                <ul class="space-y-2 text-sm text-slate-600">
                    ${day.items.map((item) => `<li class="flex gap-2"><i class="fa-solid fa-location-dot mt-0.5 text-fuchsia-500"></i><span>${esc(item)}</span></li>`).join('')}
                </ul>
            </div>`).join('')}
        </div>
    </section>`;

    const form = container.querySelector('#trip-form');
    const chipsBox = container.querySelector('#interest-chips');
    const interestInput = container.querySelector('#interest-input');
    const kidsChip = container.querySelector('#kids-chip');

    function renderChips() {
        chipsBox.innerHTML = state.interests.map((interest, index) => `
            <span class="inline-flex items-center gap-2 rounded-full bg-brand-50 px-3 py-1 text-sm text-brand-700">
                ${esc(interest)}
                <button type="button" data-remove="${index}" class="text-brand-500 hover:text-rose-600" aria-label="Убрать">
                    <i class="fa-solid fa-xmark"></i>
                </button>
            </span>`).join('');
        kidsChip.classList.toggle('bg-brand-600', state.withChildren);
        kidsChip.classList.toggle('text-white', state.withChildren);
        kidsChip.classList.toggle('border-brand-600', state.withChildren);
    }

    function addInterest(value) {
        const interest = value.trim();
        if (!interest) {
            return;
        }
        if (state.interests.length >= 20) {
            toast('Не больше 20 интересов', 'error');
            return;
        }
        if (!state.interests.some((item) => item.toLowerCase() === interest.toLowerCase())) {
            state.interests.push(interest);
        }
        renderChips();
    }

    interestInput.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' || event.key === ',') {
            event.preventDefault();
            addInterest(interestInput.value);
            interestInput.value = '';
        }
    });
    interestInput.addEventListener('blur', () => {
        addInterest(interestInput.value);
        interestInput.value = '';
    });
    chipsBox.addEventListener('click', (event) => {
        const button = event.target.closest('[data-remove]');
        if (button) {
            const removed = state.interests.splice(Number(button.dataset.remove), 1)[0];
            if (removed && removed.toLowerCase() === 'с детьми') {
                state.withChildren = false;
            }
            renderChips();
        }
    });
    container.addEventListener('click', (event) => {
        const suggest = event.target.closest('[data-suggest]');
        if (suggest) {
            addInterest(suggest.dataset.suggest);
        }
        const city = event.target.closest('[data-city]');
        if (city) {
            form.city.value = city.dataset.city;
            window.scrollTo({top: 0, behavior: 'smooth'});
            form.city.focus();
        }
    });

    form.querySelector('#quick-filters').addEventListener('click', (event) => {
        const button = event.target.closest('[data-quick]');
        if (!button) {
            return;
        }
        const kind = button.dataset.quick;
        if (kind === 'weekend') {
            const friday = nextFriday();
            form.startDate.value = toIsoDate(friday);
            form.endDate.value = toIsoDate(addDays(friday, 2));
        } else if (kind === 'week') {
            const start = addDays(new Date(), 7);
            form.startDate.value = toIsoDate(start);
            form.endDate.value = toIsoDate(addDays(start, 6));
        } else if (kind === 'budget') {
            if (!form.startDate.value || !form.endDate.value || form.endDate.value < form.startDate.value) {
                toast('Сначала выбери даты поездки', 'info');
                return;
            }
            const people = (Number(form.adultsCount.value) || 1) + (Number(form.childrenCount.value) || 0);
            form.budget.value = 2000 * daysBetween(form.startDate.value, form.endDate.value) * people;
            toast('Пример лимита: 2 000 ₽ на человека в день, не расчёт реальных цен', 'info');
        } else if (kind === 'kids') {
            state.withChildren = !state.withChildren;
            if (state.withChildren) {
                addInterest('с детьми');
            } else {
                state.interests = state.interests.filter((item) => item.toLowerCase() !== 'с детьми');
            }
            renderChips();
        }
    });

    function readForm() {
        const adults = Number(form.adultsCount.value) || 1;
        const children = Number(form.childrenCount.value) || 0;
        return {
            city: form.city.value.trim(),
            startDate: form.startDate.value,
            endDate: form.endDate.value,
            adultsCount: adults,
            childrenCount: children,
            peopleCount: adults + children,
            pace: form.pace ? form.pace.value : null,
            budget: form.budget.value,
            title: form.title.value.trim(),
            interests: [...state.interests],
            withChildren: state.withChildren || children > 0
        };
    }

    function validate(data) {
        const problems = [];
        if (!data.city) {
            problems.push({field: 'city', message: 'Укажи город'});
        }
        if (!data.startDate) {
            problems.push({field: 'startDate', message: 'Укажи дату начала'});
        }
        if (!data.endDate) {
            problems.push({field: 'endDate', message: 'Укажи дату окончания'});
        }
        if (data.startDate && data.endDate && data.endDate < data.startDate) {
            problems.push({field: 'endDate', message: 'Дата окончания раньше даты начала'});
        }
        const adults = Number(data.adultsCount);
        if (!Number.isInteger(adults) || adults < 1 || adults > 20) {
            problems.push({field: 'adultsCount', message: 'От 1 до 20 взрослых'});
        }
        const children = Number(data.childrenCount);
        if (!Number.isInteger(children) || children < 0 || children > 20) {
            problems.push({field: 'childrenCount', message: 'От 0 до 20 детей'});
        }
        if (data.budget === '' || Number(data.budget) < 0 || Number.isNaN(Number(data.budget))) {
            problems.push({field: 'budget', message: 'Укажи бюджет, не меньше 0'});
        }
        return problems;
    }

    form.addEventListener('submit', async (event) => {
        event.preventDefault();
        clearFieldErrors(form);
        const data = readForm();
        const problems = validate(data);
        if (problems.length) {
            showFieldErrors(form, problems);
            return;
        }

        if (!isLoggedIn()) {
            sessionStorage.setItem(DRAFT_KEY, JSON.stringify(data));
            sessionStorage.setItem('tp.next', '#/');
            toast('Войди или зарегистрируйся, чтобы создать поездку', 'info');
            location.hash = '#/login';
            return;
        }

        const button = form.querySelector('button[type="submit"]');
        setBusy(button, true, 'Создаем поездку...');
        try {
            const trip = await post('/api/v1/trips', {
                title: data.title || `Поездка: ${data.city}`,
                city: data.city,
                startDate: data.startDate,
                endDate: data.endDate,
                budget: Number(data.budget),
                peopleCount: data.peopleCount,
                adultsCount: Number(data.adultsCount),
                childrenCount: Number(data.childrenCount),
                pace: data.pace || null,
                interests: data.interests
            });
            localStorage.setItem('tp.prefs.' + trip.id, JSON.stringify({withChildren: data.withChildren}));
            sessionStorage.removeItem(DRAFT_KEY);
            toast(`Поездка создана: ${formatMoney(trip.budget)} на ${trip.peopleCount} чел.`, 'success');
            location.hash = '#/trips';
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            const rest = showFieldErrors(form, err.details);
            if (!err.details.length || rest.length) {
                const box = form.querySelector('[data-form-error]');
                box.textContent = err.message;
                box.classList.remove('hidden');
            }
        } finally {
            setBusy(button, false);
        }
    });

    renderChips();
}