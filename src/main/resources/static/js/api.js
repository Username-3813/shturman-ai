const TOKEN_KEY = 'tp.tokens';

export class ApiError extends Error {
    constructor(status, body) {
        super((body && body.message) || 'Не удалось выполнить запрос');
        this.status = status;
        this.body = body;
        this.details = (body && body.details) || [];
    }
}

export function getTokens() {
    try {
        return JSON.parse(localStorage.getItem(TOKEN_KEY)) || null;
    } catch (e) {
        return null;
    }
}

export function setTokens(tokens) {
    localStorage.setItem(TOKEN_KEY, JSON.stringify({
        accessToken: tokens.accessToken,
        refreshToken: tokens.refreshToken
    }));
}

export function clearTokens() {
    localStorage.removeItem(TOKEN_KEY);
}

export function isLoggedIn() {
    return getTokens() !== null;
}

async function safeJson(response) {
    try {
        return await response.json();
    } catch (e) {
        return null;
    }
}

let refreshPromise = null;

function refreshTokens() {
    const tokens = getTokens();
    if (!tokens || !tokens.refreshToken) {
        return Promise.reject(new ApiError(401, {message: 'Требуется вход'}));
    }
    if (!refreshPromise) {
        refreshPromise = fetch('/api/v1/auth/refresh', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({refreshToken: tokens.refreshToken})
        }).then(async (response) => {
            if (!response.ok) {
                clearTokens();
                throw new ApiError(response.status, await safeJson(response));
            }
            setTokens(await response.json());
        }).finally(() => {
            refreshPromise = null;
        });
    }
    return refreshPromise;
}

function sessionExpired() {
    clearTokens();
    window.dispatchEvent(new Event('session-expired'));
}

export async function api(method, path, body, options = {}) {
    const auth = options.auth !== false;
    const canRetry = options.retry !== false;

    const headers = {...(options.headers || {})};
    if (body !== undefined) {
        headers['Content-Type'] = 'application/json';
    }
    const tokens = getTokens();
    if (auth && tokens) {
        headers['Authorization'] = 'Bearer ' + tokens.accessToken;
    }

    let response;
    try {
        response = await fetch(path, {
            method,
            headers,
            body: body !== undefined ? JSON.stringify(body) : undefined
        });
    } catch (e) {
        throw new ApiError(0, {message: 'Нет связи с сервером. Проверь подключение к интернету'});
    }

    if (response.status === 401 && auth && canRetry && tokens) {
        try {
            await refreshTokens();
        } catch (e) {
            sessionExpired();
            throw e;
        }
        return api(method, path, body, {...options, retry: false});
    }

    if (response.status === 204) {
        return null;
    }
    if (options.blob && response.ok) {
        const disposition = response.headers.get('Content-Disposition') || '';
        let fileName = 'export.pdf';
        // 1) RFC 5987: filename*=UTF-8''... (кириллические имена, например календарь)
        const utf8 = /filename\*=(?:UTF-8|utf-8)''([^;]+)/.exec(disposition);
        // 2) обычный filename="..." (ASCII, например PDF)
        const plain = /filename="?([^";]+)"?/.exec(disposition);
        if (utf8) {
            try { fileName = decodeURIComponent(utf8[1].trim()); } catch (e) { /* ниже возьмём plain */ }
        }
        if (!utf8 || fileName === 'export.pdf') {
            if (plain && plain[1]) fileName = plain[1];
        }
        return {blob: await response.blob(), fileName};
    }
        const data = await safeJson(response);
    if (!response.ok) {
        if (response.status === 401 && auth) {
            sessionExpired();
        }
        throw new ApiError(response.status, data);
    }
    return data;
}

export const get = (path, options) => api('GET', path, undefined, options);
export const post = (path, body, options) => api('POST', path, body, options);
export const patch = (path, body, options) => api('PATCH', path, body, options);
export const del = (path, options) => api('DELETE', path, undefined, options);
export const download = (path) => api('GET', path, undefined, {blob: true});