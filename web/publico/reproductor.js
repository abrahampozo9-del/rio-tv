/** El único vídeo de la página, para la tele y para las películas. */
import { playback, release, report } from './jellyfin.js'

const box = document.getElementById('reproductor'), video = document.getElementById('video')
const label = document.getElementById('viendo'), notice = document.getElementById('aviso')
let now = null // lo que se está viendo: { stop, failed, ... }
let timer = 0

const say = (text = '') => { notice.textContent = text }
/** Safari no deja empezar solo si el toque queda lejos: entonces basta con pulsar el botón del reproductor. */
const begin = () => video.play().catch((e) => { if (e.name !== 'NotAllowedError') return; clearTimeout(timer); say('Pulsa ▶ para empezar.') })

function open(what, name) {
  now?.stop?.()
  now = what
  clearTimeout(timer)
  label.textContent = name
  say('Preparando…')
}

function empty() {
  clearTimeout(timer)
  video.pause()
  video.removeAttribute('src')
  video.load()
}

/** Cierra lo que se esté viendo. */
export function close() {
  if (!now) return
  const old = now
  now = null
  old.stop?.()
  empty()
  box.hidden = true
  document.body.append(box)
  old.closed?.()
}

document.getElementById('cerrar').addEventListener('click', close)
video.addEventListener('play', () => now?.waiting?.())
video.addEventListener('playing', () => { clearTimeout(timer); say(); now?.playing?.() })
video.addEventListener('error', () => { if (video.getAttribute('src')) now?.failed?.() })
video.addEventListener('pause', () => now?.paused?.())
video.addEventListener('ended', () => now?.ended?.())
video.addEventListener('loadedmetadata', () => now?.loaded?.())
video.addEventListener('timeupdate', () => now?.tick?.())
addEventListener('pagehide', () => now?.leaving?.())

// ---- Tele ----

/** Pone un canal dentro de `where`. Si una señal no va, prueba la siguiente; si no va ninguna, llama a `lost`. */
export function live(channel, where, lost) {
  where.append(box)
  box.hidden = false
  box.className = 'directo'
  let next = 0
  const me = {
    failed: () => { if (now === me) tryNext() },
    // También al pulsar ▶ más tarde: hasta entonces no se espera a nada
    waiting: () => { clearTimeout(timer); timer = setTimeout(tryNext, 12_000) }
  }
  function tryNext() {
    clearTimeout(timer)
    if (next >= channel.urls.length) { empty(); say(); now = null; box.hidden = true; lost(); return }
    video.src = channel.urls[next++]
    me.waiting()
    begin()
  }
  open(me, channel.nombre)
  // Con el vídeo parado a propósito, que no salte de señal
  me.paused = () => clearTimeout(timer)
  tryNext()
}

// ---- Películas ----

/**
 * Pone una película o un episodio. `ready`: lo que ya se pidió al PC al abrir la ficha; con eso el vídeo empieza en el
 * mismo toque. `closed` recibe si se vio hasta el final.
 */
export function movie(item, { from = 0, audio, ready, closed }) {
  box.className = 'pelicula'
  box.hidden = false
  let session = null, converted = false, lastReport = 0, started = false, position = from, ended = false, asked = 0
  const stopped = () => {
    if (!session) return
    const old = session
    session = null
    if (started) me.reported = report('stop', item, old, ended ? video.duration || position : position)
    release(old)
  }
  const me = {
    reported: null,
    stop: stopped,
    closed: async () => { await me.reported; closed?.(ended) },
    loaded: () => {
      if (position > 0) video.currentTime = position
      hideSubtitles()
    },
    playing: () => { if (!started) { started = true; report('start', item, session, position) } },
    tick: () => {
      if (!started || video.seeking || !video.currentTime) return
      position = video.currentTime
      if (Date.now() - lastReport > 10_000) { lastReport = Date.now(); report('progress', item, session, position, video.paused) }
    },
    paused: () => { if (started && session) report('progress', item, session, position, true) },
    ended: () => { ended = true; close() },
    // El móvil puede cerrar la página sin avisar más: se deja apuntado el minuto
    leaving: () => { if (started && session) report('stop', item, session, position) },
    failed: () => {
      if (converted) { say('No se ha podido abrir. Comprueba que el PC esté encendido y vuelve a probar.'); return }
      converted = true
      say('El PC la está convirtiendo…')
      stopped()
      started = false
      start(playback(item, { audio, convert: true }))
    }
  }
  async function start(source) {
    const turn = ++asked
    try {
      const got = source instanceof Promise ? await source : source
      if (now !== me || turn !== asked) { release(got.session); return }
      play(got)
    } catch (e) {
      if (now === me) say(e.message)
    }
  }
  function play({ url, session: id }) {
    session = id
    video.src = url
    begin()
  }
  open(me, item.series ? `${item.series} · ${item.name}` : item.name)
  if (ready) play(ready)
  else start(playback(item, { audio }))
}

/** Las películas empiezan sin subtítulos; se ponen con el botón del propio reproductor. */
function hideSubtitles() {
  const off = () => { for (const t of video.textTracks) if (t.mode === 'showing') t.mode = 'disabled' }
  off()
  // Safari los elige un poco después de empezar; a partir de ahí, manda quien está viendo
  setTimeout(off, 500)
}
