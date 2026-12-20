import {ApiError, get, patch} from '../api.js';
import {CLS, clearFieldErrors, esc, setBusy, showFieldErrors, spinner, toast} from '../ui.js';
import {logout} from './auth.js';

export async function render(container) {
    container.innerHTML = `<section class="mx-auto max-w-2xl px-4 py-10">${spinner('Загружаем профиль...')}</section>`;
    const user = await get('/api/v1/users/me');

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
            await logout();
            location.hash = '#/login';
        });
    });

    container.querySelector('#logout').addEventListener('click', async () => {
        await logout();
        toast('Ты вышел из аккаунта', 'info');
        location.hash = '#/login';
    });
}