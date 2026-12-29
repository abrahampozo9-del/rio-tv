/** Qué echan ahora y después, de las mismas dos guías que la app de la tele (`Guide.kt`), solo para los canales de la lista. */
import { createInterface } from 'node:readline'
import { Readable } from 'node:stream'
import { createGunzip } from 'node:zlib'
import { tdtIds } from './canales.mjs'

/** De la guía dobleM: su nombre y el identificador del canal. Los demás salen de TDTChannels. */
const extraIds = new Map([['La Sexta HD', 'LaSexta.es'], ['Neox', 'Neox.es'], ['Nova', 'Nova.es'], ['Mega', 'Mega.es'], ['Historia', 'Historia.es']])
const HOURS = 48 * 3_600_000

export const guideKey = (id) => (tdtIds.get(id) ?? id).replace(/\.[^.]*$/, '').replaceAll('_', '').toLowerCase()

/** «20261225203000 +0100» en milisegundos. */
export function time(text) {
  const m = text?.match(/^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)(?: ([+-]\d\d)(\d\d))?/)
  return m ? Date.parse(`${m[1]}-${m[2]}-${m[3]}T${m[4]}:${m[5]}:${m[6]}${m[7] ? `${m[7]}:${m[8]}` : 'Z'}`) : 0
}

const entities = { lt: '<', gt: '>', quot: '"', apos: "'", amp: '&' }
const text = (xml) => xml.replace(/&(lt|gt|quot|apos|amp);/g, (_, e) => entities[e]).replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(n)).replace(/\s+/g, ' ').trim()

/** Lee la guía según llega (la dobleM ocupa casi 100 MB). `idOf` dice de qué canal es, o nada si no interesa. */
export async function read(gzip, idOf, now, out) {
  const from = gzip.pipe(createGunzip())
  let pending = null
  for await (const line of createInterface({ input: from, crlfDelay: Infinity })) {
    for (const part of line.split(/(?=<programme |<title)/)) {
      if (part.startsWith('<programme ')) {
        const id = idOf(part.match(/ channel="([^"]*)"/)?.[1] ?? '')
        const start = time(part.match(/ start="([^"]*)"/)?.[1]), end = time(part.match(/ stop="([^"]*)"/)?.[1])
        pending = id && end > now && start < now + HOURS ? [id, start, end] : null
      } else if (pending && part.startsWith('<title')) {
        const [id, start, end] = pending
        const title = text(part.slice(part.indexOf('>') + 1).split('</title>')[0]).replace(/\s+T\d+(\s+E\d+)?(\s+·.*)?$/, '')
        ;(out[id] ??= []).push([start, end, title])
        pending = null
      }
    }
  }
  return out
}

export async function guide(wanted, open, now = Date.now()) {
  const keys = new Set(wanted.map(guideKey))
  const own = (id) => { const k = guideKey(id); return keys.has(k) ? k : null }
  const sources = [
    ['https://www.tdtchannels.com/epg/TV.xml.gz', own],
    ['https://raw.githubusercontent.com/davidmuma/EPG_dobleM/master/guiatv.xml.gz', (id) => (extraIds.has(id) ? own(extraIds.get(id)) : null)]
  ]
  const all = {}
  for (const [url, idOf] of sources) {
    try {
      const found = await read(Readable.fromWeb((await open(url)).body), idOf, now, {})
      for (const [id, list] of Object.entries(found)) all[id] ??= list.sort((a, b) => a[0] - b[0])
    } catch (e) {
      console.warn(`Sin la guía de ${new URL(url).host}: ${e.message}`) // sin ella se ve la tele igual
    }
  }
  return all
}
