/** Cómo se leen las listas de pódcast. Lo usan la página y `ivoox.mjs`, que se ejecuta fuera de ella. */

const ES = new Set('el los las una con del para por y en es más como su lo al se'.split(' '))
const OTHERS = ["els amb les i per és dels més seva seu hem aquest que's als et són sempre sense quan ja", 'the and of with to you for is your in on we', 'uma com não os e da do em são você']
  .map((t) => new Set(t.split(' ')))
/** Apple no dice el idioma: se nota en las palabras cortas. */
export function spanish(text) {
  const words = text.toLowerCase().replaceAll('’', "'").split(/[^\p{L}'·]+/u), count = (is) => words.filter(is).length
  const es = count((w) => ES.has(w))
  return OTHERS.every((o) => count((w) => o.has(w)) <= es) && count((w) => OTHERS[0].has(w) || /[àèòç]|^[ldsn]'|·/.test(w)) <= es
}

export function parseTop(json) {
  return [json.feed.entry ?? []].flat().map((e) => ({
    id: e.id.attributes['im:id'], title: e['im:name'].label, author: e['im:artist']?.label ?? '', kind: e.category?.attributes.label ?? '',
    image: e['im:image']?.at(-1)?.label.replace(/\/\d+x\d+bb\.\w+$/, '/600x600bb.jpg'), about: e.summary?.label ?? ''
  })).filter((p) => spanish(`${p.title} ${p.about}`) && !/erótic/i.test(p.title)).map(({ about, ...p }) => p)
}

/** Para comparar nombres: sin tildes, mayúsculas ni signos. */
export const plainName = (text) => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim()
