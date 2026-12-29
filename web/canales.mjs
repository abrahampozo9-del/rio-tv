/**
 * La lista de canales de la versión web: el mismo resultado que `Live.load()` en la app de la tele. Los nombres,
 * el orden, las categorías, Pluto TV y las páginas oficiales se leen del código Kotlin, para no tenerlos dos veces.
 */
import { readFileSync } from 'node:fs'

const kotlin = (file) => readFileSync(new URL(`../android-tv/app/src/main/java/tv/aliosa/${file}.kt`, import.meta.url), 'utf8')

/** Lo que hay entre los paréntesis de `val nombre = …( … )`. */
export function block(source, name) {
  const from = source.search(new RegExp(`val ${name}\\b`))
  if (from < 0) throw new Error(`No está «${name}» en el código de la app`)
  const equals = source.indexOf('=', from)
  const start = source.indexOf('(', equals)
  let depth = 0
  for (let i = start; i < source.length; i++) {
    if (source.startsWith('"""', i)) i = source.indexOf('"""', i + 3) + 2
    else if (source[i] === '"') { for (i++; source[i] !== '"'; i++) if (source[i] === '\\') i++ }
    else if (source.startsWith('//', i)) i = source.indexOf('\n', i)
    else if (source[i] === '(') depth++
    else if (source[i] === ')' && --depth === 0) return source.slice(start + 1, i)
  }
  throw new Error(`«${name}» no se cierra`)
}
const filled = (list, name) => {
  if (list.length === 0) throw new Error(`«${name}» ha salido vacío: ¿ha cambiado el código de la app?`)
  return list
}
const strings = (source, name) => filled([...block(source, name).matchAll(/"([^"\n]*)"/g)].map((m) => m[1]), name)
const pairs = (source, name) => new Map(filled([...block(source, name).matchAll(/"([^"\n]*)" to "([^"\n]*)"/g)].map((m) => [m[1], m[2]]), name))

const live = kotlin('Live'), tdt = kotlin('Tdt'), official = kotlin('Official'), pluto = kotlin('Pluto')

const FAVOURITES = 'Los de siempre', ANDALUSIA = 'Andalucía', ELSEWHERE = 'Otras comunidades', OTHERS = 'Otros canales'
const favourites = strings(live, 'favourites').map((id) => `${id}.es`)
const alsoIn = new Map([...pairs(live, 'alsoIn')].map(([id, to]) => [`${id}.es`, to]))
export const tdtIds = pairs(live, 'tdtIds')
const categoryNames = pairs(live, 'categoryNames')
const categoryOrder = [ANDALUSIA, ...strings(live, 'categoryOrder')]
const shortNames = pairs(live, 'shortNames')
const elsewhere = new RegExp(strings(live, 'elsewhere').join(''), 'i')

const tdtCategories = pairs(tdt, 'categories')
const regions = new Set([ANDALUSIA, ...strings(tdt, 'regions')])
const andalusian = new Set(strings(tdt, 'andalusian'))
const silent = strings(tdt, 'silent')
const notTv = new RegExp(block(tdt, 'notTv').match(/"""([^]*?)"""/)[1], 'i')

const hosts = new Map([...official.matchAll(/const val (\w+) = "([^"]+)"/g)].map((m) => [m[1], m[2]]))
const pages = filled([...official.matchAll(/Page\("([^"]+)", "([^"]+)", "([^"]+)", (\w+) \+ "([^"]+)"\)/g)], 'pages')
  .map(([, id, name, group, host, path]) => ({ id, name, group, url: hosts.get(host) + path }))

const plutoHost = pluto.match(/PAGE = "([^"]+)"/)[1], plutoLogos = pluto.match(/LOGOS = "([^"]+)"/)[1]
const catalogue = filled([...block(pluto, 'catalogue').matchAll(/"(\w+)" to """([^]*?)"""/g)], 'catalogue').flatMap(([, group, text]) =>
  text.trim().split('\n').map((line) => line.trim().match(/^(\S+) (\S+) (.+)$/)).map(([, number, id, name]) => ({ group, number, id, name })))

export const plain = (text) => text.toLowerCase().normalize('NFD').replace(/\p{Mn}/gu, '')
const first = (list, keyOf) => { const map = new Map(); for (const x of list) if (!map.has(keyOf(x))) map.set(keyOf(x), x); return map }
const byName = (a, b) => (a.name.toLowerCase() < b.name.toLowerCase() ? -1 : a.name.toLowerCase() > b.name.toLowerCase() ? 1 : 0)
const attribute = (line, name) => line.match(new RegExp(` ${name}="([^"]*)"`))?.[1] ?? ''

/** Lee una lista .m3u entera, tal cual. */
export function entries(text) {
  const out = []
  let info = null, referrer = null
  for (const raw of text.split('\n')) {
    const line = raw.trim()
    if (line.startsWith('#EXTINF')) { info = line; referrer = null }
    else if (line.startsWith('#EXTVLCOPT:http-referrer=')) referrer = line.slice(line.indexOf('=') + 1)
    else if (line && !line.startsWith('#') && info) {
      const full = info.slice(info.lastIndexOf(',') + 1).trim()
      const name = full.replace(/\s*(\(\d+[pi]\)|\[[^\]]*\]|\(Spain\))/g, '').trim()
      const tvgId = attribute(info, 'tvg-id')
      if (name) out.push({
        name, tvgId, id: tvgId.split('@')[0], logo: attribute(info, 'tvg-logo') || null,
        groups: attribute(info, 'group-title').split(';').map((g) => g.trim()).filter(Boolean),
        streams: [{ url: line, referrer }], restricted: /geo-blocked/i.test(full), partTime: /not 24\/7/i.test(full), region: null, guideId: null
      })
      info = null
    }
  }
  return out
}

const parse = (text) => [...first(entries(text).filter((c) => !c.partTime && (!c.restricted || favourites.includes(c.id))), (c) => c.name.toLowerCase()).values()].sort(byName)

const knownId = (e) => e.name.startsWith('Canal Sur 2') ? 'CanalSur2.es' : e.name === 'Canal Sur Más Noticias' ? 'CanalSurNoticias.es'
  : e.tvgId === 'La2_CAT.TV' ? 'La2Catalunya.es' : tdtIds.get(e.id)
const tdtKey = (name) => plain(name).replace(/\b(tv|television|televisio|telebista|canal)\b/g, '').replaceAll('horas', 'h').replace(/[^a-z0-9]/g, '') || name.toLowerCase()
const tdtName = (name) => name.replace(/\s+(GEO|HD|SD)$/, '')
const regionOf = (e) => e.groups.find((g) => regions.has(g)) ?? null
const join = (streams) => [...first([...streams].sort((a, b) => !!b.referrer - !!a.referrer), (s) => s.url).keys()]
  .map((url) => streams.find((s) => s.url === url && s.referrer) ?? streams.find((s) => s.url === url))
  .sort((a, b) => streams.findIndex((s) => s.url === a.url) - streams.findIndex((s) => s.url === b.url))

/** `Tdt.merge`: junta las dos listas por identificador, dirección o nombre. */
function merge(channels, more) {
  const byId = first(channels, (c) => c.id), names = first(channels, (c) => tdtKey(c.name))
  const byUrl = new Map(channels.flatMap((c) => c.streams.map((s) => [s.url, c])))
  const found = new Map(), added = new Map()
  const push = (map, key, value) => map.has(key) ? map.get(key).push(value) : map.set(key, [value])
  for (const e of more) {
    if (e.name.endsWith('GEO CAT') || e.streams[0].url.includes('[')) continue
    const known = knownId(e), group = e.groups[0]
    if (!known && ((!tdtCategories.has(group) && !regions.has(group)) || notTv.test(e.name))) continue
    const name = tdtName(e.name)
    const same = known ? byId.get(known) : byUrl.get(e.streams[0].url) ?? names.get(tdtKey(name))
    if (same) push(found, same, e)
    else push(added, tdtKey(name), { ...e, name, tvgId: known ?? e.tvgId, id: (known ?? e.tvgId).split('@')[0], guideId: e.tvgId || null })
  }
  const old = channels.map((c) => {
    const extra = found.get(c)
    if (!extra) return andalusian.has(c.id) ? { ...c, region: ANDALUSIA } : c
    const region = extra.map(regionOf).find(Boolean) ?? null
    return {
      ...c, region, name: region === ANDALUSIA && !knownId(extra[0]) ? tdtName(extra[0].name) : c.name,
      streams: join([...c.streams, ...extra.flatMap((e) => e.streams)]), guideId: extra[0].tvgId || c.id
    }
  })
  const fresh = [...added.values()].map((same) => ({
    ...same[0], groups: same[0].groups.map((g) => tdtCategories.get(g)).filter(Boolean),
    streams: join(same.flatMap((e) => e.streams)), region: regionOf(same[0])
  }))
  return [...first([...old, ...fresh], (c) => c.name.toLowerCase()).values()]
    .map((c) => ({ ...c, streams: c.streams.filter((s) => !silent.some((x) => s.url.includes(x))) })).filter((c) => c.streams.length)
}

function addOfficial(channels) {
  const key = (name) => name.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
  const out = [...channels]
  for (const p of pages) {
    let i = channels.findIndex((c) => c.id === p.id)
    if (i < 0) i = channels.findIndex((c) => key(c.name) === key(p.name))
    if (i >= 0) out[i] = { ...out[i], page: p.url }
    else out.push({ name: p.name, id: p.id, logo: null, groups: [p.group], streams: [], page: p.url, region: null })
  }
  return out
}

function addPluto(channels) {
  const key = (name) => plain(name.replace(/ (ES|Spain)$/, '')).replace(/[^a-z0-9+]/g, '')
  const rest = [...channels]
  const ours = catalogue.map((e, order) => {
    const page = `${plutoHost}${e.number}/`
    let i = rest.findIndex((c) => c.streams.some((s) => s.url.includes(e.id)))
    if (i < 0) i = rest.findIndex((c) => !c.region && key(c.name) === key(e.name))
    if (i < 0) return { name: e.name, id: `Pluto${e.number}.es`, logo: `${plutoLogos}${e.id}/colorLogoPNG.png`, groups: [e.group], streams: [], page, region: null, order }
    const [same] = rest.splice(i, 1)
    return { ...same, name: e.name, groups: [e.group], page, order }
  })
  return [...rest, ...ours]
}

/**
 * Lo que un iPhone puede abrir desde una página segura: HLS por https. Fuera quedan las señales por http, las DASH y
 * las que exigen decir de qué web se viene o son plantillas de anuncios sin rellenar ([ID]). Un canal que se queda sin ninguna y sin página oficial no se enseña.
 */
const playable = (s) => s.url.startsWith('https://') && !s.url.includes('[') && !s.referrer && !/\.mpd(\?|$)/.test(s.url)

/** Todo junto: `[{titulo, canales: [{id, nombre, logo, guia, urls, web}]}]`. */
export function build(list, spare, tdtList, checked = {}) {
  const byId = Map.groupBy(entries(spare), (c) => c.tvgId)
  const good = new Set(checked.bien), bad = new Set(checked.mal)
  const rank = (s) => (good.has(s.url) ? 0 : bad.has(s.url) ? 2 : 1)
  const known = parse(list).map((c) => {
    const extra = (byId.get(c.tvgId) ?? []).flatMap((e) => e.streams).filter((s) => !s.url.includes('['))
    return { ...c, streams: [...first([...c.streams, ...extra], (s) => s.url).values()] }
  })
  const merged = merge(known, entries(tdtList)).map((c) => ({ ...c, streams: [...c.streams].sort((a, b) => rank(a) - rank(b)) })).sort(byName)
  const all = addPluto(addOfficial(merged))
    .map((c) => ({ ...c, streams: c.streams.filter(playable).slice(0, 5) })).filter((c) => c.streams.length || c.page)

  const ids = first(all, (c) => c.id)
  const main = favourites.map((id) => ids.get(id)).filter(Boolean)
  const rest = all.filter((c) => !main.includes(c))
  const groups = new Map()
  const put = (title, c) => groups.has(title) ? groups.get(title).push(c) : groups.set(title, [c])
  for (const c of main) if (alsoIn.has(c.id)) put(alsoIn.get(c.id), c)
  for (const c of rest.sort((a, b) => (a.order ?? -1) - (b.order ?? -1))) {
    const names = c.groups.map((g) => categoryNames.get(g)).filter(Boolean)
    const titles = c.region === ANDALUSIA ? [ANDALUSIA] : c.region || elsewhere.test(c.name) ? [ELSEWHERE] : names.length ? names : [OTHERS]
    for (const t of titles) put(t, c)
  }
  const place = (t) => (t === ELSEWHERE ? 1000 : categoryOrder.includes(t) ? categoryOrder.indexOf(t) : 999)
  const sorted = [...groups].sort(([a], [b]) => place(a) - place(b) || (a < b ? -1 : 1))
  return [[FAVOURITES, main], ...sorted].filter(([, list]) => list.length).map(([titulo, list]) => ({
    titulo, canales: list.map((c) => ({
      id: c.id || c.name, nombre: shortNames.get(c.name) ?? c.name, logo: c.logo, guia: c.guideId ?? c.id, urls: c.streams.map((s) => s.url), web: c.page ?? null
    }))
  }))
}
