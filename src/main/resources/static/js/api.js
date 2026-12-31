// Access tokens exist only in this tab's memory. Refresh is an HttpOnly cookie.
try { localStorage.removeItem('tp.tokens'); } catch (_) { /* storage may be disabled */ }
let access = null;
let refreshPromise = null;
let localAuthTail = Promise.resolve();
const authChannel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('shturman-auth') : null;

export class ApiError extends Error {
    constructor(status, body, retryAfter = null) {
        super((body && body.message) || 'Не удалось выполнить запрос');
        this.status = status;
        this.body = body;
        this.details = (body && body.details) || [];
        this.code = body?.code || null;
        this.retryAfter = /^\d+$/.test(retryAfter || '') ? Number(retryAfter) : null;
    }
}

function announceAuthChange() { authChannel?.postMessage('changed'); }
if (authChannel) authChannel.onmessage = () => {
    access = null;
    // Do not automatically replay another account's stale page or mutation.
    window.dispatchEvent(new Event('session-changed'));
};

export function getTokens() { return access ? {accessToken: access} : null; }
export function clearTokens(notify = false) {
    access = null;
    if (notify) announceAuthChange();
}
export function isLoggedIn() { return access !== null; }

async function safeJson(response) {
    try { return await response.json(); } catch (_) { return null; }
}

function networkError() {
    return new ApiError(0, {message: 'Нет связи с сервером. Проверь подключение к интернету'});
}

async function request(path, init) {
    try { return await fetch(path, {...init, credentials: 'same-origin', cache: 'no-store'}); }
    catch (_) { throw networkError(); }
}

// Web Locks coordinates tabs on the same origin. Fallback serializes within this tab.
function withAuthLock(action) {
    if (navigator.locks && typeof navigator.locks.request === 'function') {
        return navigator.locks.request('shturman-auth-mutation', action);
    }
    const result = localAuthTail.then(action, action);
    localAuthTail = result.catch(() => {});
    return result;
}

async function csrfHeader() {
    const response = await request('/api/v1/auth/csrf', {method: 'GET'});
    const data = await safeJson(response);
    if (!response.ok) throw new ApiError(response.status, data);
    if (!data || data.headerName !== 'X-CSRF-TOKEN' || !data.token)
        throw new ApiError(503, {message: 'Не удалось получить защиту авторизации'});
    return {'X-CSRF-TOKEN': data.token};
}

function sessionId(token) {
    try {
        const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
        return JSON.parse(atob(payload.padEnd(Math.ceil(payload.length / 4) * 4, '='))).sid;
    } catch (_) { return null; }
}

function setAccess(body) {
    if (!body || typeof body.accessToken !== 'string' || !sessionId(body.accessToken))
        throw new ApiError(503, {message: 'Некорректный ответ авторизации'});
    access = body.accessToken;
}

function refreshTokens(expectedAccess) {
    if (refreshPromise) return refreshPromise;
    refreshPromise = withAuthLock(async () => {
        if (expectedAccess && !access) throw new ApiError(401, {message: 'Сессия изменена'});
        if (expectedAccess && access !== expectedAccess) {
            if (sessionId(access) !== sessionId(expectedAccess))
                throw new ApiError(401, {message: 'Аккаунт изменился'});
            return;
        }
        // Never repeat automatically after a timeout: the old cookie could already have been rotated.
        const response = await request('/api/v1/auth/refresh', {method: 'POST', headers: await csrfHeader()});
        const data = await safeJson(response);
        if (!response.ok) {
            if (response.status === 401) clearTokens();
            throw new ApiError(response.status, data);
        }
        if (expectedAccess && sessionId(data?.accessToken || '') !== sessionId(expectedAccess)) {
            clearTokens();
            throw new ApiError(401, {message: 'Аккаунт изменился. Открой приложение заново'});
        }
        setAccess(data);
    }).finally(() => { refreshPromise = null; });
    return refreshPromise;
}

export async function restoreSession() {
    if (isLoggedIn()) return true;
    try {
        await refreshTokens(null);
        return isLoggedIn();
    } catch (_) {
        return false;
    }
}

function sessionExpired() {
    clearTokens();
    window.dispatchEvent(new Event('session-expired'));
}

export async function api(method, path, body, options = {}) {
    const auth = options.auth !== false;
    const authMutation = path.startsWith('/api/v1/auth/') && !['GET', 'HEAD', 'OPTIONS'].includes(method);
    const canRetry = options.retry !== false && !authMutation;
    const sentAccess = auth ? access : null;
    const send = async () => {
        const headers = {...(options.headers || {})};
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        if (authMutation) Object.assign(headers, await csrfHeader());
        if (authMutation && sentAccess && (!access || sessionId(access) !== sessionId(sentAccess)))
            throw new ApiError(401, {message: 'Сессия изменилась'});
        if (auth && access) headers['Authorization'] = 'Bearer ' + access;
        const response = await request(path, {
            method, headers, body: body !== undefined ? JSON.stringify(body) : undefined
        });
        if (authMutation && response.ok) {
            if (path === '/api/v1/auth/login' || path === '/api/v1/auth/register') {
                const result = await safeJson(response.clone());
                setAccess(result);
                announceAuthChange();
            } else if (path === '/api/v1/auth/logout' || path === '/api/v1/auth/logout-all') {
                clearTokens(true);
            }
        }
        return response;
    };
    const response = authMutation ? await withAuthLock(send) : await send();

    if (response.status === 401 && auth && canRetry && sentAccess) {
        try {
            await refreshTokens(sentAccess);
            if (!access || sessionId(access) !== sessionId(sentAccess))
                throw new ApiError(401, {message: 'Аккаунт изменился'});
        } catch (e) {
            sessionExpired();
            throw e;
        }
        return api(method, path, body, {...options, retry: false});
    }

    if (response.status === 204) return null;
    if (options.blob && response.ok) {
        const disposition = response.headers.get('Content-Disposition') || '';
        let fileName = 'export.pdf';
        const utf8 = /filename\*=UTF-8''([^;]+)/.exec(disposition);
        const plain = /filename="?([^";]+)"?/.exec(disposition);
        if (utf8) { try { fileName = decodeURIComponent(utf8[1].trim()); } catch (_) {} }
        if (!utf8 || fileName === 'export.pdf') {
            if (plain && plain[1]) fileName = plain[1];
        }
        return {blob: await response.blob(), fileName};
    }
    const data = await safeJson(response);
    if (!response.ok) {
        if (response.status === 401 && auth) sessionExpired();
        throw new ApiError(response.status, data, response.headers.get('Retry-After'));
    }
    return data;
}

export const get = (path, options) => api('GET', path, undefined, options);
export const post = (path, body, options) => api('POST', path, body, options);
export const patch = (path, body, options) => api('PATCH', path, body, options);
export const del = (path, options) => api('DELETE', path, undefined, options);
export const download = (path) => api('GET', path, undefined, {blob: true});
