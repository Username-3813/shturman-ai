/* Service worker приложения Штурман AI */
const VERSION = 'v8';
const APP_SHELL_CACHE = `tp-app-shell-${VERSION}`;
const APP_SHELL = [
    '/', '/index.html', '/css/app.css', '/js/app.js', '/js/api.js', '/js/ui.js',
    '/js/views/home.js', '/js/views/demo.js', '/js/views/demo-session.js', '/js/views/auth.js', '/js/views/trips.js', '/js/views/trip.js',
    '/js/views/trip-panels.js', '/js/views/trip-map.js', '/js/views/map-model.js', '/js/views/trip-itinerary.js',
    '/js/views/trip-travel.js', '/js/views/travel-planning.js', '/js/views/weather-scenario.js',
    '/js/views/trip-members.js', '/js/views/trip-packing.js', '/js/views/weather-advice.js',
    '/js/views/chat.js', '/js/views/profile.js', '/js/views/share.js', '/js/views/export.js',
    '/js/views/guest.js', '/js/views/trip-generation.js', '/js/views/generation-session.js', '/js/views/trip-manual.js', '/js/views/manual-editing.js', '/js/views/places.js', '/js/views/preparation.js', '/js/views/preparation-session.js', '/js/views/idempotency.js', '/manifest.json', '/icons/icon.svg', '/icons/icon-192.png', '/icons/icon-512.png'
];
self.addEventListener('install', e => e.waitUntil(caches.open(APP_SHELL_CACHE)
    .then(c => c.addAll(APP_SHELL)).then(() => self.skipWaiting())));
self.addEventListener('activate', e => e.waitUntil(caches.keys()
    .then(keys => Promise.all(keys.filter(k => (k.startsWith('tp-app-shell-') || k.startsWith('tp-routes-'))
        && k !== APP_SHELL_CACHE).map(k => caches.delete(k))))
    .then(() => self.clients.claim())));
self.addEventListener('fetch', e => {
    const r = e.request;
    if (r.method !== 'GET') return;
    const u = new URL(r.url);
    if (u.origin !== self.location.origin) return;
    // Network only, including authenticated routes, CSRF, public share tokens and API.
    if (u.pathname.startsWith('/api/') || u.pathname.startsWith('/share/')) {
        e.respondWith(fetch(r, {cache: 'no-store'}));
        return;
    }
    if (!APP_SHELL.includes(u.pathname)) return;
    e.respondWith((async () => {
        const c = await caches.open(APP_SHELL_CACHE);
        try {
            const response = await fetch(r, {cache: 'no-cache'});
            if (response.ok) await c.put(r, response.clone());
            return response;
        } catch (err) {
            const cached = await c.match(r);
            if (cached) return cached;
            throw err;
        }
    })());
});
