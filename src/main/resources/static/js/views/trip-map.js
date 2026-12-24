import {esc, TRANSPORT_MODES} from '../ui.js';
import {get} from '../api.js';

const COLORS = ['#4f46e5', '#db2777', '#059669', '#d97706', '#0284c7', '#7c3aed', '#dc2626', '#0d9488'];

function hasCoords(p) { return p.latitude != null && p.longitude != null; }
function colorOf(day) { return COLORS[(day.dayNumber - 1) % COLORS.length]; }

let mapglPromise = null, dgisApiKey = null, loadFailed = false;

// Загрузка MapGL JS API 2ГИС (loader.js с ключом, глобальный объект window.mapgl)
async function loadMapgl() {
    if (window.mapgl && window.mapgl.Map) return mapglPromise || Promise.resolve();
    if (mapglPromise) return mapglPromise;
    mapglPromise = (async () => {
        if (dgisApiKey === null) {
            try { dgisApiKey = (await get('/api/v1/config', {auth: false})).mapApiKey || ''; }
            catch (e) { dgisApiKey = ''; }
        }
        if (!dgisApiKey) throw new Error('NO_API_KEY');
        await new Promise((resolve, reject) => {
            const s = document.createElement('script');
            s.src = `https://maps.api.2gis.ru/2.0/loads/loader.js?apikey=${encodeURIComponent(dgisApiKey)}`;
            s.async = true; s.onload = resolve;
            s.onerror = () => { loadFailed = true; reject(new Error('2GIS_MAPS_LOAD_FAILED')); };
            document.head.appendChild(s);
        });
        // loader.js может догружать API асинхронно — ждём window.mapgl
        await new Promise((resolve, reject) => {
            const started = Date.now();
            (function poll() {
                if (window.mapgl && window.mapgl.Map) return resolve();
                if (Date.now() - started > 8000) return reject(new Error('TIMEOUT'));
                setTimeout(poll, 100);
            })();
        });
    })();
    return mapglPromise;
}

// Круглая иконка маркера с номером точки (SVG в data-URI, цвет дня маршрута)
function iconDataUri(color, text) {
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="30" height="30" viewBox="0 0 30 30">`
        + `<circle cx="15" cy="15" r="13" fill="${color}" stroke="#ffffff" stroke-width="2"/>`
        + `<text x="15" y="20" text-anchor="middle" font-family="system-ui, sans-serif" font-size="13"`
        + ` font-weight="bold" fill="#ffffff">${text}</text></svg>`;
    return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
}

export function createTripMap(root, trip) {
    let map = null, selected = 'all', days = [], objects = [], popup = null;
    // 2ГИС ждёт центр в порядке [долгота, широта]
    const center = trip && trip.cityLatitude != null
        ? [Number(trip.cityLongitude), Number(trip.cityLatitude)] : null;

    function closePopup() {
        if (popup) { try { popup.destroy(); } catch (e) { /* уже разрушен */ } popup = null; }
    }

    // Всплывающая карточка точки: название, время, адрес, дорога, цена
    function showPointPopup(point, pos) {
        if (!mapgl.Popup) return;
        closePopup();
        const time = point.startTime ? (point.endTime ? `${point.startTime} - ${point.endTime}` : point.startTime) : '';
        const cost = point.costEstimate == null ? null : Number(point.costEstimate);
        const rows = [];
        if (time) rows.push(`<div style="font-size:12px;color:#475569;margin-top:2px"><i class="fa-regular fa-clock" style="color:#94a3b8"></i> ${esc(time)}</div>`);
        if (point.address) rows.push(`<div style="font-size:12px;color:#475569;margin-top:2px"><i class="fa-solid fa-location-dot" style="color:#94a3b8"></i> ${esc(point.address)}</div>`);
        const leg = point.transportFromPrevious;
        if (leg && leg.mode) {
            const mode = TRANSPORT_MODES[leg.mode] || TRANSPORT_MODES.OTHER;
            const legParts = [mode.label];
            if (leg.minutes) legParts.push(leg.minutes + ' мин');
            const legCost = Number(leg.cost || 0);
            if (leg.cost == null) legParts.push('Цена неизвестна');
            else if (legCost > 0) legParts.push(legCost.toLocaleString('ru-RU') + ' ₽');
            rows.push(`<div style="font-size:12px;color:#475569;margin-top:2px"><i class="fa-solid ${mode.icon}" style="color:#94a3b8"></i> Дорога сюда: ${esc(legParts.join(' · '))}</div>`);
        }
        rows.push(`<div style="font-size:12px;color:#475569;margin-top:2px"><i class="fa-solid fa-wallet" style="color:#94a3b8"></i> ${cost == null ? 'Цена неизвестна' : esc(Number(cost).toLocaleString('ru-RU')) + (point.visitPrice?.unit === 'PER_GROUP' ? ' ₽ за группу' : ' ₽ / взрослого') + (point.visitPrice?.quality === 'APPROXIMATE' ? ' (оценка)' : '')}</div>`);
        popup = new mapgl.Popup(map, {
            coordinates: pos,
            content: `<div style="font-family:inherit;min-width:170px;max-width:240px;padding:10px 12px">
                <div style="font-weight:700;font-size:13px;line-height:1.3;color:#0f172a">${esc(point.name)}</div>
                ${rows.join('')}</div>`
        });
    }

    function renderChips() {
        const chips = root.querySelector('[data-chips]');
        const all = `<button data-day="all" class="rounded-full px-3 py-1 text-xs font-medium transition ${selected === 'all' ? 'bg-slate-800 text-white' : 'bg-slate-100 text-slate-600 hover:bg-slate-200'}">Все дни</button>`;
        const items = days.filter(d => d.points.some(hasCoords)).map(d => {
            const active = selected === String(d.dayNumber);
            const style = active ? `style="background:${colorOf(d)};color:#fff"` : '';
            return `<button data-day="${d.dayNumber}" ${style} class="rounded-full px-3 py-1 text-xs font-medium transition ${active ? '' : 'bg-slate-100 text-slate-600 hover:bg-slate-200'}">День ${d.dayNumber}</button>`;
        }).join('');
        chips.innerHTML = all + items;
    }

    function clearObjects() {
        closePopup();
        objects.forEach(o => { try { o.destroy(); } catch (e) { /* уже разрушен */ } });
        objects = [];
    }

    // Стиль отрезка зависит от вида транспорта на этом участке:
    // пешком и велосипед — тонкий пунктир, остальной транспорт — сплошная линия потолще
    function legStyle(leg) {
        const mode = leg && leg.mode ? leg.mode : 'OTHER';
        const light = mode === 'WALK' || mode === 'BIKE';
        return {width: light ? 2 : 3.5, style: light ? 'dash' : 'solid'};
    }

    function draw() {
        clearObjects();
        const bounds = [];
        days.forEach(day => {
            if (selected !== 'all' && selected !== String(day.dayNumber)) return;
            const color = colorOf(day);
            const points = day.points.filter(hasCoords);
            points.forEach(point => {
                // координаты маркера — [долгота, широта]
                const pos = [Number(point.longitude), Number(point.latitude)];
                bounds.push(pos);
                const time = point.startTime ? (point.endTime ? `${point.startTime} - ${point.endTime}` : point.startTime) : '';
                const label = time ? `${point.name} — ${time}` : point.name;
                const marker = new mapgl.Marker(map, {
                    coordinates: pos,
                    icon: iconDataUri(color, point.orderIndex),
                    label: {text: label}
                });
                // клик по маркеру — карточка точки (если API поддерживает события)
                if (typeof marker.on === 'function') {
                    marker.on('click', () => showPointPopup(point, pos));
                }
                objects.push(marker);
            });
            // отрезки между соседними точками — с учётом транспорта на участке
            for (let i = 1; i < points.length; i++) {
                const style = legStyle(points[i].transportFromPrevious);
                objects.push(new mapgl.Polyline(map, {
                    coordinates: [[points[i - 1].longitude, points[i - 1].latitude]
                        .map(Number), [points[i].longitude, points[i].latitude].map(Number)],
                    color: color,
                    width: style.width,
                    style: style.style
                }));
            }
        });
        fitBounds(bounds);
    }

    function fitBounds(bounds) {
        if (!bounds.length) { if (center) map.setCenter(center, 12); return; }
        let minLng = Infinity, minLat = Infinity, maxLng = -Infinity, maxLat = -Infinity;
        bounds.forEach(([lng, lat]) => {
            if (lng < minLng) minLng = lng;
            if (lat < minLat) minLat = lat;
            if (lng > maxLng) maxLng = lng;
            if (lat > maxLat) maxLat = lat;
        });
        if (maxLng - minLng < 0.004) { minLng -= 0.004; maxLng += 0.004; }
        if (maxLat - minLat < 0.004) { minLat -= 0.004; maxLat += 0.004; }
        const sw = [minLng, minLat], ne = [maxLng, maxLat];
        const opts = {duration: 0};
        try { map.fitBounds([sw, ne], opts); }
        catch (e) {
            try { map.fitBounds({southWest: sw, northEast: ne}, opts); }
            catch (e2) {
                const span = Math.max(maxLng - minLng, maxLat - minLat, 0.01);
                const zoom = Math.max(4, Math.min(16, Math.floor(Math.log2(360 / span)) - 1));
                map.setCenter([(minLng + maxLng) / 2, (minLat + maxLat) / 2], zoom);
            }
        }
    }

    function destroyMap() {
        closePopup();
        clearObjects();
        if (map) { try { map.destroy(); } catch (e) { /* уже разрушена */ } map = null; }
    }

    function showNoKey() {
        root.innerHTML = `<div class="rounded-2xl border border-slate-100 bg-white p-4 shadow-sm"><h2 class="text-lg font-bold mb-2"><i class="fa-solid fa-map-location-dot text-brand-600"></i> Карта</h2><div class="rounded-lg bg-amber-50 border border-amber-200 px-4 py-3 text-sm text-amber-800"><i class="fa-solid fa-triangle-exclamation mr-1"></i> Карта недоступна: не задан <code>DGIS_API_KEY</code>.</div></div>`;
    }
    function showOffline() {
        root.innerHTML = `<div class="rounded-2xl border border-slate-100 bg-white p-4 text-sm text-slate-500 shadow-sm"><i class="fa-solid fa-wifi mr-1"></i> Карта недоступна без интернета.</div>`;
    }

    function build() {
        destroyMap();
        root.innerHTML = `<div class="rounded-2xl border border-slate-100 bg-white p-4 shadow-sm"><div class="mb-3 flex flex-wrap items-center justify-between gap-2"><h2 class="text-lg font-bold"><i class="fa-solid fa-map-location-dot text-brand-600"></i> Карта</h2><div data-chips class="flex flex-wrap gap-1.5"></div></div><div data-map style="height: 340px; border-radius: 12px; overflow: hidden"></div></div>`;
        const container = root.querySelector('[data-map]');
        map = new mapgl.Map(container, center || [49.108795, 55.796289], 12);
        // клик по свободному месту карты закрывает открытую карточку
        if (typeof map.on === 'function') {
            map.on('click', closePopup);
        }
        root.querySelector('[data-chips]').addEventListener('click', e => {
            const b = e.target.closest('[data-day]');
            if (b) { selected = b.dataset.day; renderChips(); draw(); }
        });
    }

    async function update(newDays) {
        days = newDays || [];
        if (!days.some(d => d.points.some(hasCoords))) {
            destroyMap();
            root.innerHTML = '';
            return;
        }
        if (loadFailed) { showOffline(); return; }
        try { await loadMapgl(); }
        catch (e) { if (e.message === 'NO_API_KEY') showNoKey(); else showOffline(); return; }
        if (!map || !root.querySelector('[data-map]')) build();
        if (selected !== 'all' && !days.some(d => String(d.dayNumber) === selected)) selected = 'all';
        renderChips(); draw();
    }
    return {update};
}
