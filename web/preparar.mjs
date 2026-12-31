#!/usr/bin/env node
/** Deja en CARPETA la versión web lista para publicar: `node preparar.mjs CARPETA`. Hay que repetirlo a diario por la guía. */
import { cpSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { build } from './canales.mjs'
import { guide, guideKey } from './guia.mjs'
import { catalogue } from './ivoox.mjs'

const to = process.argv[2]
if (!to) { console.error('Uso: node preparar.mjs CARPETA'); process.exit(1) }

async function open(url) {
  const res = await fetch(url, { headers: { 'user-agent': 'AliosaTV/1.0' }, signal: AbortSignal.timeout(180_000) })
  if (!res.ok) throw new Error(`HTTP ${res.status}`)
  return res
}
const text = async (url, start) => {
  const body = await (await open(url)).text()
  if (!body.startsWith(start)) throw new Error(`${url} no es lo que se esperaba`)
  return body
}
const spare = (url, start) => text(url, start).catch((e) => { console.warn(`Sin ${url}: ${e.message}`); return '' })

const [list, iptv, tdt, checked] = await Promise.all([
  text('https://iptv-org.github.io/iptv/countries/es.m3u', '#EXTM3U'),
  spare('https://raw.githubusercontent.com/iptv-org/iptv/master/streams/es.m3u', '#EXTM3U'),
  spare('https://www.tdtchannels.com/lists/tv.m3u8', '#EXTM3U'),
  spare('https://raw.githubusercontent.com/abrahampozo9-del/rio-tv/descargas/canales.json', '{')
])
const sections = build(list, iptv, tdt, checked ? JSON.parse(checked) : {})
for (const s of sections) for (const c of s.canales) c.guia = guideKey(c.guia)
const channels = new Map(sections.flatMap((s) => s.canales).map((c) => [c.id, c]))
const [programmes, ivoox] = await Promise.all([
  guide([...channels.values()].map((c) => c.guia), open),
  catalogue(open, 'https://abrahampozo9-del.github.io/rio-tv/ivoox.json', () => JSON.parse(readFileSync(new URL('./ivoox.json', import.meta.url), 'utf8')))
])

mkdirSync(to, { recursive: true })
cpSync(fileURLToPath(new URL('./publico', import.meta.url)), to, { recursive: true })
writeFileSync(join(to, 'tele.json'), JSON.stringify({ hecho: Date.now(), secciones: sections }))
writeFileSync(join(to, 'guia.json'), JSON.stringify(programmes))
writeFileSync(join(to, 'ivoox.json'), JSON.stringify(ivoox)) // también lo leen la tele y el móvil
// El navegador guarda los archivos de cada versión con este nombre
const worker = join(to, 'sw.js')
writeFileSync(worker, readFileSync(worker, 'utf8').replace('VERSION', String(Date.now())))
console.log(`${channels.size} canales (${[...channels.values()].filter((c) => !c.urls.length).length} solo por su web) en ${sections.length} secciones; guía de ${Object.keys(programmes).length}; ${ivoox.podcasts.length} pódcast de iVoox`)
