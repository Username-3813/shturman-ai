import {isLoggedIn, restoreSession} from './api.js';
import {CLS, esc, toast} from './ui.js';
import * as authViews from './views/auth.js';
import * as home from './views/home.js';
import * as demo from './views/demo.js';
import * as profile from './views/profile.js';
import * as preparation from './views/preparation.js';
import * as trip from './views/trip.js';
import * as trips from './views/trips.js';
import {renderGuest} from './views/guest.js';

const app = document.getElementById('app');
const header = document.getElementById('header');

const routes = [
    {re: /^#?\/?$/, view: home.render},
    {re: /^#\/demo$/, view: demo.render},
    {re: /^#\/login$/, view: authViews.renderLogin, guestOnly: true},
    {re: /^#\/register$/, view: authViews.renderRegister, guestOnly: true},
    {re: /^#\/prepare(?:\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}))?$/i, view: preparation.render, auth: true},
    {re: /^#\/trips$/, view: trips.renderList, auth: true},
    {re: /^#\/trips\/(\d+)$/, view: trip.render, auth: true},
    {re: /^#\/profile$/, view: profile.render, auth: true}
];

function navLink(href, icon, text) {
    const current = location.hash || '#/';
    const active = current === href || (href !== '#/' && current.startsWith(href));
    const cls = active ? 'bg-brand-50 text-brand-700' : 'text-slate-600 hover:bg-slate-100 hover:text-brand-700';
    return `<a href="${href}" class="flex items-center gap-2 rounded-lg px-3 py-2 font-medium ${cls}">
        <i class="fa-solid ${icon}"></i>${esc(text)}</a>`;
}

function renderHeader() {
    const logged = isLoggedIn();
    const links = navLink('#/demo', 'fa-compass', 'Демо') + (logged
        ? navLink('#/prepare', 'fa-plus', 'Новая поездка') + navLink('#/trips', 'fa-suitcase-rolling', 'Мои поездки')
        + navLink('#/profile', 'fa-user', 'Профиль')
        : navLink('#/', 'fa-house', 'Главная')
        + `<a href="#/login" class="${CLS.btn} ${CLS.ghost} py-2">Войти</a>`
        + `<a href="#/register" class="${CLS.btn} ${CLS.primary} py-2">Регистрация</a>`);

    header.innerHTML = `
    <div class="sticky top-0 z-40 border-b border-slate-100 bg-white/90 backdrop-blur">
        <div class="relative mx-auto flex h-16 max-w-6xl items-center justify-between px-4">
            <a href="#/" class="flex items-center gap-2 text-lg font-extrabold">
                <span class="flex h-9 w-9 items-center justify-center rounded-xl bg-gradient-to-br from-brand-600 to-fuchsia-500 text-white">
                    <i class="fa-solid fa-compass"></i>
                </span>
                <span>Штурман <span class="text-brand-600">AI</span></span>
            </a>
            <button id="menu-button" class="rounded-lg p-2 text-slate-600 hover:bg-slate-100 md:hidden" aria-label="Меню">
                <i class="fa-solid fa-bars"></i>
            </button>
            <nav id="menu" class="absolute left-0 right-0 top-16 hidden flex-col gap-1 border-b border-slate-100 bg-white p-3 shadow md:static md:flex md:flex-row md:items-center md:border-0 md:bg-transparent md:p-0 md:shadow-none">
                ${links}
            </nav>
        </div>
    </div>`;

    const menu = header.querySelector('#menu');
    header.querySelector('#menu-button').addEventListener('click', () => {
        menu.classList.toggle('hidden');
        menu.classList.toggle('flex');
    });
    menu.addEventListener('click', () => {
        menu.classList.add('hidden');
        menu.classList.remove('flex');
    });
}

async function navigate() {
    const hash = location.hash || '#/';
    let match = null;
    for (const route of routes) {
        const result = hash.match(route.re);
        if (result) {
            match = {route, params: result.slice(1)};
            break;
        }
    }

    if (!match) {
        renderHeader();
        app.innerHTML = `<section class="mx-auto max-w-md px-4 py-24 text-center">
            <div class="text-6xl font-extrabold text-brand-600">404</div>
            <p class="mt-3 text-slate-500">Такой страницы нет.</p>
            <a href="#/" class="${CLS.btn} ${CLS.primary} mt-6">На главную</a></section>`;
        return;
    }

    const {route, params} = match;
    if (route.auth && !isLoggedIn()) {
        sessionStorage.setItem('tp.next', hash);
        location.hash = '#/login';
        return;
    }
    if (route.guestOnly && isLoggedIn()) {
        location.hash = '#/trips';
        return;
    }

    renderHeader();
    window.scrollTo(0, 0);
    try {
        await route.view(app, params);
    } catch (err) {
        console.error(err);
        app.innerHTML = `<section class="mx-auto max-w-md px-4 py-24 text-center">
            <div class="text-5xl text-rose-500"><i class="fa-solid fa-triangle-exclamation"></i></div>
            <p class="mt-3 text-slate-600">Что-то пошло не так. Обнови страницу и попробуй еще раз.</p></section>`;
    }
}

function renderGuestHeader() {
    header.innerHTML = `
    <div class="sticky top-0 z-40 border-b border-slate-100 bg-white/90 backdrop-blur">
        <div class="mx-auto flex h-16 max-w-6xl items-center justify-between px-4">
            <a href="/" class="flex items-center gap-2 text-lg font-extrabold">
                <span class="flex h-9 w-9 items-center justify-center rounded-xl bg-gradient-to-br from-brand-600 to-fuchsia-500 text-white">
                    <i class="fa-solid fa-compass"></i>
                </span>
                <span>Штурман <span class="text-brand-600">AI</span></span>
            </a>
            <a href="/" class="${CLS.btn} ${CLS.primary} py-2">Создать свою поездку</a>
        </div>
    </div>`;
}

const guestMatch = location.pathname.match(/^\/share\/([^/]+)\/?$/);
if (guestMatch) {
    renderGuestHeader();
    renderGuest(app, decodeURIComponent(guestMatch[1])).catch((err) => {
        console.error(err);
        app.innerHTML = '<section class="mx-auto max-w-md px-4 py-24 text-center text-slate-600">Не удалось открыть маршрут. Обнови страницу.</section>';
    });
} else {
    let initialization, navigationSequence = 0;
    function navigateAfterSession() {
        const sequence = ++navigationSequence;
        if (location.hash === '#/demo') return navigate();
        // Clear the isolated demonstration immediately, even while restoring a real session.
        if (app.querySelector('[data-demo-root]')) app.replaceChildren();
        initialization ??= restoreSession();
        return initialization.then(() => { if (sequence === navigationSequence) return navigate(); });
    }
    window.addEventListener('hashchange', navigateAfterSession);
    window.addEventListener('session-expired', () => {
        if (location.hash === '#/demo') { initialization = undefined; return; }
        sessionStorage.setItem('tp.next', location.hash || '#/');
        toast('Сессия истекла. Войди снова', 'error');
        location.hash = '#/login';
    });
    window.addEventListener('session-changed', () => {
        if (location.hash === '#/demo') { initialization = undefined; renderHeader(); return; }
        // Other tab logged in/out. Clear the previous account's visible data immediately.
        app.replaceChildren();
        renderHeader();
        location.hash = '#/login';
        location.reload();
    });
    navigateAfterSession();
}

if ('serviceWorker' in navigator) {
    window.addEventListener('load', () => {
        navigator.serviceWorker.register('/sw.js').catch((err) => console.warn('SW:', err));
    });
}