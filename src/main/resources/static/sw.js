/* Service worker приложения Штурман AI */
const VERSION = 'v1';
const APP_SHELL_CACHE = `tp-app-shell-${VERSION}`;
const ROUTES_CACHE = `tp-routes-${VERSION}`;
const APP_SHELL = [
    '/', '/index.html', '/css/app.css', '/js/app.js', '/js/api.js', '/js/ui.js',
    '/js/views/home.js', '/js/views/auth.js', '/js/views/trips.js', '/js/views/trip.js',
    '/js/views/trip-panels.js', '/js/views/trip-map.js', '/js/views/trip-itinerary.js',
    '/js/views/chat.js', '/js/views/profile.js', '/js/views/share.js', '/js/views/export.js',
    '/js/views/guest.js', '/manifest.json', '/icons/icon.svg', '/icons/icon-192.png', '/icons/icon-512.png',
    'https://cdn.tailwindcss.com/3.4.17',
    'https://cdnjs.cloudflare.com/ajax/libs/font-awesome/6.5.2/css/all.min.css'
];
self.addEventListener('install', (e) => e.waitUntil(caches.open(APP_SHELL_CACHE).then(c => c.addAll(APP_SHELL).catch(()=>{})).then(() => self.skipWaiting())));
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => ![APP_SHELL_CACHE, ROUTES_CACHE].includes(k)).map(k => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', (e) => {
    const r = e.request;
    if (r.method !== 'GET') return;
    const u = new URL(r.url);
    if (u.hostname.includes('2gis.') || u.hostname.includes('maps.api.2gis')) return;
    if (u.hostname.includes('open-meteo')) return;
    if (u.pathname.startsWith('/api/v1/itinerary/trips/') && !u.pathname.includes('/jobs/')) {
        e.respondWith((async () => {
            const c = await caches.open(ROUTES_CACHE);
            try { const f = await fetch(r); if (f.ok) c.put(r, f.clone()); return f; }
            catch (err) { const cached = await c.match(r); if (cached) return cached; throw err; }
        })());
        return;
    }
    if (u.pathname.startsWith('/api/')) {
        e.respondWith(fetch(r).catch(() => new Response(JSON.stringify({message: 'Нет подключения'}), {status: 503, headers: {'Content-Type': 'application/json'}})));
        return;
    }
    e.respondWith((async () => {
        const c = await caches.open(APP_SHELL_CACHE);
        const cached = await c.match(r);
        const fp = fetch(r).then(f => { if (f && f.ok) c.put(r, f.clone()); return f; }).catch(() => cached);
        return cached || fp;
    })());
});
