// Demo transport intentionally excludes account credentials, even when opened from an authenticated tab.
const BASE = '/api/v1/demo';
export const DEMO_CHAT_LIMIT = 300;
export const DEMO_BUDGET_LIMIT = 1000000;
const TEMPLATE = /^[a-z]{3,16}$/;
const POINT = /^demo-[a-z]+-d[1-7]-p[1-3]$/;
const POINT_ACTIONS = new Set(['REPLACE_POINT','REMOVE_POINT','RESTORE_POINT','MARK_VISITED','UNMARK_VISITED','PIN_POINT','UNPIN_POINT']);
const DAY_ACTIONS = new Set(['RAIN_PREVIEW','RAIN_APPLY']);

export function budgetValue(raw) {
    if (typeof raw !== 'string' || !/^\d+$/.test(raw.trim())) throw Error('Укажи целую сумму от 0 до 1 000 000 ₽.');
    const n = Number(raw);
    if (!Number.isSafeInteger(n) || n > DEMO_BUDGET_LIMIT) throw Error('Лимит деморежима: 0–1 000 000 ₽.');
    return n;
}
export function chatText(raw) {
    const text = String(raw ?? '').trim();
    if (!text || text.length > DEMO_CHAT_LIMIT) throw Error('Сообщение деморежима: от 1 до 300 символов.');
    return text;
}
export function demoCommand(state, action, params = {}) {
    if (typeof state?.templateId !== 'string' || !TEMPLATE.test(state.templateId)) throw Error('Сначала выбери демонстрационную поездку.');
    const body = {state, action};
    if (POINT_ACTIONS.has(action)) {
        if (!POINT.test(params.pointId) || !params.pointId.startsWith('demo-' + state.templateId + '-'))
            throw Error('Место не относится к демонстрационной поездке.');
        body.pointId = params.pointId;
    } else if (DAY_ACTIONS.has(action)) {
        if (!Number.isInteger(params.dayNumber) || params.dayNumber < 1 || params.dayNumber > 7)
            throw Error('Выбери день демонстрационной поездки.');
        body.dayNumber = params.dayNumber;
    } else if (action === 'SET_BUDGET') {
        body.budgetRub = budgetValue(String(params.budgetRub));
    } else if (action !== 'RESET') throw Error('Неизвестное демонстрационное действие.');
    return body;
}
function assertDemo(result) {
    if (!result || result.demo !== true) throw Error('Некорректный ответ демонстрации.');
    return result;
}
function assertView(result) {
    assertDemo(result);
    if (result.mapMode !== 'SCHEMATIC' || result.template?.id !== result.state?.templateId ||
        typeof result.state?.templateId !== 'string' || !TEMPLATE.test(result.state.templateId) ||
        !Array.isArray(result.days) || !Array.isArray(result.suggestions) ||
        result.budget?.priceQuality !== 'DEMO_ESTIMATE') throw Error('Некорректный маршрут демонстрации.');
    return result;
}
export function createDemoTransport(fetcher = globalThis.fetch) {
    async function request(path, body) {
        let response;
        try {
            response = await fetcher(BASE + path, {method: body === undefined ? 'GET' : 'POST',
                credentials: 'omit', cache: 'no-store', redirect: 'error',
                ...(body === undefined ? {} : {headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)})});
        } catch { throw Error('Нет связи с сервером деморежима. Повтори попытку.'); }
        let result;
        try { result = await response.json(); } catch { result = null; }
        if (!response.ok) {
            const retry = response.headers.get('Retry-After');
            const err = new Error(response.status === 429
                ? 'Лимит демозапросов. ' + (/^\d+$/.test(retry || '') ? 'Повтори через ' + retry + ' с.' : 'Попробуй позже.')
                : result?.message || 'Деморежим недоступен. Попробуй позже.');
            err.status = response.status;
            throw err;
        }
        return assertDemo(result);
    }
    return {
        async catalog() {
            const result = await request('/templates');
            if (result.mapMode !== 'SCHEMATIC' || !Array.isArray(result.templates) || typeof result.enabled !== 'boolean')
                throw Error('Некорректный каталог демонстрации.');
            return result;
        },
        async open(id) {
            if (typeof id !== 'string' || !TEMPLATE.test(id)) throw Error('Неизвестная демонстрационная поездка.');
            const result = assertView(await request('/templates/' + id));
            if (result.template.id !== id) throw Error('Получен другой демонстрационный маршрут.');
            return result;
        },
        async action(state, action, params) {
            const result = assertView(await request('/action', demoCommand(state, action, params)));
            if (result.template.id !== state.templateId) throw Error('Получен другой демонстрационный маршрут.');
            return result;
        },
        async chat(state, input) {
            const result = await request('/chat', {state: state || null, message: chatText(input)});
            if (result.view) assertView(result.view);
            return result;
        }
    };
}
// Separate lines per day; removed slots break the schematic, which never uses geographic coordinates.
export function demoMap(day) {
    const points = [], links = [];
    let prior = null;
    for (const [index,p] of (day?.points || []).entries()) {
        if (p.removed || !Number.isFinite(p.mapX) || !Number.isFinite(p.mapY) ||
            p.mapX < 0 || p.mapX > 100 || p.mapY < 0 || p.mapY > 100) { prior = null; continue; }
        const current = {x:p.mapX,y:p.mapY,number:index+1,name:p.name};
        points.push(current);
        if (prior) links.push({from:prior,to:current});
        prior = current;
    }
    return {points, links};
}
