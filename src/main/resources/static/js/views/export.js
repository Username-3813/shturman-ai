import {ApiError, download, get, post} from '../api.js';
import {setBusy, sleep, toast} from '../ui.js';

function saveBlob(blob, fileName) {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 10000);
}

export async function exportIcs(ctx, button) {
    setBusy(button, true, 'Готовим календарь...');
    try {
        const file = await download(`/api/v1/trips/${ctx.id}/calendar.ics`);
        saveBlob(file.blob, file.fileName || 'calendar.ics');
        toast('Календарь скачан — открой файл в Google/Яндекс/Apple Календаре или Outlook', 'success');
    } catch (err) {
        if (!(err instanceof ApiError)) {
            throw err;
        }
        toast(err.message, 'error');
    } finally {
        setBusy(button, false);
    }
}

export async function exportPdf(ctx, button) {
    setBusy(button, true, 'Готовим PDF...');
    try {
        const started = await post(`/api/v1/trips/${ctx.id}/exports/pdf`);
        for (let attempt = 0; attempt < 60; attempt++) {
            const state = await get('/api/v1/exports/' + started.exportId);
            if (state.status === 'READY') {
                const file = await download(`/api/v1/exports/${started.exportId}/download`);
                saveBlob(file.blob, file.fileName);
                toast('PDF скачан', 'success');
                return;
            }
            if (state.status === 'FAILED') {
                toast('Не удалось сформировать PDF. Попробуй еще раз', 'error');
                return;
            }
            await sleep(1000);
        }
        toast('PDF формируется слишком долго. Попробуй позже', 'error');
    } catch (err) {
        if (!(err instanceof ApiError)) {
            throw err;
        }
        toast(err.message, 'error');
    } finally {
        setBusy(button, false);
    }
}