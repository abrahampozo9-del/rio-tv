/** Abre RIO TV aunque no haya internet, con lo último que se bajó. Con internet, siempre lo más nuevo. */
const CACHE = 'rio-tv-VERSION'

self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (e) => e.waitUntil((async () => {
  for (const name of await caches.keys()) if (name.startsWith('rio-tv-') && name !== CACHE) await caches.delete(name)
  await self.clients.claim()
})()))

self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url)
  if (e.request.method !== 'GET' || !url.href.startsWith(self.registration.scope)) return
  e.respondWith(fresh(e.request))
})

async function fresh(request) {
  const cache = await caches.open(CACHE)
  const saved = await cache.match(request)
  const asked = fetch(request, { cache: 'no-cache' }).then((res) => {
    if (res.ok) cache.put(request, res.clone())
    return res
  })
  if (!saved) return asked
  // Con mala cobertura no se espera más de tres segundos
  const late = new Promise((done) => setTimeout(done, 3000, saved.clone()))
  return Promise.race([asked.catch(() => saved), late])
}
