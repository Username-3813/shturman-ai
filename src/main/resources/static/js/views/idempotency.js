/**
 * Ключ идемпотентности (ТЗ 5.0, НФТ-017…018): UUID, сохраняется на время
 * повтора запроса, чтобы повторная отправка вернула ту же задачу
 * без повторного списания квоты.
 */
export function idempotencyKey() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
        return window.crypto.randomUUID();
    }
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
        const r = Math.random() * 16 | 0;
        return (c === 'x' ? r : (r & 0x3 | 0x8)).toString(16);
    });
}
