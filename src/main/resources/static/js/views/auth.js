import {ApiError, clearTokens, getTokens, post, setTokens} from '../api.js';
import {CLS, clearFieldErrors, esc, setBusy, showFieldErrors, showFormError, toast} from '../ui.js';

function shell(title, subtitle, body, footer) {
    return `
    <section class="fade-in max-w-md mx-auto px-4 py-12">
        <div class="text-center mb-6">
            <div class="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-gradient-to-br from-brand-600 to-fuchsia-500 text-white text-2xl shadow-lg">
                <i class="fa-solid fa-compass"></i>
            </div>
            <h1 class="text-2xl font-bold">${esc(title)}</h1>
            <p class="mt-1 text-slate-500">${esc(subtitle)}</p>
        </div>
        <div class="${CLS.card} p-6">${body}</div>
        <p class="mt-4 text-center text-sm text-slate-500">${footer}</p>
    </section>`;
}

function field(name, label, type, extra = '') {
    return `
    <div>
        <label class="${CLS.label}" for="f-${name}">${esc(label)}</label>
        <input id="f-${name}" name="${name}" type="${type}" class="${CLS.input}" ${extra}>
        <p class="mt-1 text-sm text-rose-600" data-error-for="${name}"></p>
    </div>`;
}

function formError() {
    return '<p class="hidden rounded-xl bg-rose-50 px-4 py-3 text-sm text-rose-700" data-form-error></p>';
}

function goNext() {
    const next = sessionStorage.getItem('tp.next');
    sessionStorage.removeItem('tp.next');
    location.hash = next && next !== '#/login' && next !== '#/register' ? next : '#/trips';
}

async function submit(form, button, busyText, request) {
    clearFieldErrors(form);
    setBusy(button, true, busyText);
    try {
        const tokens = await request();
        setTokens(tokens);
        toast('Добро пожаловать!', 'success');
        goNext();
    } catch (err) {
        if (!(err instanceof ApiError)) {
            throw err;
        }
        const rest = showFieldErrors(form, err.details);
        if (!err.details.length || rest.length) {
            showFormError(form, err.message);
        }
    } finally {
        setBusy(button, false);
    }
}

export async function renderLogin(container) {
    container.innerHTML = shell('Вход', 'Рады видеть тебя снова', `
        <form id="login-form" class="space-y-4" novalidate>
            ${formError()}
            ${field('email', 'Email', 'email', 'autocomplete="email" placeholder="you@example.com"')}
            ${field('password', 'Пароль', 'password', 'autocomplete="current-password"')}
            <button type="submit" class="${CLS.btn} ${CLS.primary} w-full">Войти</button>
        </form>`,
        'Нет аккаунта? <a class="font-semibold text-brand-600 hover:underline" href="#/register">Зарегистрироваться</a>');

    const form = container.querySelector('#login-form');
    form.addEventListener('submit', (event) => {
        event.preventDefault();
        const email = form.email.value.trim();
        const password = form.password.value;
        if (!email || !password) {
            clearFieldErrors(form);
            showFormError(form, 'Введи email и пароль');
            return;
        }
        submit(form, form.querySelector('button'), 'Входим...',
            () => post('/api/v1/auth/login', {email, password}, {auth: false}));
    });
}

export async function renderRegister(container) {
    container.innerHTML = shell('Регистрация', 'Создай аккаунт, чтобы сохранять поездки', `
        <form id="register-form" class="space-y-4" novalidate>
            ${formError()}
            ${field('fullName', 'Имя', 'text', 'autocomplete="name" placeholder="Иван Иванов"')}
            ${field('email', 'Email', 'email', 'autocomplete="email" placeholder="you@example.com"')}
            ${field('password', 'Пароль', 'password', 'autocomplete="new-password"')}
            <p class="text-xs text-slate-500">Минимум 8 символов, хотя бы одна буква и одна цифра.</p>
            <button type="submit" class="${CLS.btn} ${CLS.primary} w-full">Создать аккаунт</button>
        </form>`,
        'Уже есть аккаунт? <a class="font-semibold text-brand-600 hover:underline" href="#/login">Войти</a>');

    const form = container.querySelector('#register-form');
    form.addEventListener('submit', (event) => {
        event.preventDefault();
        clearFieldErrors(form);
        const fullName = form.fullName.value.trim();
        const email = form.email.value.trim();
        const password = form.password.value;

        const problems = [];
        if (!fullName) {
            problems.push({field: 'fullName', message: 'Укажи имя'});
        }
        if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
            problems.push({field: 'email', message: 'Введи корректный email'});
        }
        if (password.length < 8 || !/\p{L}/u.test(password) || !/\d/.test(password)) {
            problems.push({field: 'password', message: 'Минимум 8 символов, буква и цифра'});
        }
        if (problems.length) {
            showFieldErrors(form, problems);
            return;
        }
        submit(form, form.querySelector('button'), 'Создаем...',
            () => post('/api/v1/auth/register', {fullName, email, password}, {auth: false}));
    });
}

export async function logout() {
    const tokens = getTokens();
    if (tokens && tokens.refreshToken) {
        try {
            await post('/api/v1/auth/logout', {refreshToken: tokens.refreshToken}, {auth: false});
        } catch (e) {
            // выход на сервере не удался, локальные токены все равно удаляем
        }
    }
    clearTokens();
}