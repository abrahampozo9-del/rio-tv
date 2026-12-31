import assert from 'node:assert/strict'
import { test } from 'node:test'
import { catalogue, choose, ivooxId } from './ivoox.mjs'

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
  assert.equal(await catalogue(open, 'antes', () => 'guardado', 2), before)
})
