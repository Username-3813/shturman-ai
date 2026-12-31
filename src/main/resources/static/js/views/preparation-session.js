// Transport-independent workflow for the authenticated trip preparation screen.
export const PREPARATIONS = '/api/v1/trip-preparations';
export const QUESTIONS = {
    CITY_REQUIRED: 'В какой город едем?',
    START_DATE_REQUIRED: 'Когда начинается поездка?',
    END_DATE_REQUIRED: 'Когда заканчивается поездка?',
    DATE_RANGE_INVALID: 'Укажи даты в правильном порядке: от 1 до 14 календарных дней.',
    BUDGET_RUB_REQUIRED: 'Какой бюджет в рублях на всю группу?',
    ADULTS_REQUIRED: 'Сколько взрослых?',
    CHILDREN_REQUIRED: 'Сколько детей? Если без детей, укажи 0.',
    GROUP_SIZE_INVALID: 'В группе максимум 20 человек, минимум один взрослый.',
    REVIEW_UNRESOLVED_REQUIREMENTS: 'Проверь неразобранные пожелания и уточни или подтверди ручную форму.'
};
export const MODES = {
    AI: 'ИИ уточнил параметры. Проверь каждое поле.',
    MANUAL_AI_DISABLED: 'ИИ выключен. Продолжи вручную без расходного запроса.',
    MANUAL_AI_UNAVAILABLE: 'ИИ недоступен. Продолжи вручную.',
    MANUAL_AI_INVALID: 'Ответ ИИ не прошёл проверку. Продолжи вручную.',
    MANUAL: 'Параметры сохранены.',
    CURRENT: 'Загружена актуальная версия.'
};
const markerKey = id => 'shturman.preparation-pending.' + id;
const uncertainty = error => !Number.isInteger(error?.status) || error.status === 0 || error.status >= 500 ||
    ['IDEMPOTENCY_IN_PROGRESS', 'IDEMPOTENCY_CONFLICT'].includes(error?.body?.code);

export class PreparationSession {
    constructor({get, post, del, key, storage}) {
        this.get = get; this.post = post; this.del = del; this.key = key; this.storage = storage;
        this.view = null; this.pending = null; this.busy = false;
    }
    get path() { return PREPARATIONS + '/' + encodeURIComponent(this.view.id); }
    get canConfirm() {
        return !this.busy && !this.pending && this.view?.state === 'OPEN' && this.view.readyToConfirm === true;
    }
    loadMarker() {
        try {
            const m = JSON.parse(this.storage?.getItem(markerKey(this.view.id)) || 'null');
            if (m && m.version === this.view.version && this.view.state === 'OPEN' && ['turns','confirm'].includes(m.operation))
                this.pending = {operation: m.operation, version: m.version, body: null, key: m.key};
            else this.storage?.removeItem(markerKey(this.view.id));
        } catch (_) { /* storage unavailable */ }
    }
    mark() {
        try {
            const {operation, version, key} = this.pending;
            // Do not store text, form fields, tokens, or provider output.
            this.storage?.setItem(markerKey(this.view.id), JSON.stringify({operation, version, key}));
        } catch (_) { /* storage unavailable */ }
    }
    clearPending() {
        this.pending = null;
        try { this.storage?.removeItem(markerKey(this.view.id)); } catch (_) {}
    }
    async open(id) {
        const result = id ? await this.get(PREPARATIONS + '/' + encodeURIComponent(id)) : await this.post(PREPARATIONS, undefined, {retry:false});
        if (!result?.id || !Number.isInteger(result.version) || (id && result.id !== id)) throw new Error('Сервер не вернул черновик');
        this.view = result;
        this.loadMarker();
        return this.view;
    }
    async refresh() {
        if (this.busy) return;
        this.busy = true;
        try {
            const result = await this.get(this.path);
            if (!result?.id || result.id !== this.view.id || !Number.isInteger(result.version)) throw new Error('Не удалось проверить черновик');
            this.view = result;
            if (this.pending && (this.view.state !== 'OPEN' || this.view.version !== this.pending.version)) this.clearPending();
            return this.view;
        } finally { this.busy = false; }
    }
    async turn(fields, message, acknowledge, clearSearchHints = false) {
        if (this.pending || this.busy || this.view?.state !== 'OPEN') return;
        const text = message?.trim();
        if (text && [...text].length > 2000) throw new Error('Сообщение не больше 2000 символов.');
        const body = {expectedVersion:this.view.version, ...(fields ? {fields} : {}),
            ...(text ? {message:text, allowAi:true} : {}),
            ...(acknowledge && !text ? {acknowledgeUnparsed:true} : {}),
            ...(clearSearchHints ? {clearSearchHints:true} : {})};
        return this.begin('turns', body);
    }
    async confirm() {
        if (!this.canConfirm) return;
        return this.begin('confirm', {expectedVersion:this.view.version, confirmed:true});
    }
    async begin(operation, body) {
        this.pending = {operation, version:this.view.version, body, key:this.key()};
        this.mark();
        return this.retry();
    }
    async retry() {
        if (!this.pending?.body || this.busy) return;
        this.busy = true;
        const {operation, body, key} = this.pending;
        try {
            const result = await this.post(this.path + '/' + operation, body, {retry:false, headers:{'Idempotency-Key':key}});
            if (operation === 'turns') {
                if (!result?.id || result.id !== this.view.id || !Number.isInteger(result.version)) throw new Error('Некорректный ответ черновика');
                this.view = result;
            } else {
                if (!Number.isSafeInteger(result?.tripId) || result.tripId <= 0) throw new Error('Сервер не вернул идентификатор поездки');
                this.view = {...this.view, state:'CREATED', readyToConfirm:false, createdTripId:result.tripId};
            }
            this.clearPending();
            return result;
        } catch (error) {
            if (!uncertainty(error)) this.clearPending();
            throw error;
        } finally { this.busy = false; }
    }
    // Called only after the user has read the refreshed state and explicitly chosen to abandon a pending response.
    abandon() { if (!this.busy) this.clearPending(); }
    async cancel() {
        if (this.pending || this.busy || this.view?.state !== 'OPEN') return;
        this.busy = true;
        try { this.view = await this.del(this.path + '?expectedVersion=' + this.view.version, {retry:false}); return this.view; }
        finally { this.busy = false; }
    }
}

export function readFields(form) {
    const read = name => form.elements.namedItem(name).value.trim();
    const number = name => read(name) === '' ? null : Number(read(name));
    const optional = name => read(name) || null;
    return {
        city:optional('city'), startDate:optional('startDate'), endDate:optional('endDate'),
        budget:number('budget'), adultsCount:number('adultsCount'), childrenCount:number('childrenCount'),
        interests:read('interests').split(',').map(s=>s.trim()).filter(Boolean),
        pace:optional('pace'), transportPreference:optional('transportPreference'), maxDailyWalkingKm:number('maxDailyWalkingKm')
    };
}
