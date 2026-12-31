/** Los pódcast. Hace lo mismo que `Podcasts.kt` en la app de la tele, con los datos públicos de Apple. */
import { Problem } from './jellyfin.js'
import { parseTop, plainName } from './listas.js'

const TOPICS = [['Los más escuchados en España', ''], ['Noticias y actualidad', 1489], ['Historia', 1487], ['Humor', 1303], ['Crímenes y misterio', 1488],
  ['Deportes', 1545], ['Salud', 1512], ['Cultura y sociedad', 1324], ['Ciencia', 1533], ['Música', 1310]]
/** Estos solo tienen fila en iVoox. */
const ONLY_IVOOX = [['Cine y televisión', 1309], ['Videojuegos y ocio', 1502], ['Ficción sonora', 1483], ['Tecnología', 1318], ['Economía', 1321], ['Arte y libros', 1301]]

async function ask(url) {
  try {
    const res = await fetch(url, { signal: AbortSignal.timeout(20_000) })
    if (res.ok) return await res.json()
  } catch {}
  throw new Problem('No se han podido cargar los pódcast. Mira la conexión a internet y vuelve a probar.')
}

// ---- Lo que se sigue y por dónde se va: se queda en el móvil ----

const list = (key) => JSON.parse(localStorage.getItem(`podcasts.${key}`) ?? '[]')
const save = (key, all) => localStorage.setItem(`podcasts.${key}`, JSON.stringify(all))
export const followed = () => list('followed')
export const started = () => list('started')
export const heard = () => new Set(list('heard'))
export const follows = (p) => followed().some((o) => o.id === p.id)
export const follow = (p) => save('followed', follows(p) ? followed().filter((o) => o.id !== p.id) : [p, ...followed()])
export const percent = (s) => (s.episode.seconds ? Math.min(100, Math.trunc((s.second * 100) / s.episode.seconds)) : 0)

function remember({ podcast, episode }, second, total) {
  if (!(second >= 10)) return
  const seconds = Number.isFinite(total) && total > 0 ? Math.trunc(total) : episode.seconds
  const done = seconds > 0 && seconds - second < Math.min(60, seconds / 10)
  const others = started().filter((s) => s.episode.id !== episode.id)
  save('started', done ? others : [{ podcast, episode: { ...episode, seconds }, second: Math.trunc(second) }, ...others].slice(0, 30))
  const before = list('heard').filter((id) => id !== episode.id)
  save('heard', (done ? [...before, episode.id] : before).slice(-1000))
}

// ---- Lo que hay ----

/** El catálogo de iVoox (`ivoox.mjs`), por orden de escucha; los que no son de iVoox van sin temas y solo sirven para buscar. Sin él sigue saliendo lo demás. */
let ivoox = null
/** Los que Apple no tiene traen aquí sus episodios. */
const inside = new Map()
const fromIvoox = () => (ivoox ??= ask('ivoox.json').then((all) => all.podcasts.map(({ episodes, ...p }) => { if (episodes) inside.set(p.id, { podcast: p, episodes }); return p })).catch(() => { ivoox = null; return [] }))

/** Cada pódcast, en un solo sitio: los de iVoox, en las filas de iVoox, salvo los que ya están entre los más escuchados de España. */
export function mix(rows, ivoox) {
  const [first, ...topics] = rows, names = (all) => new Set(all.flatMap((p) => [p.id, plainName(p.title)]))
  const has = (set) => (p) => set.has(p.id) || set.has(plainName(p.title))
  const top = names(first[1]), theirs = names(ivoox), used = new Set()
  const own = (topic) => {
    const all = ivoox.filter((p) => !has(top)(p) && !used.has(p.id) && (!topic || p.topics.includes(topic))).slice(0, topic ? 60 : 40)
    all.forEach((p) => used.add(p.id))
    return all
  }
  return [[first[0], first[1]], ['Los más escuchados de iVoox', own()],
    ...topics.flatMap(([title, all, topic]) => [[title, all.filter((p) => !has(theirs)(p))], [`${title}, en iVoox`, own(topic)]]),
    ...ONLY_IVOOX.map(([title, topic]) => [`${title}, en iVoox`, own(topic)])]
}

let kept = null
export async function popular() {
  if (kept && Date.now() - kept.at < 3_600_000) return kept.rows
  const [theirs, ...rows] = await Promise.all([fromIvoox(), ...TOPICS.map(async ([title, topic]) =>
    [title, await ask(`https://itunes.apple.com/es/rss/toppodcasts/limit=30/${topic && `genre=${topic}/`}json`).then(parseTop).catch(() => []), topic])])
  if (!theirs.length && rows.every(([, all]) => !all.length)) throw new Problem('No se han podido cargar los pódcast. Mira la conexión a internet y vuelve a probar.')
  const mixed = mix(rows, theirs.filter((p) => p.topics.length))
  if (theirs.length && rows.every(([, all]) => all.length)) kept = { at: Date.now(), rows: mixed } // si falta algo, a la siguiente se vuelve a pedir
  return mixed
}

const program = (o) => ({ id: String(o.collectionId), title: o.collectionName, author: o.artistName ?? '', kind: o.primaryGenreName ?? '', image: o.artworkUrl600 })

/** Los del catálogo que llevan todas las palabras, en el nombre o en quien lo hace. */
export function matching(all, words) {
  const wanted = plainName(words).split(' ').filter(Boolean)
  return wanted.length ? all.filter((p) => { const t = plainName(`${p.title} ${p.author}`); return wanted.every((w) => t.includes(w)) }) : []
}
/** Delante, los que se llaman como lo que se busca; después, los demás, sin repetir. */
export function merge(words, ...lists) {
  const seen = new Set(), wanted = plainName(words)
  const all = lists.flat().filter((p) => !seen.has(p.id) && seen.add(p.id))
  return [...all.filter((p) => plainName(p.title).startsWith(wanted)), ...all.filter((p) => !plainName(p.title).startsWith(wanted))]
}

export async function search(words) {
  const [own, apple] = await Promise.all([fromIvoox().then((all) => matching(all, words).slice(0, 30)), fromApple(words).catch((e) => e)])
  if (!Array.isArray(apple) && !own.length) throw apple
  return merge(words, own, Array.isArray(apple) ? apple : [])
}

async function fromApple(words) {
  const url = `https://itunes.apple.com/search?term=${encodeURIComponent(words)}&media=podcast&country=ES&lang=es_es&limit=30`
  // Apple rechaza algunas búsquedas y a la siguiente contesta
  for (let left = 3; ; left--) {
    try { return (await ask(url)).results.map(program) } catch (e) { if (!left) throw e }
    await new Promise((done) => setTimeout(done, 700))
  }
}

let opened = []
export async function open(id) {
  if (id.startsWith('ivoox-')) {
    await fromIvoox()
    const found = inside.get(id)
    if (!found) throw new Problem('No se ha podido cargar ese pódcast. Vuelve a probar en un rato.')
    const episodes = found.episodes.map((e) => ({ ...e, about: plain(e.about) }))
    opened = episodes.map((episode) => ({ podcast: found.podcast, episode }))
    return { podcast: found.podcast, episodes }
  }
  const { results } = await ask(`https://itunes.apple.com/lookup?id=${encodeURIComponent(id)}&country=ES&entity=podcastEpisode&limit=200`)
  const first = results.find((r) => r.kind === 'podcast')
  if (!first) throw new Problem('Ese pódcast ya no está.')
  const podcast = program(first)
  // El iPhone no deja abrir sonido sin https desde una página segura, pero casi todos lo tienen también con https
  const episodes = results.filter((r) => r.wrapperType === 'podcastEpisode' && r.episodeUrl).map((r) => ({
    id: String(r.trackId), title: r.trackName, url: r.episodeUrl.replace(/^http:/, 'https:'), about: plain(r.description ?? ''),
    date: r.releaseDate, preview: /ivoox\.com/.test(r.episodeUrl) && /Escucha este episodio completo/.test(r.description ?? ''), seconds: Math.trunc((r.trackTimeMillis ?? 0) / 1000)
  }))
  opened = episodes.map((episode) => ({ podcast, episode }))
  return { podcast, episodes }
}

const plain = (html) => new DOMParser().parseFromString(html.replace(/<br\s*\/?>|<\/p>/gi, '\n'), 'text/html').body.textContent.trim().slice(0, 3000)

export const length = (seconds) => {
  const m = Math.trunc(seconds / 60)
  return !seconds ? null : m < 60 ? `${Math.max(1, m)} min` : m % 60 ? `${Math.trunc(m / 60)} h ${m % 60} min` : `${m / 60} h`
}
export const left = (s) => (s.episode.seconds ? `Quedan ${length(Math.max(60, s.episode.seconds - s.second))}` : null)
export const day = (date) => {
  const d = new Date(date)
  return new Intl.DateTimeFormat('es-ES', { day: 'numeric', month: 'short', ...(d.getFullYear() !== new Date().getFullYear() && { year: 'numeric' }) }).format(d)
}

// ---- Lo que suena ----

export const audio = document.createElement('audio')
audio.controls = true
audio.preload = 'metadata'
let now = null, last = 0, tell = () => {}
/** Siempre en la página, abajo: un navegador para el sonido si se quita de ella. */
const box = document.createElement('aside'), title = document.createElement('a')
box.className = 'sonando'
box.hidden = true
box.append(title, audio)
document.body.append(box)
/** Al ver la tele o una película, el pódcast se calla y se quita de en medio. */
export function hush() { audio.pause(); box.hidden = true }

export const isOn = (id) => now?.episode.id === id
export const find = (id) => (isOn(id) ? now : null) ?? started().find((s) => s.episode.id === id) ?? opened.find((s) => s.episode.id === id)
export const onStatus = (f) => { tell = f }
export const skip = (seconds) => { audio.currentTime = Math.max(0, audio.currentTime + seconds) }
const keep = () => { if (now) { last = Date.now(); remember(now, audio.currentTime, audio.duration) } }
/** Al ir a otra pantalla el sonido sigue; solo se apunta por dónde va. */
export function leave() { keep(); tell = () => {} }

/** Se llama dentro del toque: así Safari deja empezar con sonido. */
export function play(what) {
  if (!isOn(what.episode.id)) {
    keep()
    now = { podcast: what.podcast, episode: what.episode }
    const second = started().find((s) => s.episode.id === what.episode.id)?.second ?? 0
    audio.src = what.episode.url
    if (second) audio.addEventListener('loadedmetadata', () => { audio.currentTime = second }, { once: true })
    if ('mediaSession' in navigator) {
      navigator.mediaSession.metadata = new MediaMetadata({ title: what.episode.title, artist: what.podcast.title, artwork: what.podcast.image ? [{ src: what.podcast.image, sizes: '600x600' }] : [] })
      navigator.mediaSession.setActionHandler('seekbackward', () => skip(-15))
      navigator.mediaSession.setActionHandler('seekforward', () => skip(30))
    }
  }
  title.textContent = what.episode.title
  title.href = `#/escuchar/${encodeURIComponent(what.episode.id)}`
  box.hidden = false
  audio.play().catch((e) => { if (e.name === 'NotAllowedError') tell('Pulsa ▶ para empezar.') })
}

audio.addEventListener('playing', () => tell(''))
audio.addEventListener('pause', keep)
audio.addEventListener('ended', () => { keep(); tell('Ha terminado.') })
audio.addEventListener('timeupdate', () => { if (!audio.paused && Date.now() - last > 10_000) keep() })
audio.addEventListener('error', () => { if (audio.getAttribute('src')) { now = null; tell('No se ha podido abrir. Mira la conexión y vuelve a entrar en el episodio.') } })
addEventListener('pagehide', keep)
document.getElementById('video')?.addEventListener('play', hush)
