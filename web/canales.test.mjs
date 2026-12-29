import assert from 'node:assert/strict'
import { test } from 'node:test'
import { Readable } from 'node:stream'
import { gzipSync } from 'node:zlib'
import { build } from './canales.mjs'
import { guideKey, read, time } from './guia.mjs'

const line = (id, name, group, url, extra = '') => `#EXTINF:-1 tvg-id="${id}" tvg-logo="" group-title="${group}",${name}\n${extra}${url}\n`
const channels = (sections, title) => sections.find((s) => s.titulo === title)?.canales.map((c) => c.nombre)

test('los de siempre van primero y en su orden, con la página oficial detrás', () => {
  const s = build('#EXTM3U\n' + line('LaSexta.es@SD', 'La Sexta', 'General', 'https://a/6.m3u8') + line('La1.es', 'La 1 (1080p) [Geo-blocked]', 'General', 'https://a/1.m3u8'), '', '')
  assert.equal(s[0].titulo, 'Los de siempre')
  assert.deepEqual(s[0].canales.slice(0, 2).map((c) => c.nombre), ['La 1', 'Antena 3'])
  const sexta = s[0].canales.find((c) => c.id === 'LaSexta.es')
  assert.deepEqual(sexta.urls, ['https://a/6.m3u8'])
  assert.match(sexta.web, /atresplayer/)
})

test('solo entran señales que abre un iPhone', () => {
  const s = build('#EXTM3U\n' + line('A.es', 'Uno', 'Sports', 'http://a/1.m3u8') + line('B.es', 'Dos', 'Sports', 'https://a/2.mpd') + line('C.es', 'Tres', 'Sports', 'https://a/3.m3u8') +
    line('D.es', 'Cuatro bis', 'Sports', 'https://a/4.m3u8', '#EXTVLCOPT:http-referrer=https://x/\n') + line('E.es', 'Cinco', 'Sports', 'https://a/5.m3u8?id=[ID]'), '', '')
  const sports = channels(s, 'Deporte')
  assert.ok(sports.includes('Tres'))
  for (const name of ['Uno', 'Dos', 'Cuatro bis', 'Cinco']) assert.ok(!sports.includes(name), name)
})

test('Andalucía sale de TDTChannels, otras comunidades al final y las que van, antes', () => {
  const s = build('#EXTM3U\n' + line('TV3.es', 'TV3', 'General', 'https://a/3.m3u8') + line('X.es', 'Equis', 'News', 'https://a/x.m3u8'),
    '#EXTM3U\n' + line('X.es', 'Equis', '', 'https://b/x.m3u8'), '#EXTM3U\n' + line('Z.TV', 'Zeta TV', 'Andalucía', 'https://a/z.m3u8'), { bien: ['https://b/x.m3u8'] })
  assert.deepEqual(channels(s, 'Andalucía'), ['Zeta TV'])
  assert.equal(s.at(-1).titulo, 'Otras comunidades')
  assert.deepEqual(s.find((x) => x.titulo === 'Noticias').canales.find((c) => c.nombre === 'Equis').urls, ['https://b/x.m3u8', 'https://a/x.m3u8'])
})

test('la guía se lee aunque venga todo en una línea', async () => {
  assert.equal(time('20261225203000 +0100'), Date.UTC(2026, 11, 25, 19, 30))
  const now = Date.UTC(2026, 11, 25, 19, 40)
  const xml = '<tv><programme start="20261225203000 +0100" stop="20261225210000 +0100" channel="La1.TV"><title lang="es">Uno &amp; dos T3 E4</title></programme><programme start="20261225100000 +0100" stop="20261225110000 +0100" channel="La1.TV"><title>Viejo</title></programme></tv>'
  const found = await read(Readable.from([gzipSync(xml)]), guideKey, now, {})
  assert.deepEqual(found, { la1: [[time('20261225203000 +0100'), time('20261225210000 +0100'), 'Uno & dos']] })
})
