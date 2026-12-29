/** Las películas y series del PC. Hace lo mismo que `Jellyfin.kt` en la app de la tele. */
const get = (key) => localStorage.getItem(key) ?? ''
const put = (key, value) => (value ? localStorage.setItem(key, value) : localStorage.removeItem(key))
const TICKS = 10_000_000 // por segundo

export const account = {
  get server() { return get('server') }, get user() { return get('user') },
  get ready() { return !!(get('token') && get('userId')) },
  forget() { put('token'); put('userId') }
}

function deviceId() {
  if (!get('deviceId')) put('deviceId', [...crypto.getRandomValues(new Uint8Array(16))].map((b) => b.toString(16).padStart(2, '0')).join(''))
  return get('deviceId')
}

const auth = (token = get('token')) =>
  `MediaBrowser Client="RIO TV", Device="iPhone", DeviceId="${deviceId()}", Version="1"${token ? `, Token="${token}"` : ''}`

/** Un fallo que se puede enseñar tal cual. */
export class Problem extends Error {
  constructor(message, code = 0) { super(message); this.code = code }
}

async function request(method, path, body, { server = get('server'), token, keepalive = false, timeout = 20_000 } = {}) {
  let res
  try {
    res = await fetch(server + path, {
      method, keepalive, signal: AbortSignal.timeout(timeout), body: body && JSON.stringify(body),
      headers: { Authorization: auth(token), Accept: 'application/json', ...(body && { 'Content-Type': 'application/json' }) }
    })
  } catch {
    throw new Problem('No se llega al PC de casa. Mira que esté encendido y que Tailscale esté activado en este móvil.')
  }
  if (res.status === 401) throw new Problem('Hay que volver a entrar en el servidor, en AJUSTES.', 401)
  if (!res.ok) throw new Problem(`El PC ha contestado con un error (${res.status}).`, res.status)
  const text = await res.text()
  return text ? JSON.parse(text) : null
}

/** Admite la dirección escrita sin «https://» o sin puerto. */
export function normalize(address, secure = location.protocol === 'https:') {
  const s = address.trim().replace(/\/+(web\/?.*)?$/, '')
  if (s.includes('://')) return s
  if (secure) return `https://${s}`
  return s.includes(':') ? `http://${s}` : `http://${s}:8096`
}

export async function login(address, user, pass) {
  const server = normalize(address)
  if (location.protocol === 'https:' && server.startsWith('http://')) {
    throw new Problem('Desde aquí la dirección del PC tiene que empezar por https://')
  }
  let res
  try {
    res = await request('POST', '/Users/AuthenticateByName', { Username: user.trim(), Pw: pass }, { server, token: '' })
  } catch (e) {
    throw e.code === 401 ? new Problem('El usuario o la contraseña no son correctos.', 401) : e
  }
  put('server', server); put('user', user.trim()); put('token', res.AccessToken); put('userId', res.User.Id)
}

const duration = (min) => (min < 60 ? `${min} min` : min % 60 ? `${Math.floor(min / 60)} h ${min % 60} min` : `${min / 60} h`)
const minutes = (ticks) => Math.floor(ticks / TICKS / 60)

function left(position, runtime) {
  const m = minutes(runtime - position)
  if (position <= 0 || runtime <= 0 || m < 0) return null
  return m < 1 ? 'Queda menos de un minuto' : m === 1 ? 'Queda 1 min' : `Quedan ${duration(m)}`
}

function quality(streams = []) {
  const video = streams.find((s) => s.Type === 'Video')
  if (!video) return null
  return [video.Width >= 3000 ? '4K' : video.Width >= 1200 ? 'HD' : null, video.VideoRange === 'HDR' ? 'HDR' : null].filter(Boolean).join(' ') || null
}

export function language(code) {
  if (!code || code === 'und') return null
  try { return new Intl.DisplayNames('es', { type: 'language' }).of(Intl.getCanonicalLocales(code)[0].split('-')[0]).toLowerCase() } catch { return null }
}

function item(o) {
  const own = o.ImageTags ?? {}, data = o.UserData ?? {}
  const image = (id, kind, tag) => (id && tag ? `/Items/${id}/Images/${kind}?tag=${tag}` : null)
  const position = data.PlaybackPositionTicks ?? 0, runtime = o.RunTimeTicks ?? 0
  const name = (o.Name ?? 'Sin título').split('[')[0].trim() || o.Name
  return {
    id: o.Id, type: o.Type, name, title: o.SeriesName ?? name, series: o.SeriesName, seriesId: o.SeriesId, year: o.ProductionYear, overview: o.Overview,
    index: o.IndexNumber, season: o.ParentIndexNumber, position, played: !!data.Played, added: o.DateCreated ?? '',
    percent: Math.min(100, Math.trunc(data.PlayedPercentage ?? (runtime ? (position * 100) / runtime : 0))),
    left: left(position, runtime), length: minutes(runtime) > 0 ? duration(minutes(runtime)) : null,
    genres: o.Genres ?? [], rating: o.OfficialRating, score: o.CommunityRating, quality: quality(o.MediaStreams),
    audios: (o.MediaStreams ?? []).filter((s) => s.Type === 'Audio').map((s) => ({ index: s.Index, language: language(s.Language), title: s.DisplayTitle, main: s.IsDefault })),
    subtitles: [...new Set((o.MediaStreams ?? []).filter((s) => s.Type === 'Subtitle' && s.IsTextSubtitleStream).map((s) => language(s.Language)).filter(Boolean))],
    trailers: (o.RemoteTrailers ?? []).map((t) => t.Url),
    poster: image(o.SeriesId, 'Primary', o.SeriesPrimaryImageTag) ?? image(o.Id, 'Primary', own.Primary),
    backdrop: image(o.Id, 'Backdrop', o.BackdropImageTags?.[0]) ?? image(o.ParentBackdropItemId, 'Backdrop', o.ParentBackdropImageTags?.[0]),
    still: o.Type === 'Episode' ? image(o.Id, 'Primary', own.Primary) : null
  }
}

export const picture = (path, size) => (path ? `${get('server')}${path}&${size}` : null)
export const poster = (i) => picture(i.poster, 'maxHeight=450')
export const wide = (i) => picture(i.still ?? i.backdrop ?? i.poster, 'maxWidth=640&quality=85')
export const backdrop = (i) => picture(i.backdrop, 'maxWidth=1280&quality=85')

const FIELDS = 'Overview,Genres,DateCreated'
const list = async (path) => (await request('GET', path)).Items.map(item)
const mine = () => `/Users/${get('userId')}/Items`

export const resume = () => list(`${mine()}/Resume?Limit=30&Fields=${FIELDS}&MediaTypes=Video`)
export const all = (type) => list(`${mine()}?IncludeItemTypes=${type}&Recursive=true&Fields=${FIELDS}&SortBy=SortName&SortOrder=Ascending`)
export const latest = async () => (await list(`${mine()}?IncludeItemTypes=Movie,Series&Recursive=true&ImageTypes=Backdrop&SortBy=DateCreated&SortOrder=Descending&Limit=1`))[0]
export const one = async (id) => item(await request('GET', `${mine()}/${encodeURIComponent(id)}`))
export const episodes = (id) => list(`/Shows/${encodeURIComponent(id)}/Episodes?userId=${get('userId')}&Fields=Overview`)

/** La pista con la que empieza: en el idioma del móvil si la hay, como en la tele; si no, la principal. */
export function firstAudio(audios, mine = navigator.language) {
  const spoken = language(mine.split('-')[0])
  return audios.find((a) => a.main && a.language === spoken) ?? audios.find((a) => a.language === spoken) ?? audios.find((a) => a.main) ?? audios[0]
}

let measured = null
/** A cuántos bits por segundo llega lo del PC. Se mide cada diez minutos: en casa va de sobra y con datos no. */
function speed() {
  if (!measured || Date.now() - measured.at > 600_000) measured = { at: Date.now(), value: measure() }
  return measured.value
}
async function measure() {
  try {
    const res = await fetch(`${get('server')}/Playback/BitrateTest?Size=3000000`, { headers: { Authorization: auth() }, signal: AbortSignal.timeout(5000), cache: 'no-store' })
    const reader = res.body.getReader()
    let bytes = 0, warm = 0, began = performance.now()
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      bytes += value.length
      // Al principio la conexión aún está cogiendo velocidad: eso no cuenta
      if (!warm && bytes > 750_000) { warm = bytes; began = performance.now() }
      if (performance.now() - began > 3000) { reader.cancel(); break }
    }
    return ((bytes - warm) * 8000) / Math.max(1, performance.now() - began)
  } catch {
    return 0
  }
}

/** Con margen para que no vaya a tirones. Sin medida, lo mismo que la app del móvil Android fuera de casa: 8 Mbps. */
export const bitrate = (bps) => (bps ? Math.round(Math.min(120e6, Math.max(1.5e6, bps * 0.6))) : 8e6)

const only = (property, condition, value) => ({ Property: property, Condition: condition, Value: value, IsRequired: false })

/** Lo que abre un iPhone, siempre por trozos (HLS): así salen los subtítulos en el propio reproductor de Apple. */
function profile(max, convert) {
  return {
    MaxStreamingBitrate: max, DirectPlayProfiles: [],
    TranscodingProfiles: [{
      Type: 'Video', Protocol: 'hls', Container: 'mp4', Context: 'Streaming', VideoCodec: convert ? 'h264' : 'hevc,h264', AudioCodec: convert ? 'aac' : 'aac,ac3,eac3',
      MaxAudioChannels: '6', MinSegments: 2, BreakOnNonKeyFrames: true, EnableSubtitlesInManifest: true
    }],
    CodecProfiles: [
      { Type: 'Video', Codec: 'hevc', Conditions: [only('VideoLevel', 'LessThanEqual', '183'), only('VideoRangeType', 'EqualsAny', 'SDR|HDR10|HDR10Plus|HLG|DOVI|DOVIWithHDR10|DOVIWithHLG|DOVIWithSDR|DOVIWithHDR10Plus')] },
      { Type: 'Video', Codec: 'h264', Conditions: [only('VideoLevel', 'LessThanEqual', '52'), only('VideoBitDepth', 'LessThanEqual', '8'), only('VideoProfile', 'EqualsAny', 'high|main|baseline|constrained baseline')] }
    ],
    SubtitleProfiles: [{ Format: 'vtt', Method: 'Hls' }]
  }
}

/** De dónde se pide una película. `convert`: que el PC la convierta entera, si tal cual no se ha podido abrir. */
export async function playback(i, { audio, convert = false } = {}) {
  const max = bitrate(await speed())
  const res = await request('POST', `/Items/${i.id}/PlaybackInfo`, {
    UserId: get('userId'), MediaSourceId: i.id, DeviceProfile: profile(max, convert), MaxStreamingBitrate: max, IsPlayback: true, AutoOpenLiveStream: true,
    EnableDirectPlay: false, EnableDirectStream: false, AllowVideoStreamCopy: !convert, AllowAudioStreamCopy: !convert,
    SubtitleStreamIndex: -1, ...(audio != null && { AudioStreamIndex: audio })
  })
  const path = res.MediaSources?.[0]?.TranscodingUrl
  if (!path) throw new Problem('El PC no puede preparar esta película.')
  // Sin ninguno elegido, Jellyfin da por hecho que irían pegados a la imagen; así van aparte y se pueden poner y quitar
  return { url: get('server') + path.replace(/SubtitleMethod=\w+/, 'SubtitleMethod=Hls'), session: res.PlaySessionId }
}

/** Cuenta al PC por dónde se va. Si falla, no se molesta a quien está viendo. */
export function report(event, i, session, seconds, paused = false) {
  const path = { start: '/Sessions/Playing', progress: '/Sessions/Playing/Progress', stop: '/Sessions/Playing/Stopped' }[event]
  const done = request('POST', path, {
    ItemId: i.id, MediaSourceId: i.id, PlaySessionId: session, PositionTicks: Math.round(seconds * TICKS), IsPaused: paused, CanSeek: true, PlayMethod: 'Transcode'
  }, { keepalive: event === 'stop' })
  return done.catch(() => {})
}

/** Que el PC deje de convertir lo que ya no se ve. */
export const release = (session) =>
  request('DELETE', `/Videos/ActiveEncodings?deviceId=${deviceId()}&playSessionId=${encodeURIComponent(session)}`, undefined, { keepalive: true }).catch(() => {})
