/**
 * El catálogo de iVoox. iVoox no ofrece ninguno para otras aplicaciones y no quiere robots en su web, así que no se toca: sale del
 * directorio público de Apple, donde están dados de alta casi todos con su RSS, y se quedan los que ese RSS dice que son de iVoox.
 */
import { parseTop, plainName } from './publico/listas.js'

const ITUNES = 'https://itunes.apple.com'
const pause = (ms) => new Promise((done) => setTimeout(done, ms))
/** De unos cuantos en unos cuantos, sin agobiar a nadie. */
async function each(list, many, work) {
  const out = [], left = [...list.entries()]
  await Promise.all(Array.from({ length: many }, async () => { for (let next; (next = left.shift());) out[next[0]] = await work(next[1]) }))
  return out
}

/** El número del pódcast en iVoox, si su RSS es de allí. */
export const ivooxId = (feed) => feed?.match(/ivoox\.com\/.*_fg_f(\d+)_/)?.[1]

/** `ranked`: por temas, los identificadores en su orden y cuánto pesa cada lista. `found`: lo que dice Apple de cada uno. */
export function choose(ranked, found) {
  const place = new Map()
  for (const { ids, from } of ranked) ids.forEach((id, i) => place.set(id, Math.min(place.get(id) ?? Infinity, from + i)))
  const seen = new Set(), out = []
  for (const p of found.filter((p) => place.has(p.id)).sort((a, b) => place.get(a.id) - place.get(b.id))) {
    const name = `${plainName(p.title)}|${plainName(p.author)}`
    if (/er[oó]tic|porno|sexo|sexual|^playlist de ivoox/i.test(p.title) || seen.has(p.feed) || seen.has(name)) continue
    seen.add(p.feed).add(name)
    out.push(p)
  }
  return out
}

export async function ivoox(open) {
  const ask = async (url) => {
    for (let left = 4; ; left--) {
      try { return await (await open(url)).json() } catch (e) { if (!left) throw e }
      await pause(1500)
    }
  }
  const { 26: all } = await ask(`${ITUNES}/WebObjects/MZStoreServices.woa/ws/genres?id=26&cc=es`)
  const lists = [['', 0]]
  for (const [id, topic] of Object.entries(all.subgenres)) lists.push([`genre=${id}/`, 200], ...Object.keys(topic.subgenres ?? {}).map((sub) => [`genre=${sub}/`, 1000]))
  const ranked = await each(lists, 6, async ([genre, from]) =>
    ({ from, ids: await ask(`${ITUNES}/es/rss/toppodcasts/limit=200/${genre}json`).then((json) => parseTop(json).map((p) => p.id), () => []) }))
  const ids = [...new Set(ranked.flatMap((l) => l.ids))], groups = []
  for (let i = 0; i < ids.length; i += 150) groups.push(ids.slice(i, i + 150))
  const known = (await each(groups, 3, (g) => ask(`${ITUNES}/lookup?country=ES&id=${g.join()}`).then((r) => r.results, () => []))).flat()
  // Algunos tienen el RSS de iVoox detrás de una dirección de FeedBurner, que hay que abrir para saberlo
  const hidden = known.filter((p) => /\/\/feeds2?\.feedburner\.com\//.test(p.feedUrl))
  const inside = new Set((await each(hidden, 6, async (p) => {
    try { return /<enclosure[^>]+ivoox\.com\//.test(await (await open(p.feedUrl.replace(/^http:/, 'https:'))).text()) && p.collectionId } catch { return null }
  })).filter(Boolean))
  // Los demás más escuchados van sin temas: no salen en las filas de iVoox, pero así se encuentran aunque el buscador de Apple no conteste
  const popular = new Set(ranked.filter((l) => l.from < 1000).flatMap((l) => l.ids.slice(0, l.from ? 60 : 200)))
  const own = (p) => ivooxId(p.feedUrl) || inside.has(p.collectionId)
  return choose(ranked, known.filter((p) => p.feedUrl && (own(p) || popular.has(String(p.collectionId)))).map((p) => ({
    id: String(p.collectionId), title: p.collectionName, author: p.artistName ?? '', kind: p.primaryGenreName ?? '', image: p.artworkUrl600 ?? '', feed: p.feedUrl,
    topics: own(p) ? p.genreIds.map(Number).filter((g) => all.subgenres[g]) : []
  })))
}

/** Los que se han pedido y Apple no tiene: su número en iVoox y en qué fila van. */
const EXTRA = [[12434468, [1489]]]

const xml = (text) => text.replace(/^<!\[CDATA\[([\s\S]*)\]\]>$/, '$1').replace(/&#(x?)([\da-f]+);/gi, (_, x, n) => String.fromCodePoint(parseInt(n, x ? 16 : 10)))
  .replace(/&(lt|gt|quot|apos|amp);/g, (_, e) => ({ lt: '<', gt: '>', quot: '"', apos: "'", amp: '&' })[e]).trim()
const tag = (text, name) => xml(text.match(new RegExp(`<${name}(?: [^>]*)?>([\\s\\S]*?)</${name}>`))?.[1].trim() ?? '')

/** Un pódcast de iVoox desde su RSS. Los episodios van aquí porque la página del iPhone no puede leer ese RSS. */
export function fromFeed(number, topics, text) {
  const [head, ...items] = text.split(/<item>/)
  const episodes = items.map((i) => ({
    id: tag(i, 'guid'), title: tag(i, 'title'), url: xml(i.match(/<enclosure [^>]*url="([^"]+)"/)?.[1] ?? '').replace(/^http:/, 'https:'), about: tag(i, 'description').slice(0, 3000),
    date: new Date(tag(i, 'pubDate')).getTime() || 0, seconds: tag(i, 'itunes:duration').split(':').reduce((all, n) => all * 60 + (Number(n) || 0), 0),
    preview: /Escucha este episodio completo<\/a>/.test(i)
  })).filter((e) => e.url).slice(0, 200)
  return {
    id: `ivoox-${number}`, title: tag(head, 'title'), author: tag(head, 'itunes:author'), kind: '', image: head.match(/<itunes:image href="([^"]+)"/)?.[1] ?? '',
    feed: `https://feeds.ivoox.com/feed_fg_f${number}_filtro_1.xml`, topics, episodes
  }
}

/** Van detrás de los primeros: no se sabe cuánto se escuchan, así que no salen entre los más escuchados. */
async function withExtra(open, all, before) {
  const old = [...(before?.podcasts ?? []), ...all.podcasts], extra = []
  for (const [number, topics] of EXTRA) {
    try {
      const p = fromFeed(number, topics, await (await open(`https://feeds.ivoox.com/feed_fg_f${number}_filtro_1.xml`)).text())
      if (!p.title || !p.episodes.length) throw new Error('sin episodios')
      extra.push(p)
    } catch (e) {
      console.warn(`Sin el pódcast ${number}: ${e.message}`)
      extra.push(...old.filter((p) => p.id === `ivoox-${number}`).slice(0, 1))
    }
  }
  const feeds = new Set(extra.map((p) => p.feed)), rest = all.podcasts.filter((p) => !feeds.has(p.feed))
  const place = rest.findIndex((p, i) => rest.slice(0, i).filter((q) => q.topics.length).length >= 60)
  return { ...all, podcasts: place < 0 ? [...rest, ...extra] : [...rest.slice(0, place), ...extra, ...rest.slice(place)] }
}

const DAY = 20 * 3_600_000
const enough = (all) => all?.podcasts?.filter((p) => p.topics.length).length >= 500
/** Las listas, una vez al día; los pedidos, siempre. Si Apple no contesta como siempre, se queda el último publicado o, sin él, el guardado aquí. */
export async function catalogue(open, published, kept, now = Date.now()) {
  const before = await open(published).then((r) => r.json()).catch(() => null)
  if (enough(before) && now - before.hecho < DAY) return withExtra(open, before, before)
  const podcasts = await ivoox(open).catch((e) => { console.warn(`Sin el catálogo de iVoox: ${e.message}`); return [] })
  return withExtra(open, enough({ podcasts }) ? { hecho: now, podcasts } : enough(before) ? before : kept(), before)
}
