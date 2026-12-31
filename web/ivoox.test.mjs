import assert from 'node:assert/strict'
import { test } from 'node:test'
import { catalogue, choose, fromFeed, ivooxId } from './ivoox.mjs'

test('el número de iVoox sale de su RSS', () => {
  assert.equal(ivooxId('https://feeds.ivoox.com/feed_fg_f11670243_filtro_1.xml'), '11670243')
  assert.equal(ivooxId('https://anchor.fm/s/1/podcast/rss'), undefined)
})

test('por orden de escucha y sin repetidos', () => {
  const p = (id, title, feed = id) => ({ id, title, author: 'Yo', feed })
  const all = choose([{ from: 200, ids: ['a', 'b'] }, { from: 0, ids: ['c'] }, { from: 1000, ids: ['d', 'e'] }],
    [p('a', 'Uno'), p('b', 'Dos'), p('c', 'Tres'), p('d', '¡UNO!'), p('e', 'Relatos eróticos'), p('z', 'Sin lista')])
  assert.deepEqual(all.map((x) => x.id), ['c', 'a', 'b'])
})

test('si Apple no contesta, vale el último publicado', async () => {
  const before = { hecho: 1, podcasts: Array(600).fill({ topics: [1] }) }
  const open = async (url) => { if (url === 'antes') return { json: async () => before }; throw new Error('HTTP 403') }
  assert.deepEqual(await catalogue(open, 'antes', () => 'guardado', 2), before)
})

test('los pedidos salen de su RSS y no entre los primeros', async () => {
  const rss = `<rss><channel><itunes:author>Yo</itunes:author><title><![CDATA[Uno & dos]]></title><itunes:image href="https://x/i.jpg"/>
    <item><title><![CDATA[E1]]></title><enclosure url="http://x/1.mp3?a=1&amp;b=2" type="audio/mpeg"/><description><![CDATA[De todo]]></description>
    <pubDate>Sun, 27 Dec 2026 15:47:48 +0200</pubDate><itunes:duration>02:54:31</itunes:duration><guid>g1</guid></item></channel></rss>`
  const p = fromFeed(1, [1489], rss)
  assert.deepEqual([p.title, p.author, p.image, p.episodes], ['Uno & dos', 'Yo', 'https://x/i.jpg',
    [{ id: 'g1', title: 'E1', url: 'https://x/1.mp3?a=1&b=2', about: 'De todo', date: 1798379268000, seconds: 10471, preview: false }]])
  const before = { hecho: 1, podcasts: Array.from({ length: 600 }, (_, i) => ({ id: String(i), feed: String(i), topics: [1] })) }
  const all = await catalogue(async (url) => ({ json: async () => before, text: async () => rss }), 'antes', null, 2)
  assert.equal(all.podcasts.length, 601)
  assert.equal(all.podcasts[60].title, 'Uno & dos')
})
