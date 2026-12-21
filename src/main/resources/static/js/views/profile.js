import {clearTokens, ApiError, get, patch} from '../api.js';
import {CLS, clearFieldErrors, esc, setBusy, showFieldErrors, spinner, toast} from '../ui.js';
import {logout} from './auth.js';

export async function render(container) {
    container.innerHTML = `<section class="mx-auto max-w-2xl px-4 py-10">${spinner('Загружаем профиль...')}</section>`;
    const user = await get('/api/v1/users/me');
    renderLimits();

    container.innerHTML = `
    <section class="fade-in mx-auto max-w-2xl px-4 py-10 space-y-6">
        <div class="${CLS.card} p-6 sm:p-8">
            <div class="mb-5 flex items-center gap-4">
                <div class="flex h-14 w-14 items-center justify-center rounded-2xl bg-gradient-to-br from-brand-600 to-fuchsia-500 text-xl font-bold text-white">
                    ${esc((user.fullName || '?').trim().charAt(0).toUpperCase())}
                </div>
                <div>
                    <h1 class="text-xl font-bold">${esc(user.fullName)}</h1>
                    <p class="text-sm text-slate-500">${esc(user.email)}</p>
                </div>
            </div>
            <form id="name-form" class="space-y-4" novalidate>
                <div>
                    <label class="${CLS.label}" for="fullName">Имя</label>
                    <input id="fullName" name="fullName" class="${CLS.input}" maxlength="255" value="${esc(user.fullName)}">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="fullName"></p>
                </div>
                <button type="submit" class="${CLS.btn} ${CLS.primary}">Сохранить имя</button>
            </form>
        </div>

        <div class="${CLS.card} p-6 sm:p-8" id="limits-card">
            <h2 class="mb-4 text-lg font-semibold"><i class="fa-solid fa-gauge-high text-brand-600"></i> Мои лимиты (ТЗ 0.9)</h2>
            <div id="limits-body" class="space-y-3 text-sm text-slate-600">${spinner('Загружаем лимиты...')}</div>
        </div>

        <div class="${CLS.card} p-6 sm:p-8">
            <h2 class="mb-4 text-lg font-semibold">Смена пароля</h2>
            <form id="password-form" class="space-y-4" novalidate>
                <div>
                    <label class="${CLS.label}" for="currentPassword">Текущий пароль</label>
                    <input id="currentPassword" name="currentPassword" type="password" class="${CLS.input}" autocomplete="current-password">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="currentPassword"></p>
                </div>
                <div>
                    <label class="${CLS.label}" for="newPassword">Новый пароль</label>
                    <input id="newPassword" name="newPassword" type="password" class="${CLS.input}" autocomplete="new-password">
                    <p class="mt-1 text-sm text-rose-600" data-error-for="newPassword"></p>
                </div>
                <p class="text-xs text-slate-500">Минимум 8 символов, хотя бы одна буква и одна цифра. После смены пароля нужно войти заново.</p>
                <button type="submit" class="${CLS.btn} ${CLS.primary}">Сменить пароль</button>
            </form>
        </div>

        <div class="text-center">
            <button id="logout" class="${CLS.btn} ${CLS.ghost}"><i class="fa-solid fa-right-from-bracket"></i> Выйти</button>
        </div>
    </section>`;

    async function save(form, body, onSuccess) {
        clearFieldErrors(form);
        const button = form.querySelector('button[type="submit"]');
        setBusy(button, true, 'Сохраняем...');
        try {
            await patch('/api/v1/users/me', body);
            await onSuccess();
        } catch (err) {
            if (!(err instanceof ApiError)) {
                throw err;
            }
            const rest = showFieldErrors(form, err.details);
            if (!err.details.length || rest.length) {
                toast(err.message, 'error');
            }
        } finally {
            setBusy(button, false);
        }
    }

    const nameForm = container.querySelector('#name-form');
    nameForm.addEventListener('submit', (event) => {
        event.preventDefault();
        const fullName = nameForm.fullName.value.trim();
        if (!fullName) {
            showFieldErrors(nameForm, [{field: 'fullName', message: 'Укажи имя'}]);
            return;
        }
        save(nameForm, {fullName}, async () => {
            toast('Имя сохранено', 'success');
            render(container);
        });
    });

    const passwordForm = container.querySelector('#password-form');
    passwordForm.addEventListener('submit', (event) => {
        event.preventDefault();
        const currentPassword = passwordForm.currentPassword.value;
        const newPassword = passwordForm.newPassword.value;
        const problems = [];
        if (!currentPassword) {
            problems.push({field: 'currentPassword', message: 'Введи текущий пароль'});
        }
        if (newPassword.length < 8 || !/\p{L}/u.test(newPassword) || !/\d/.test(newPassword)) {
            problems.push({field: 'newPassword', message: 'Минимум 8 символов, буква и цифра'});
        }
        if (problems.length) {
            clearFieldErrors(passwordForm);
            showFieldErrors(passwordForm, problems);
            return;
        }
        save(passwordForm, {currentPassword, newPassword}, async () => {
            toast('Пароль изменен. Войди заново', 'success');
            try { await logout(); } catch (_) { clearTokens(true); /* password change already revoked sessions server-side */ }
            location.hash = '#/login';
        });
    });

    container.querySelector('#logout').addEventListener('click', async () => {
        try {
            await logout();
            toast('Ты вышел из аккаунта', 'info');
            location.hash = '#/login';
        } catch (err) {
            toast(err.message || 'Не удалось завершить сессию. Повтори выход', 'error');
        }
    });
}

/** Раздел «Мои лимиты» (ТЗ 5.0, 0.9): остатки дня, месяца, резерва и время сброса. */
async function renderLimits() {
    const body = document.getElementById('limits-body');
    if (!body) return;
    try {
        const limits = await get('/api/v1/limits');
        const rows = (limits.quotas || []).map((q) => {
            const dayText = q.limitDay > 0
                ? `${q.usedDay} из ${q.limitDay} за сутки`
                : 'без суточного лимита';
            const monthText = q.limitMonth ? ` · ${q.usedMonth}/${q.limitMonth} за месяц` : '';
            const reserve = q.reserveRemaining > 0
                ? ` · резерв: ${q.reserveRemaining}`
                : '';
            const share = q.limitDay > 0 ? Math.round((q.usedDay / q.limitDay) * 100) : 0;
            const bar = share >= 100 ? 'bg-rose-500' : share >= 80 ? 'bg-amber-400' : 'bg-emerald-500';
            return `
            <div>
                <div class="flex items-center justify-between">
                    <span class="font-medium text-slate-700">${esc(q.label)}</span>
                    <span class="text-xs text-slate-500">${esc(dayText)}${esc(monthText)}${esc(reserve)}</span>
                </div>
                <div class="mt-1 h-1.5 rounded-full bg-slate-100"><div class="h-1.5 rounded-full ${bar}" style="width: ${Math.min(100, share)}%"></div></div>
            </div>`;
        }).join('');
        body.innerHTML = `
            ${limits.travelReserveActive ? '<p class="rounded-lg bg-emerald-50 px-3 py-2 text-emerald-700"><i class="fa-solid fa-suitcase-rolling mr-1"></i>Резерв путешественника активен: идёт активная поездка</p>' : ''}
            ${rows}
            <p class="text-xs text-slate-400">Суточные квоты сбрасываются в 00:00 UTC. Местное время сброса: ${esc(limits.resetAtLocal || '')}</p>`;
    } catch (e) {
        body.innerHTML = '<p class="text-slate-400">Лимиты недоступны</p>';
    }
}
