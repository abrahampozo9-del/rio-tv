import * as pc from './jellyfin.js'
import { close, live, movie } from './reproductor.js'
import * as pod from './podcasts.js'

const screen = document.getElementById('pantalla')

/** Crea un elemento. Los textos entran siempre como texto, nunca como HTML. */
function h(tag, props = {}, ...children) {
  const el = document.createElement(tag)
  for (const [key, value] of Object.entries(props)) {
    if (value == null || value === false) continue
    if (key.startsWith('on')) el.addEventListener(key.slice(2), value)
    else if (key === 'style') for (const [k, v] of Object.entries(value)) el.style.setProperty(k, v)
    else el.setAttribute(key, value === true ? '' : value)
  }
  el.append(...children.flat().filter((c) => c != null && c !== false))
  return el
}
const paths = {
  tv: 'M21,3H3C1.9,3 1,3.9 1,5v12c0,1.1 0.9,2 2,2h5v2h8v-2h5c1.1,0 1.99,-0.9 1.99,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM21,17H3V5h18v12z',
  cine: 'M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4h-4z',
  podcast: 'M12,14c1.66,0 3,-1.34 3,-3V5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17,11c0,2.76 -2.24,5 -5,5s-5,-2.24 -5,-5H5c0,3.53 2.61,6.43 6,6.92V21h2v-3.08c3.39,-0.49 6,-3.39 6,-6.92h-2z',
  atras: 'M15.4,7.4L14,6l-6,6 6,6 1.4,-1.4L10.8,12z'
}
function svg(box, ...shapes) {
  const make = (name, attrs) => { const el = document.createElementNS('http://www.w3.org/2000/svg', name); for (const k in attrs) el.setAttribute(k, attrs[k]); return el }
  const el = make('svg', { viewBox: box, 'aria-hidden': 'true' })
  el.append(...shapes.map((s) => make('path', s)))
  return el
}
const icon = (name) => svg('0 0 24 24', { d: paths[name], fill: 'currentColor' })
const line = { fill: 'none', 'stroke-width': 7, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }
const logo = () => svg('0 0 180 44',
  { ...line, stroke: '#fff', d: 'M4,40 L4,4 L18,4 A10.5,10.5 0 0 1 18,25 L4,25 M17,25 L28,40 M42,4 L42,40 M112,4 L138,4 M125,4 L125,40 M148,4 L162,40 L176,4' },
  { ...line, stroke: '#22C3D6', d: 'M74,4 A18,18 0 0 1 74,40 A18,18 0 0 1 74,4 Z' }, { d: 'M69,14.5 L81,22 L69,29.5 Z', fill: '#22C3D6' })

const bar = (percent) => h('div', { class: 'barra' }, h('i', { style: { width: `${percent}%` } }))
const note = (text) => h('p', { class: 'nota' }, text)
/** Una imagen que, si no llega, deja ver lo que hay debajo. */
const image = (src, cls) => src && h('img', { src, class: cls, alt: '', loading: 'lazy', decoding: 'async', onerror: (e) => e.target.remove() })
const header = (title, back = '#/') => h('header', {}, h('a', { class: 'redondo', href: back, 'aria-label': 'Atrás' }, icon('atras')), h('h1', {}, title))

// ---- Los datos de la tele ----

let tele = null, guide = {}
const json = async (name) => { const res = await fetch(name); if (!res.ok) throw new Error(name); return res.json() }
async function loadTele() {
  if (tele && Date.now() - tele.pedido < 3_600_000) return tele.secciones
  try {
    const fresh = await json('tele.json')
    tele = { ...fresh, pedido: Date.now() }
    guide = await json('guia.json').catch(() => guide)
  } catch (e) {
    if (!tele) throw new pc.Problem('No se ha podido cargar la lista de canales. Mira la conexión a internet.')
  }
  return tele.secciones
}
function programme(channel, now = Date.now()) {
  const list = guide[channel.guia] ?? []
  const i = list.findIndex(([start, end]) => now >= start && now < end)
  if (i < 0) return null
  const [start, end, title] = list[i]
  return { title, end, next: list[i + 1], percent: Math.min(99, Math.max(1, ((now - start) * 100) / (end - start))) }
}
const hour = (t) => new Date(t).toLocaleTimeString('es-ES', { hour: 'numeric', minute: '2-digit', timeZone: 'Europe/Madrid' })

const channelLink = (section, channel) => `#/canal/${encodeURIComponent(section.titulo)}/${encodeURIComponent(channel.id)}`
function lastChannel(sections) {
  const [title, id] = JSON.parse(localStorage.getItem('lastChannel') ?? '[]')
  const section = sections.find((s) => s.titulo === title) ?? sections[0]
  return { section, channel: section.canales.find((c) => c.id === id) ?? section.canales[0] }
}

/** Mediaset prohíbe enseñar su web dentro de otra página; atresplayer y Pluto TV lo permiten. */
const embeds = (channel) => /^https:\/\/(www\.atresplayer\.com|pluto\.tv)\//.test(channel.web ?? '')
const inside = (channel) => channel.urls.length > 0 || embeds(channel)

// ---- Pantallas ----

/** `alive()` es falso cuando ya se ha ido a otra pantalla mientras llegaban los datos. */
async function home(alive) {
  const today = new Date()
  const tv = h('a', { class: 'grande tv', href: '#/tv' }, h('div', { class: 'pie' }, h('h2', {}, icon('tv'), 'TV')))
  const cine = h('a', { class: 'grande cine', href: '#/cine' }, h('div', { class: 'pie' }, h('h2', {}, icon('cine'), 'CINE SERIES')))
  screen.replaceChildren(h('div', { class: 'inicio' },
    h('header', {}, logo(), h('span', { class: 'fecha' }, today.toLocaleDateString('es-ES', { weekday: 'long', day: 'numeric', month: 'long' }))),
    installHint(), tv, cine, h('a', { class: 'boton podcast', href: '#/podcasts' }, h('span', {}, icon('podcast'), 'PÓDCAST')), h('a', { class: 'boton', href: '#/ajustes' }, 'AJUSTES')))
  const showTv = loadTele().then((sections) => {
    if (!alive()) return
    const { section, channel } = lastChannel(sections), on = programme(channel)
    // Uno que solo está en su web no se puede poner aquí dentro: entonces, a la lista
    if (inside(channel)) tv.href = channelLink(section, channel)
    tv.prepend(h('div', { class: 'logo' }, channel.nombre, image(channel.logo)), h('span', { class: 'directo-ya' }, 'EN DIRECTO'))
    tv.querySelector('.pie').append(h('b', {}, on?.title ?? channel.nombre), h('small', {}, on ? `${channel.nombre}  ·  hasta las ${hour(on.end)}` : 'Lo último que viste'), on ? bar(on.percent) : '')
    tv.after(h('a', { class: 'boton', href: '#/tv' }, 'Todos los canales'))
  }).catch(() => {})
  const showCine = pc.account.ready && pc.resume().then(async (list) => {
    const item = list[0] ?? (await pc.latest())
    if (!alive() || !item) return
    cine.prepend(image(pc.backdrop(item), 'fondo') ?? '')
    cine.querySelector('.pie').append(h('b', {}, item.title), h('small', {}, item.left ?? 'Lo último que ha llegado'), item.position ? bar(item.percent) : '')
  }).catch(() => {})
  await Promise.all([showTv, showCine])
}

function installHint() {
  const iphone = /iPhone|iPad/.test(navigator.userAgent)
  if (!iphone || navigator.standalone || matchMedia('(display-mode: standalone)').matches) return null
  return note('Para tener RIO TV con su icono: pulsa Compartir y «Añadir a pantalla de inicio».')
}

function channelCard(section, channel) {
  const on = programme(channel)
  const outside = !inside(channel)
  return h('a', { class: 'canal', href: outside ? channel.web : channelLink(section, channel), target: outside && '_blank', rel: outside && 'noopener' },
    h('div', { class: 'logo' }, channel.nombre, image(channel.logo)),
    h('div', { class: 'texto' }, h('b', {}, channel.nombre), h('small', {}, on?.title ?? (outside ? 'En su web oficial  ↗' : 'En directo')), on && bar(on.percent),
      on && outside && h('small', {}, 'En su web oficial  ↗')))
}

async function tv(alive, title) {
  screen.replaceChildren(header('TV'), note('Cargando los canales…'))
  const sections = await loadTele()
  if (!alive()) return
  const section = sections.find((s) => s.titulo === title) ?? sections[0]
  const chips = h('nav', { class: 'fichas' }, sections.map((s) =>
    h('a', { href: `#/tv/${encodeURIComponent(s.titulo)}`, 'aria-current': s === section && 'page', onclick: (e) => { e.preventDefault(); location.replace(e.currentTarget.href) } }, s.titulo)))
  screen.replaceChildren(header('TV'), chips, h('div', { class: 'canales' }, section.canales.map((c) => channelCard(section, c))))
  const current = chips.querySelector('[aria-current]')
  chips.scrollLeft = current.offsetLeft - 60
}

async function channel(alive, title, id) {
  const sections = await loadTele()
  if (!alive()) return
  const section = sections.find((s) => s.titulo === title)
  const here = section?.canales.filter(inside) ?? []
  const at = here.findIndex((c) => c.id === id)
  if (at < 0) { location.replace('#/tv'); return }
  const place = h('div', { class: 'video' }), info = h('div', { class: 'info' }), below = h('div', { class: 'canales' })
  screen.replaceChildren(h('div', { class: 'viendo' }, header(section.titulo, `#/tv/${encodeURIComponent(title)}`), place, info), below)
  let index = at
  /** Se llama dentro del toque: así Safari deja empezar con sonido. */
  function show(i) {
    index = (i + here.length) % here.length
    const c = here[index], on = programme(c)
    localStorage.setItem('lastChannel', JSON.stringify([title, c.id]))
    history.replaceState(null, '', channelLink(section, c))
    place.querySelector('.fallo, .oficial')?.remove()
    place.classList.remove('web')
    info.replaceChildren(
      h('h2', {}, c.nombre), h('p', {}, on ? `${on.title}  ·  hasta las ${hour(on.end)}` : 'En directo'), on ? bar(on.percent) : '',
      on?.next ? h('small', {}, `Después: ${on.next[2]}`) : '',
      h('div', { class: 'dos' },
        h('button', { class: 'boton', onclick: () => show(index - 1) }, '‹  Anterior'), h('button', { class: 'boton', onclick: () => show(index + 1) }, 'Siguiente  ›')))
    below.replaceChildren(...here.map((other, n) => {
      const card = channelCard(section, other)
      if (n === index) card.setAttribute('aria-current', 'true')
      card.addEventListener('click', (e) => { e.preventDefault(); show(n); scrollTo({ top: 0, behavior: 'smooth' }) })
      return card
    }))
    const official = () => {
      place.classList.add('web')
      place.append(h('iframe', { class: 'oficial', src: c.web, title: c.nombre, allow: 'autoplay; fullscreen; encrypted-media; picture-in-picture', allowfullscreen: true }))
    }
    if (!c.urls.length) { close(); official(); return }
    live(c, place, () => embeds(c) ? official() : place.append(h('div', { class: 'fallo' }, h('p', {}, `${c.nombre} no está emitiendo ahora.`),
      c.web ? h('a', { class: 'boton claro', href: c.web, target: '_blank', rel: 'noopener' }, 'Verlo en su web oficial') : '')))
  }
  show(at)
}

const connect = () => [note('Aquí salen las películas y series del PC de casa. Falta conectarlo.'), h('a', { class: 'boton claro', href: '#/ajustes' }, 'Conectar el PC de casa')]

function row(title, items, wideCards) {
  if (!items.length) return null
  return h('section', {}, h('h2', {}, title), h('div', { class: 'fila' }, items.map((i) =>
    h('a', { class: wideCards ? 'ancha' : 'cartel', href: `#/ficha/${i.id}` },
      h('div', { class: 'marco' }, h('span', {}, i.title), image(wideCards ? pc.wide(i) : pc.poster(i)), i.percent > 0 && i.percent < 100 && bar(i.percent)), wideCards && h('small', {}, i.title)))))
}

let catalogue = null
async function cine(alive) {
  screen.replaceChildren(header('CINE SERIES'))
  if (!pc.account.ready) { screen.append(...connect()); return }
  // Mientras llega lo nuevo, lo de antes
  if (catalogue) screen.append(...catalogue)
  else screen.append(note('Cargando…'))
  const [resume, movies, series] = await Promise.all([pc.resume(), pc.all('Movie'), pc.all('Series')])
  if (!alive()) return
  const recent = movies.length < 16 ? [] : movies.toSorted((a, b) => (a.added < b.added ? 1 : -1)).slice(0, 12)
  catalogue = [row('Continuar viendo', resume, true), row('Añadidas hace poco', recent), row('Películas', movies), row('Series', series)].filter(Boolean)
  const kept = scrollY
  screen.replaceChildren(header('CINE SERIES'), ...(catalogue.length ? catalogue : [note('Aún no hay películas ni series en tu servidor.')]))
  scrollTo(0, kept)
}

const capital = (s) => s[0].toUpperCase() + s.slice(1)

async function detail(alive, id) {
  if (!pc.account.ready) { location.replace('#/cine'); return }
  screen.replaceChildren(header('', '#/cine'), note('Cargando…'))
  const item = await pc.one(id)
  const episodes = item.type === 'Series' ? await pc.episodes(id) : []
  if (!alive()) return
  const refresh = () => { if (alive()) detail(alive, id).catch(fail(alive)) }
  const facts = [item.score ? `★ ${item.score.toLocaleString('es-ES', { maximumFractionDigits: 1 })}` : null, item.year, item.length, item.rating, item.quality].filter(Boolean)
  const trailer = item.trailers.map((t) => t.match(/(?:v=|youtu\.be\/)([\w-]{11})/)?.[1]).find(Boolean)
  const page = h('article', { class: 'ficha' },
    h('div', { class: 'portada' }, image(pc.backdrop(item) ?? pc.poster(item)), h('a', { class: 'redondo', href: item.type === 'Episode' ? `#/ficha/${item.seriesId}` : '#/cine', 'aria-label': 'Atrás' }, icon('atras'))),
    h('h1', {}, item.title), item.series && h('h2', {}, episodeName(item)),
    h('p', { class: 'datos' }, facts.map((f) => h('span', {}, String(f)))), item.genres.length > 0 && h('small', {}, item.genres.join(', ')))
  if (item.type !== 'Series') page.append(...playButtons(item, refresh))
  if (item.overview) page.append(h('p', {}, item.overview))
  if (item.subtitles.length) page.append(h('small', {}, `Subtítulos: ${item.subtitles.join(', ')}. Se ponen con el botón del reproductor.`))
  if (trailer) page.append(h('a', { class: 'boton', href: `https://www.youtube.com/watch?v=${trailer}`, target: '_blank', rel: 'noopener' }, 'Ver el tráiler'))
  page.append(...episodeList(episodes))
  screen.replaceChildren(page)
}

const episodeName = (e) => (e.index != null ? `${e.season != null ? `T${e.season} E${e.index}` : e.index}. ${e.name}` : e.name)

function playButtons(item, refresh) {
  const first = pc.firstAudio(item.audios)
  let audio = first?.index, ready = null
  // Se pide ya al PC de dónde sale, para que el vídeo empiece en el mismo toque
  function prepare() {
    ready = null
    const wanted = audio
    pc.playback(item, { audio }).then((r) => { if (wanted === audio) ready = r }).catch(() => {})
  }
  prepare()
  const start = (from) => () => {
    const got = ready
    ready = null
    movie(item, { from, audio, ready: got, closed: refresh })
  }
  const seconds = item.position / 10_000_000
  const out = [h('button', { class: 'boton claro', onclick: start(seconds) }, seconds ? 'Continuar' : 'Reproducir')]
  if (seconds) out.unshift(h('div', { class: 'llevo' }, bar(item.percent), h('small', {}, item.left ?? '')))
  if (seconds) out.push(h('button', { class: 'boton', onclick: start(0) }, 'Desde el principio'))
  if (item.audios.length > 1) {
    const repeated = (a) => item.audios.some((b) => b !== a && b.language === a.language)
    out.push(h('label', { class: 'idioma' }, 'Idioma', h('select', { onchange: (e) => { audio = Number(e.target.value); prepare() } },
      item.audios.map((a) => h('option', { value: a.index, selected: a === first }, a.language ? capital(a.language) + (repeated(a) ? ` (${a.title})` : '') : a.title)))))
  }
  return out
}

function episodeList(episodes) {
  const seasons = [...Map.groupBy(episodes, (e) => e.season)]
  return seasons.map(([season, list]) => h('section', { class: 'episodios' },
    seasons.length > 1 && h('h2', {}, season == null ? 'Otros episodios' : season === 0 ? 'Especiales' : `Temporada ${season}`),
    list.map((e) => h('a', { class: 'canal', href: `#/ficha/${e.id}` },
      h('div', { class: 'marco' }, image(pc.wide(e))),
      h('div', { class: 'texto' }, h('b', {}, e.index != null ? `${e.index}. ${e.name}` : e.name), h('small', {}, e.left ?? [e.length, e.played && 'Visto'].filter(Boolean).join('  ·  ')),
        e.percent > 0 && e.percent < 100 && bar(e.percent))))))
}

// ---- Pódcast ----

const square = (href, title, picture, percent = 0) => h('a', { class: 'cuadrada', href }, h('div', { class: 'marco' }, h('span', {}, title), image(picture), percent > 0 && bar(percent)), h('small', {}, title))
const podcastRow = (title, list, card) => list.length ? h('section', {}, h('h2', {}, title), h('div', { class: 'fila' }, list.map(card))) : ''
const podcastCard = (p) => square(`#/podcast/${p.id}`, p.title, p.image)

async function podcasts(alive, words) {
  const field = h('input', { type: 'search', placeholder: 'Buscar un pódcast', 'aria-label': 'Buscar un pódcast', enterkeyhint: 'search', value: words })
  const form = h('form', { onsubmit: (e) => { e.preventDefault(); field.blur(); location.hash = field.value.trim() ? `#/podcasts/${encodeURIComponent(field.value.trim())}` : '#/podcasts' } }, field)
  const mine = words ? [] : [podcastRow('Seguir escuchando', pod.started(), (s) => square(`#/escuchar/${encodeURIComponent(s.episode.id)}`, s.episode.title, s.podcast.image, pod.percent(s))),
    podcastRow('Los que sigues', pod.followed(), podcastCard)]
  const loading = note(words ? 'Buscando…' : 'Cargando los pódcast…')
  screen.replaceChildren(header('PÓDCAST', words ? '#/podcasts' : '#/'), form, ...mine, loading)
  const rows = words ? [[`Resultados de «${words}»`, await pod.search(words)]] : await pod.popular()
  if (!alive()) return
  loading.remove()
  screen.append(...rows.map(([title, list]) => podcastRow(title, list, podcastCard)).filter(Boolean))
  if (words && !rows[0][1].length) screen.append(note('No se ha encontrado. Prueba con menos palabras.'))
}

async function podcast(alive, id) {
  screen.replaceChildren(header('', '#/podcasts'), note('Cargando los episodios…'))
  const { podcast: p, episodes } = await pod.open(id)
  if (!alive()) return
  const follow = h('button', { class: 'boton', onclick: () => { pod.follow(p); name() } })
  const name = () => { follow.textContent = pod.follows(p) ? 'Dejar de seguir' : 'Seguir' }
  name()
  const going = new Map(pod.started().map((s) => [s.episode.id, s])), heard = pod.heard()
  screen.replaceChildren(header(p.title, '#/podcasts'), h('div', { class: 'programa' }, h('div', { class: 'marco' }, image(p.image)), h('div', {}, h('small', {}, [p.author, p.kind].filter(Boolean).join('  ·  ')), follow)),
    h('section', { class: 'episodios' }, episodes.map((e) => {
      const on = going.get(e.id)
      return h('a', { class: 'canal', href: `#/escuchar/${encodeURIComponent(e.id)}`, onclick: () => pod.play({ podcast: p, episode: e }) },
        h('div', { class: 'texto entero' }, h('b', {}, e.title), h('small', {}, [pod.day(e.date), on ? pod.left(on) : pod.length(e.seconds), e.preview && 'Solo un avance', heard.has(e.id) && 'Escuchado'].filter(Boolean).join('  ·  ')), on && bar(pod.percent(on))))
    })), episodes.length ? '' : note('Este pódcast no tiene episodios que se puedan escuchar aquí.'))
}

/** Lo que suena sigue sonando aunque se vaya a otra pantalla o se apague el móvil. */
function listen(alive, id) {
  const what = pod.find(id)
  if (!what) { location.replace('#/podcasts'); return }
  const status = h('p', { class: 'nota', role: 'status' })
  const button = (text, seconds) => h('button', { class: 'boton', onclick: () => pod.skip(seconds) }, text)
  screen.replaceChildren(header('', `#/podcast/${what.podcast.id}`), h('article', { class: 'escuchar' }, h('div', { class: 'marco' }, image(what.podcast.image)),
    h('b', { class: 'acento' }, what.podcast.title), h('h2', {}, what.episode.title), h('small', {}, [pod.day(what.episode.date), pod.length(what.episode.seconds)].filter(Boolean).join('  ·  ')),
    h('div', { class: 'dos' }, button('‹‹  15 s', -15), button('30 s  ››', 30)), status, h('p', { class: 'descripcion' }, what.episode.about)))
  pod.onStatus((text) => { status.textContent = text })
  if (!pod.isOn(id) || pod.audio.paused) pod.play(what)
}

function settings() {
  const { server, user, ready } = pc.account
  const status = h('p', { class: 'nota', role: 'status' })
  const field = (name, text, props) => h('label', {}, text, h('input', { name, autocapitalize: 'none', autocorrect: 'off', spellcheck: 'false', ...props }))
  const button = h('button', { class: 'boton claro' }, ready ? 'Volver a entrar' : 'Entrar')
  const form = h('form', {
    onsubmit: async (e) => {
      e.preventDefault()
      const data = new FormData(form)
      button.disabled = true
      status.textContent = 'Entrando…'
      try {
        await pc.login(data.get('server'), data.get('user'), data.get('pass'))
        catalogue = null
        location.hash = '#/cine'
      } catch (problem) {
        status.textContent = problem.message
      } finally {
        button.disabled = false
      }
    }
  }, field('server', 'Dirección', { value: server, placeholder: 'https://…', inputmode: 'url', required: true }),
  field('user', 'Usuario', { value: user, autocomplete: 'username', required: true }), field('pass', 'Contraseña', { type: 'password', autocomplete: 'current-password' }), button, status)
  const big = h('button', {
    class: 'boton', onclick: () => { localStorage.setItem('bigText', localStorage.getItem('bigText') === '1' ? '' : '1'); textSize(); settings() }
  }, `Letra: ${localStorage.getItem('bigText') === '1' ? 'grande' : 'normal'}`)
  screen.replaceChildren(header('AJUSTES'), h('div', { class: 'ajustes' },
    h('h2', {}, 'PC de casa'), ready ? note(`Conectado como ${user}.`) : note('Para ver las películas y series. La tele funciona sin esto.'), form,
    ready && h('button', { class: 'boton', onclick: () => { pc.account.forget(); catalogue = null; settings() } }, 'Desconectar'), h('h2', {}, 'Pantalla'), big))
}

const textSize = () => { document.documentElement.classList.toggle('letra-grande', localStorage.getItem('bigText') === '1') }

// ---- De una pantalla a otra ----

const fail = (alive) => (e) => {
  if (!alive()) return
  console.error(e)
  screen.querySelectorAll('.nota').forEach((n) => n.remove())
  screen.append(note(e instanceof pc.Problem ? e.message : 'Algo ha fallado.'),
    e.code === 401 ? h('a', { class: 'boton claro', href: '#/ajustes' }, 'AJUSTES') : h('button', { class: 'boton claro', onclick: go }, 'Volver a probar'))
}

let turn = 0, shown = null
const scrolls = new Map()
async function go() {
  const mine = ++turn, alive = () => mine === turn
  if (shown != null) scrolls.set(shown, scrollY)
  shown = location.hash
  close()
  pod.leave()
  const [name, ...args] = location.hash.replace(/^#\/?/, '').split('/').map(decodeURIComponent)
  const page = { tv, canal: channel, cine, ficha: detail, ajustes: settings, podcasts, podcast, escuchar: listen }[name] ?? home
  if (name === 'canal') pod.hush() // el pódcast no suena a la vez que la tele
  scrollTo(0, 0)
  const back = scrolls.get(shown) ?? 0
  try { await page(alive, ...args) } catch (e) { fail(alive)(e) }
  if (alive() && back && name !== 'canal' && scrollY === 0) scrollTo(0, back)
}
addEventListener('hashchange', go)
textSize()
go()
if ('serviceWorker' in navigator) navigator.serviceWorker.register('sw.js').catch(() => {})
