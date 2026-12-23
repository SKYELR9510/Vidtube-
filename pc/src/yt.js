// Motor de YouTube: búsqueda, canales, info de videos y fuentes de reproducción.
import { Innertube, Platform, UniversalCache } from 'youtubei.js/web';
import { getChallenge, BotGuardClient } from 'bgutils-js/botguard';
import { WebPoMinter } from 'bgutils-js/webpo';
import { decipherAll, signatureTimestamp, remoteConfig } from './ejs.js';
import { isAgeRestricted, markUnplayable } from './store.js';

// Descifrado de firmas: YouTube.js nos pasa el código del reproductor y lo ejecutamos aquí
Platform.shim.eval = async (data, env) => {
  const props = [];
  if (env.n) props.push(`n: exportedVars.nFunction("${env.n}")`);
  if (env.sig) props.push(`sig: exportedVars.sigFunction("${env.sig}")`);
  const code = `${data.output}\nreturn { ${props.join(', ')} }`;
  // En la PC se ejecuta en una ventana aislada sin red; en el TV, aquí mismo
  if (typeof window !== 'undefined' && window.vtNative?.evalPlayer) return window.vtNative.evalPlayer(code);
  return new Function(code)();
};

/**
 * Caché de la sesión: usa la base del navegador (IndexedDB) y, si esa base falla
 * (bloqueada, dañada o sin espacio), sigue en memoria en lugar de tumbar el Inicio.
 */
class SafeCache {
  constructor() {
    this.mem = new Map();
    this.cache_dir = '';
    try { this.disk = new UniversalCache(false); } catch (e) { this.disk = null; log('caché en memoria:', e && e.message); }
  }
  async #use(fn, fallback) {
    if (this.disk) {
      try { return await fn(this.disk); } catch (e) { log('caché en memoria:', (e && e.message) || String(e)); this.disk = null; }
    }
    return fallback();
  }
  get(key) { return this.#use((d) => d.get(key), () => this.mem.get(key)); }
  set(key, value) { this.mem.set(key, value); return this.#use((d) => d.set(key, value), () => undefined); }
  remove(key) { this.mem.delete(key); return this.#use((d) => d.remove(key), () => undefined); }
}

let yt = null;
let ready = null;
export const debug = [];
function log(...a) {
  const line = a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))).join(' ');
  debug.push(new Date().toLocaleTimeString() + ' ' + line);
  if (debug.length > 200) debug.shift();
  console.log('[vidtube]', ...a);
}

export function init() {
  if (!ready) {
    ready = (async () => {
      const opts = { lang: 'es', location: 'PE', cache: new SafeCache(), fetch: (input, initArg) => fetch(input, initArg) };
      try {
        yt = await Innertube.create({ ...opts, retrieve_player: true });
      } catch (e) {
        // Si YouTube cambió su reproductor y no se puede leer, igual arrancamos (búsqueda, canales y visionOS funcionan)
        log('sesión sin reproductor web:', (e && e.message) || String(e));
        yt = await Innertube.create({ ...opts, retrieve_player: false });
      }
      log('sesión lista');
      return yt;
    })().catch((e) => { ready = null; throw e; });
  }
  return ready;
}

// ---------- Token de "no soy un bot" (BotGuard), igual que en la app de Android ----------
const potCache = new Map();
const REQUEST_KEY = 'O43z0dpjhgX20SCx4KAo';
const GOOG_KEY = 'AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw';
let minterPromise = null;
async function getMinter() {
  const challenge = await getChallenge({ requestKey: REQUEST_KEY, fetchFunction: (u, o) => fetch(u, o), useYouTubeAPI: true });
  const js = challenge.interpreterJavascript?.privateDoNotAccessOrElseSafeScriptWrappedValue;
  if (js) new Function(js)();
  else if (challenge.interpreterUrl?.privateDoNotAccessOrElseTrustedResourceUrlWrappedValue) {
    const url = challenge.interpreterUrl.privateDoNotAccessOrElseTrustedResourceUrlWrappedValue;
    new Function(await (await fetch(url.startsWith('//') ? 'https:' + url : url)).text())();
  }
  const bg = await BotGuardClient.create({ program: challenge.program, globalName: challenge.globalName, globalObject: window });
  const webPoSignalOutput = [];
  const botguardResponse = await bg.snapshot({ webPoSignalOutput });
  const r = await fetch('https://www.youtube.com/api/jnn/v1/GenerateIT', {
    method: 'POST',
    headers: { 'content-type': 'application/json+protobuf', 'x-goog-api-key': GOOG_KEY, 'x-user-agent': 'grpc-web-javascript/0.1' },
    body: JSON.stringify([REQUEST_KEY, botguardResponse]),
  });
  const it = await r.json().catch(() => null);
  if (!it?.[0]) {
    // Sin token de integridad: usamos el token de respaldo que entrega YouTube
    if (it?.[3]) { log('uso token de respaldo'); return { mintAsWebsafeString: async () => it[3] }; }
    throw new Error('sin token de integridad (' + r.status + ')');
  }
  return WebPoMinter.create({ integrityToken: it[0], estimatedTtlSecs: it[1], mintRefreshThreshold: it[2], websafeFallbackToken: it[3] }, webPoSignalOutput);
}
async function mintPot(identifier) {
  if (potCache.has(identifier)) return potCache.get(identifier);
  // En la app instalada el token se genera en una ventana oculta de youtube.com (más confiable)
  if (window.vtNative?.mintPot) {
    try {
      const pot = await window.vtNative.mintPot(identifier);
      if (pot) { potCache.set(identifier, pot); log('token anti-bot listo (youtube.com)'); return pot; }
    } catch (e) { log('token (youtube.com) falló', String(e.message || e).slice(0, 160)); }
    // Por seguridad, en la PC no se ejecuta código descargado dentro de la ventana principal
    return null;
  }
  if (!minterPromise) minterPromise = getMinter().catch((e) => { minterPromise = null; throw e; });
  const minter = await minterPromise;
  const pot = await minter.mintAsWebsafeString(identifier);
  if (pot) { potCache.set(identifier, pot); log('token anti-bot listo'); }
  return pot;
}

// ---------- Utilidades para leer los datos ----------
export const txt = (x) => (x == null ? '' : typeof x === 'string' ? x : (x.text ?? (typeof x.toString === 'function' ? x.toString() : '')) || '');
const bestImg = (arr) => {
  if (!arr) return '';
  const list = Array.isArray(arr) ? arr : arr.image || arr.thumbnails || [];
  if (!list.length) return '';
  const sorted = [...list].sort((a, b) => (b.width || 0) - (a.width || 0));
  const pick = sorted.find((i) => (i.width || 0) <= 720) || sorted[0];
  let u = pick.url || '';
  if (u.startsWith('//')) u = 'https:' + u;
  return u;
};
const findChannelId = (node) => {
  const m = JSON.stringify(node).match(/"(?:browse_id|browseId)":"(UC[\w-]{22})"/);
  return m ? m[1] : '';
};
const durToSec = (t) => {
  if (!t) return 0;
  const p = String(t).split(':').map(Number);
  if (p.some(isNaN)) return 0;
  return p.reduce((a, b) => a * 60 + b, 0);
};

/** Convierte cualquier tarjeta de YouTube en un video simple para la interfaz. */
const withViews = (s) => (s && /^[\d.,\s]+\s?(K|M|B|mil|M de)?$/i.test(s.trim()) ? s.trim() + ' vistas' : s);

export function norm(n) {
  if (!n) return null;
  const t = n.type;
  try {
    if (t === 'Video' || t === 'GridVideo' || t === 'CompactVideo' || t === 'PlaylistVideo' || t === 'VideoCard') {
      const id = n.video_id || n.id;
      if (!id) return null;
      const durText = n.duration?.text || txt(n.length_text);
      return {
        id,
        title: txt(n.title),
        thumb: bestImg(n.thumbnails) || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
        channel: n.author?.name || txt(n.short_byline_text) || '',
        channelId: n.author?.id || findChannelId(n.author) || '',
        avatar: bestImg(n.author?.thumbnails),
        views: withViews(txt(n.short_view_count) || txt(n.view_count)),
        published: txt(n.published),
        duration: durText,
        seconds: n.duration?.seconds || durToSec(durText),
        live: !!n.is_live || /EN VIVO|LIVE/i.test(JSON.stringify(n.badges || '')),
        short: false,
      };
    }
    if (t === 'LockupView') {
      if (n.content_type && n.content_type !== 'VIDEO') return null;
      const id = n.content_id;
      if (!id || id.length !== 11) return null;
      const meta = n.metadata;
      const rows = meta?.metadata?.metadata_rows || [];
      const parts = rows.map((r) => (r.metadata_parts || []).map((p) => txt(p.text))).filter((r) => r.length);
      const badges = JSON.stringify(n.content_image?.overlays || []);
      const dm = badges.match(/"text":"(\d{1,2}(?::\d{2}){1,2})"/);
      const live = /EN VIVO|LIVE|DIRECTO/i.test(badges);
      const flat = parts.flat();
      return {
        id,
        title: txt(meta?.title),
        thumb: bestImg(n.content_image?.image) || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
        channel: parts[0]?.[0] || '',
        channelId: findChannelId(meta?.image) || findChannelId(rows[0]) || '',
        avatar: bestImg(meta?.image?.avatar?.image || meta?.image?.image),
        views: flat.find((s) => /visualiz|vistas|views/i.test(s)) || '',
        published: flat.find((s) => /hace|ago|emitido/i.test(s)) || '',
        duration: dm ? dm[1] : '',
        seconds: dm ? durToSec(dm[1]) : 0,
        live,
        short: false,
      };
    }
    if (t === 'ShortsLockupView' || t === 'ReelItem') {
      const id = n.on_tap_endpoint?.payload?.videoId || n.video_id || (n.entity_id || '').replace('shorts-shelf-item-', '');
      if (!id || id.length !== 11) return null;
      return {
        id,
        title: txt(n.overlay_metadata?.primary_text) || txt(n.title) || (n.accessibility_text || '').split(',')[0],
        thumb: bestImg(n.thumbnail_view_model?.image || n.thumbnail) || `https://i.ytimg.com/vi/${id}/oar2.jpg`,
        channel: '',
        channelId: '',
        avatar: '',
        views: txt(n.overlay_metadata?.secondary_text) || txt(n.views),
        published: '',
        duration: '',
        seconds: 0,
        live: false,
        short: true,
      };
    }
  } catch (e) {
    log('norm error', t, e.message);
  }
  return null;
}

function collect(list) {
  const out = [];
  const seen = new Set();
  const walk = (n) => {
    if (!n) return;
    if (Array.isArray(n)) return n.forEach(walk);
    const v = norm(n);
    if (v) { if (!seen.has(v.id)) { seen.add(v.id); out.push(v); } return; }
    if (n.contents) walk(n.contents);
    if (n.items) walk(n.items);
  };
  walk(list);
  return out;
}

// ---------- Búsqueda ----------
export async function search(query, opts = {}) {
  await init();
  const s = await yt.search(query, { type: opts.type || 'video', upload_date: opts.uploadDate, sort_by: opts.sortBy, duration: opts.duration });
  const page = { videos: collect(s.results || []), channels: [], more: null };
  page.channels = (s.results || []).filter((r) => r.type === 'Channel').map((c) => ({
    id: c.id || c.author?.id,
    name: c.author?.name || txt(c.title),
    avatar: bestImg(c.author?.thumbnails),
    subs: txt(c.video_count) || txt(c.subscriber_count),
  }));
  if (s.has_continuation) {
    page.more = async () => {
      const n = await s.getContinuation();
      return wrapContinuation(n);
    };
  }
  return page;
}
function wrapContinuation(s) {
  return {
    videos: collect(s.results || s.videos || []),
    channels: [],
    more: s.has_continuation ? async () => wrapContinuation(await s.getContinuation()) : null,
  };
}

// ---------- Categorías generales (iguales para todos, no dependen de lo que ves) ----------
export const CATEGORIES = {
  peliculas: { label: 'Películas', q: 'película completa en español latino', duration: 'long', minSec: 3600, noTrailers: true },
  series: { label: 'Series', q: 'serie completa capítulo 1 español latino', duration: 'long', minSec: 1200, noTrailers: true },
  musica: { label: 'Música', q: 'música 2026', upload: 'week' },
  conciertos: { label: 'Conciertos', q: 'concierto completo en vivo', duration: 'long', minSec: 1800 },
  deportes: { label: 'Deportes', q: 'resumen deportes hoy', upload: 'week' },
  noticias: { label: 'Noticias', q: 'noticias de hoy', upload: 'today' },
  videojuegos: { label: 'Videojuegos', q: 'videojuegos', upload: 'week' },
  infantil: { label: 'Infantil', q: 'canciones infantiles' },
  tecnologia: { label: 'Tecnología', q: 'tecnología novedades', upload: 'month' },
  envivo: { label: 'En vivo', q: 'en vivo ahora', live: true },
  podcasts: { label: 'Podcasts', q: 'podcast', upload: 'week' },
};
const TRAILER = /tr[aá]iler|teaser|avance oficial|reacci[oó]n|\breact|resumen de la pel|explicad/i;
/** Videos de una categoría general: películas y series completas (sin tráileres), deportes y noticias actuales… */
export async function category(id) {
  const c = CATEGORIES[id];
  if (!c) return search(id);
  const keep = (v) => !v.short && (c.live ? true : !v.live) && (!c.minSec || (v.seconds || 0) >= c.minSec) && !(c.noTrailers && TRAILER.test(v.title || ''));
  const filt = (p) => ({ videos: p.videos.filter(keep), more: p.more ? async () => filt(await p.more()) : null });
  const run = async (upload) => {
    let first;
    try { first = await search(c.q, { uploadDate: upload, duration: c.duration }); }
    catch (e) { first = await search(c.q, { uploadDate: upload }); }
    let page = filt(first);
    let videos = page.videos;
    let more = page.more;
    for (let i = 0; videos.length < 12 && more && i < 3; i++) { const n = await more(); videos = videos.concat(n.videos); more = n.more; }
    const seen = new Set();
    return { videos: videos.filter((v) => !seen.has(v.id) && seen.add(v.id)), more };
  };
  const r = await run(c.upload);
  // Si en ese rango de fechas hay muy poco, se amplía
  if (r.videos.length < 6 && c.upload) { const r2 = await run(c.upload === 'today' ? 'week' : 'month'); if (r2.videos.length > r.videos.length) return r2; }
  return r;
}

/** opts: { type: 'video'|'channel'|'shorts', duration: 'short'|'medium'|'long', date: 'today'|'week'|'month'|'year' } */
export async function searchAll(query, opts = {}) {
  await init();
  const f = {};
  if (opts.type) f.type = opts.type;
  if (opts.duration) f.duration = opts.duration;
  if (opts.date) f.upload_date = opts.date;
  const s = await yt.search(query, f);
  const results = s.results || [];
  const channels = results.filter((r) => r.type === 'Channel').map((c) => ({
    id: c.id || c.author?.id,
    name: c.author?.name || txt(c.title),
    avatar: bestImg(c.author?.thumbnails),
    subs: txt(c.subscriber_count) || txt(c.video_count),
  }));
  return {
    videos: collect(results),
    channels,
    more: s.has_continuation ? async () => wrapContinuation(await s.getContinuation()) : null,
  };
}

/** opts: { uploadDate: 'today'|'week'|'month', sortBy: 'view_count'|'upload_date' } */
export async function shorts(query, opts = {}) {
  await init();
  const f = { type: 'shorts' };
  if (opts.uploadDate) f.upload_date = opts.uploadDate;
  if (opts.sortBy) f.sort_by = opts.sortBy;
  const s = await yt.search(query, f);
  return collect(s.results || []).map((v) => ({ ...v, short: true }));
}

export async function suggestions(q) {
  await init();
  try { return (await yt.getSearchSuggestions(q)).slice(0, 8); } catch { return []; }
}

// ---------- Caché y peticiones compartidas ----------
/**
 * Guarda el resultado unos minutos y, si se pide lo mismo mientras se está cargando,
 * espera esa misma carga en vez de repetir la petición a YouTube.
 */
function memo(max, ttl) {
  const done = new Map();
  const pending = new Map();
  return (key, load) => {
    const hit = done.get(key);
    if (hit && Date.now() - hit.at < ttl) return Promise.resolve(hit.value);
    if (pending.has(key)) return pending.get(key);
    const p = load().then((value) => {
      done.delete(key);
      done.set(key, { at: Date.now(), value });
      while (done.size > max) done.delete(done.keys().next().value);
      return value;
    }).finally(() => pending.delete(key));
    pending.set(key, p);
    return p;
  };
}
/** Si algo tarda más de [ms], se sigue sin ello (devuelve [fallback]). */
export function withTimeout(promise, ms, fallback) {
  let t;
  return Promise.race([promise, new Promise((res) => { t = setTimeout(() => res(fallback), ms); })]).finally(() => clearTimeout(t));
}

// ---------- Canal ----------
/** El canal, sus últimos videos y sus Shorts comparten una sola consulta (10 min). */
const channelMemo = memo(40, 10 * 60_000);
const getChannel = (id) => channelMemo(id, () => yt.getChannel(id));
const latestMemo = memo(60, 10 * 60_000);

export async function channel(id) {
  await init();
  const ch = await getChannel(id);
  const md = ch.metadata || {};
  const header = JSON.stringify(ch.header || {});
  const subsMatch = header.match(/"text":"([^"]*suscriptor[^"]*)"/i) || header.match(/"text":"([^"]*subscriber[^"]*)"/i);
  const bannerMatch = header.match(/"banner":\{[^]*?"url":"([^"]+)"/);
  let videos = [];
  let more = null;
  try {
    const v = await ch.getVideos();
    videos = collect(v.videos || v.current_tab?.content?.contents || []);
    if (v.has_continuation) {
      const next = async (src) => {
        const n = await src.getContinuation();
        return { videos: collect(n.videos || []), more: n.has_continuation ? () => next(n) : null };
      };
      more = () => next(v);
    }
  } catch (e) { log('canal sin videos', e.message); }
  return {
    id,
    name: md.title || '',
    avatar: bestImg(md.avatar),
    banner: bannerMatch ? bannerMatch[1] : '',
    description: md.description || '',
    subs: subsMatch ? subsMatch[1] : '',
    videos,
    more,
    getShorts: async () => {
      try { const s = await ch.getShorts(); return collect(s.videos || []).map((x) => ({ ...x, short: true, channel: md.title, channelId: id })); }
      catch { return []; }
    },
  };
}

export async function channelLatest(id, max = 6) {
  try {
    const all = await latestMemo(id, async () => {
      const ch = await getChannel(id);
      const v = await ch.getVideos();
      return { ch, list: collect(v.videos || []) };
    });
    const ch = all.ch;
    return all.list.slice(0, max).map((x) => ({
      ...x,
      channel: x.channel || ch.metadata?.title || '',
      channelId: id,
      avatar: x.avatar || bestImg(ch.metadata?.avatar),
    }));
  } catch { return []; }
}

// ---------- Video ----------
/** Ficha de videos ya consultados (20 min): volver a un video o abrir uno preparado es inmediato. */
const detailsMemo = memo(12, 20 * 60_000);
export const details = (id) => detailsMemo(id, () => loadDetails(id));
/** Prepara la ficha de un video sin esperar el resultado (al pasar el mouse por encima). */
export const warm = (id) => {
  details(id).catch(() => {});
  // Deja corriendo el pedido como Smart TV: si haces clic, la espera de YouTube ya pasó
  init().then(() => tvsFetch(id)).catch(() => {});
};

async function loadDetails(id) {
  await init();
  const info = await yt.getInfo(id).catch(async (e) => {
    log('getInfo WEB falló, uso next', e.message);
    return yt.getInfo(id, { client: 'MWEB' });
  });
  const b = info.basic_info || {};
  const owner = info.secondary_info?.owner;
  const related = collect(info.watch_next_feed || []);
  const desc = info.secondary_info?.description;
  return {
    id,
    info,
    title: b.title || txt(info.primary_info?.title),
    channel: owner?.author?.name || b.author || '',
    channelId: owner?.author?.id || b.channel_id || '',
    avatar: bestImg(owner?.author?.thumbnails),
    subs: /^n\/?a$/i.test(txt(owner?.subscriber_count).trim()) ? '' : txt(owner?.subscriber_count),
    views: txt(info.primary_info?.view_count?.view_count) || txt(info.primary_info?.view_count?.short_view_count),
    published: txt(info.primary_info?.relative_date) || txt(info.primary_info?.published),
    date: txt(info.primary_info?.published),
    likes: b.like_count ?? -1,
    description: txt(desc) || b.short_description || '',
    seconds: b.duration || 0,
    live: !!b.is_live,
    related,
    year: (b.publish_date || '').slice(0, 4) || (txt(info.primary_info?.published).match(/(19|20)\d{2}/) || [''])[0],
  };
}

export async function comments(id) {
  await init();
  try {
    const c = await yt.getComments(id);
    const list = (c.contents || []).map((t) => t.comment).filter(Boolean).map((x) => ({
      author: x.author?.name || '',
      avatar: bestImg(x.author?.thumbnails),
      text: txt(x.content),
      date: txt(x.published_time) || txt(x.published),
      likes: txt(x.like_count) || '',
    }));
    return { list, count: txt(c.header?.count) || '' };
  } catch (e) {
    return { list: [], count: '', error: e.message };
  }
}

// ---------- Reproducción ----------

// ---------- Cliente visionOS (el mismo que usa la app de Android con NewPipe) ----------
const VOS = { name: 'VISIONOS', version: '1.04', model: 'RealityDevice17,1', os: '26.6.0.23O770' };
const rnd = (n) => { const a = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'; let o = ''; const b = crypto.getRandomValues(new Uint8Array(n)); for (const x of b) o += a[x & 63]; return o; };
async function visionOsStreaming(id) {
  const body = {
    context: {
      client: {
        clientName: VOS.name, clientVersion: VOS.version, clientScreen: 'WATCH', platform: 'MOBILE',
        visitorData: yt.session.context.client.visitorData,
        deviceMake: 'Apple', deviceModel: VOS.model, osName: 'visionOS', osVersion: VOS.os,
        hl: 'es', gl: 'PE', utcOffsetMinutes: 0,
      },
      request: { internalExperimentFlags: [], useSsl: true },
      user: { lockedSafetyMode: false },
    },
    videoId: id, cpn: rnd(16), contentCheckOk: true, racyCheckOk: true,
  };
  const r = await fetch(`https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false&t=${rnd(12)}&id=${id}`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-goog-api-format-version': '2' },
    body: JSON.stringify(body),
  });
  return streamingFrom(await r.json());
}

// ---------- Cliente Smart TV Samsung (el que usa yt-dlp por defecto desde nov-2026) ----------
const TV_UA_DEFAULT = 'Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1';
export const tvUserAgent = () => remoteConfig().tvUserAgent || TV_UA_DEFAULT;

/**
 * Segundos que YouTube bloquea los enlaces de la TV (el lugar del anuncio inicial), calculado
 * como yt-dlp: duración del anuncio previo, o el momento en que se puede saltar.
 */
export function adWaitSeconds(j) {
  let wait = 0;
  const visit = (r) => {
    if (!r) return;
    const skip = Number(r.skipOffsetMilliseconds);
    let secs = Number.isFinite(skip) && skip > 0 ? skip / 1000 : NaN;
    if (!Number.isFinite(secs)) {
      const len = /(?:^|&)length_seconds=(\d+)/.exec(r.playerVars || '');
      if (len) secs = +len[1];
    }
    if (Number.isFinite(secs)) wait = Math.max(wait, secs);
  };
  for (const p of j?.adPlacements || []) {
    const r = p?.adPlacementRenderer;
    if (r?.config?.adPlacementConfig?.kind === 'AD_PLACEMENT_KIND_START') visit(r?.renderer?.instreamVideoAdRenderer);
  }
  const walk = (n) => {
    if (!n || typeof n !== 'object') return;
    if (n.instreamVideoAdRenderer) visit(n.instreamVideoAdRenderer);
    for (const v of Object.values(n)) walk(v);
  };
  for (const s of j?.adSlots || []) {
    if (s?.adSlotRenderer?.adSlotMetadata?.triggerEvent === 'SLOT_TRIGGER_EVENT_BEFORE_CONTENT') walk(s.adSlotRenderer.fulfillmentContent);
  }
  return Math.min(wait, 40);
}

/**
 * Pedidos como Smart TV ya hechos (al pasar el mouse o el control por un video). YouTube cuenta
 * la espera desde que respondió, así que cuando haces clic normalmente ya pasó.
 */
const tvsCache = new Map(); // id → { at, p }
function tvsFetch(id) {
  const c = tvsCache.get(id);
  if (c && Date.now() - c.at < 30 * 60e3) return c.p;
  const p = tvSamsungStreaming(id);
  p.catch(() => tvsCache.delete(id));
  tvsCache.set(id, { at: Date.now(), p });
  if (tvsCache.size > 30) tvsCache.delete(tvsCache.keys().next().value);
  return p;
}

/**
 * YouTube dejó de aceptar los enlaces de este video (vencieron a mitad del video): se olvida el
 * pedido guardado para que el próximo intento traiga enlaces nuevos.
 */
export function forget(id) {
  tvsCache.delete(id);
}

async function tvSamsungStreaming(id) {
  const cfg = remoteConfig();
  const version = cfg.tvClientVersion || '5.20260707';
  const ua = tvUserAgent();
  const sts = await signatureTimestamp(await playerId()).catch(() => null);
  const body = {
    context: {
      client: {
        clientName: 'TVHTML5', clientVersion: version, deviceMake: 'Samsung', deviceModel: 'UKS9800',
        userAgent: ua, osName: 'Tizen', osVersion: '2.4.0', hl: 'es', gl: 'PE',
        visitorData: yt.session.context.client.visitorData,
      },
      user: { lockedSafetyMode: false },
    },
    videoId: id, cpn: rnd(16), contentCheckOk: true, racyCheckOk: true,
    playbackContext: { contentPlaybackContext: { html5Preference: 'HTML5_PREF_WANTS', ...(sts ? { signatureTimestamp: sts } : {}) } },
  };
  const t0 = Date.now();
  const r = await fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false', {
    method: 'POST',
    headers: {
      'content-type': 'application/json', 'x-youtube-client-name': '7', 'x-youtube-client-version': version,
      'x-goog-visitor-id': yt.session.context.client.visitorData || '', 'x-vt-ua': ua,
    },
    body: JSON.stringify(body),
  });
  const j = await r.json();
  const sd = streamingFrom(j);
  sd.readyAt = t0 + adWaitSeconds(j) * 1000 + 300;
  return sd;
}

/** Convierte la respuesta del reproductor de YouTube al formato que usa buildDash. */
function streamingFrom(j) {
  const st = j?.playabilityStatus?.status;
  if (st && st !== 'OK') throw new Error(j.playabilityStatus.reason || st);
  const sd = j?.streamingData;
  if (!sd) throw new Error('sin datos de video');
  const player = yt.session.player;
  const conv = (f) => ({
    itag: f.itag, mime_type: f.mimeType, bitrate: f.bitrate, width: f.width, height: f.height, fps: f.fps,
    audio_sample_rate: Number(f.audioSampleRate) || undefined,
    init_range: f.initRange && { start: +f.initRange.start, end: +f.initRange.end },
    index_range: f.indexRange && { start: +f.indexRange.start, end: +f.indexRange.end },
    has_video: /^video/.test(f.mimeType || ''), has_audio: /^audio/.test(f.mimeType || ''),
    is_drc: !!f.isDrc, approx_duration_ms: f.approxDurationMs,
    audio_track: f.audioTrack ? { id: f.audioTrack.id, audio_is_default: !!f.audioTrack.audioIsDefault } : undefined,
    url: f.url,
    signature_cipher: f.signatureCipher,
    cipher: f.cipher,
    decipher: async () => (player ? player.decipher(f.url, f.signatureCipher, f.cipher) : f.url),
  });
  return {
    adaptive_formats: (sd.adaptiveFormats || []).map(conv),
    formats: (sd.formats || []).map(conv),
    hls_manifest_url: sd.hlsManifestUrl,
    dash_manifest_url: sd.dashManifestUrl,
    seconds: Number(j?.videoDetails?.lengthSeconds) || 0,
    live: !!j?.videoDetails?.isLive,
    captions: (j?.captions?.playerCaptionsTracklistRenderer?.captionTracks || []).map((c) => ({
      url: c.baseUrl + '&fmt=vtt', lang: c.languageCode, name: txt(c.name?.runs?.[0]?.text || c.name?.simpleText), auto: c.kind === 'asr',
    })),
  };
}

const xmlEsc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

let playerIdCache = null;
/** Id del reproductor de YouTube (aunque youtubei.js no lo haya podido cargar). */
async function playerId() {
  if (yt.session.player?.player_id) return yt.session.player.player_id;
  if (playerIdCache) return playerIdCache;
  const r = await fetch('https://www.youtube.com/iframe_api');
  const m = /player\\?\/([0-9a-zA-Z_-]+)\\?\//.exec(await r.text());
  if (!m) throw new Error('sin id del reproductor');
  playerIdCache = m[1];
  return playerIdCache;
}

/**
 * Direcciones listas para reproducir: primero con el solucionador de yt-dlp (entiende el
 * reproductor nuevo de YouTube); si falla, con el de youtubei.js.
 */
async function decipherFormats(list) {
  try {
    const id = await playerId();
    const t = Date.now();
    const urls = await decipherAll(id, list.map((f) => ({ url: f.url, cipher: f.signature_cipher || f.cipher })));
    log('descifrado con yt-dlp (reproductor ' + id + ', ' + (Date.now() - t) + ' ms)');
    return new Map(list.map((f, i) => [f, urls[i]]));
  } catch (e) {
    log('solucionador yt-dlp falló, uso youtubei.js:', e.message);
    return new Map();
  }
}

async function buildDash(sd, seconds, pot) {
  const player = yt.session.player;
  // Desde que YouTube usa SABR, algunos clientes mandan formatos SIN enlace: esos no sirven
  const fmts = (sd.adaptive_formats || []).filter((f) => f.init_range && f.index_range && f.mime_type && (f.url || f.signature_cipher || f.cipher));
  const video = fmts.filter((f) => f.has_video && /avc1|vp9|vp09/.test(f.mime_type) && !/av01/.test(f.mime_type));
  let audio = fmts.filter((f) => f.has_audio && !f.has_video && !f.is_drc);
  const def = audio.filter((f) => !f.audio_track || f.audio_track.audio_is_default);
  if (def.length) audio = def;
  if (!video.length || !audio.length) return null;
  const ready = await decipherFormats([...video, ...audio]);
  let nChecked = false;
  const url = async (f) => {
    let u = ready.get(f) || await f.decipher(player);
    if (!nChecked) {
      nChecked = true;
      // Revisión: el parámetro "n" debe cambiar al descifrar; si no cambia, YouTube corta el video
      try {
        const raw = f.url || new URLSearchParams(f.signature_cipher || f.cipher || '').get('url') || '';
        const before = raw ? new URL(raw).searchParams.get('n') : null;
        const after = new URL(u).searchParams.get('n');
        log('n descifrado:', before && after && before !== after ? 'sí' : `NO (${before} → ${after})`);
      } catch (e) { log('n revisión falló', e.message); }
    }
    if (pot) u += (u.includes('?') ? '&' : '?') + 'pot=' + encodeURIComponent(pot);
    return u;
  };
  const rep = async (f) => {
    const [mime, codecs] = f.mime_type.split(';').map((s) => s.trim());
    const c = (codecs || '').replace(/codecs=|"/g, '');
    const attrs = f.has_video
      ? `width="${f.width}" height="${f.height}" frameRate="${f.fps || 30}"`
      : `audioSamplingRate="${f.audio_sample_rate || 44100}"`;
    return {
      mime,
      xml: `<Representation id="${f.itag}${f.has_video ? '' : 'a' + (f.audio_track?.id || '')}" codecs="${xmlEsc(c)}" bandwidth="${f.bitrate}" ${attrs}>` +
        `<BaseURL>${xmlEsc(await url(f))}</BaseURL>` +
        `<SegmentBase indexRange="${f.index_range.start}-${f.index_range.end}"><Initialization range="${f.init_range.start}-${f.init_range.end}"/></SegmentBase>` +
        `</Representation>`,
    };
  };
  const group = async (list, type) => {
    const reps = await Promise.all(list.map(rep));
    const byMime = {};
    reps.forEach((r) => (byMime[r.mime] = byMime[r.mime] || []).push(r.xml));
    return Object.entries(byMime).map(([mime, xs]) =>
      `<AdaptationSet mimeType="${mime}" contentType="${type}" subsegmentAlignment="true">${xs.join('')}</AdaptationSet>`).join('');
  };
  const dur = seconds || Math.round((Number(fmts[0].approx_duration_ms) || 0) / 1000) || 1;
  const mpd = `<?xml version="1.0" encoding="UTF-8"?>` +
    `<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" minBufferTime="PT1.5S" mediaPresentationDuration="PT${dur}S" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011">` +
    `<Period>${await group(video, 'video')}${await group(audio, 'audio')}</Period></MPD>`;
  return 'data:application/dash+xml;base64,' + btoa(unescape(encodeURIComponent(mpd)));
}

/**
 * Busca una forma de reproducir el video probando varios "clientes" de YouTube
 * (como hace la app de Android). Devuelve la fuente para el reproductor.
 */
let preferred = Math.min(5, Number(localStorage.getItem('vt_client8') || 0) || 0);
/** El cliente que reprodujo bien queda primero para los siguientes videos. */
export function rememberClient(index) {
  if (index == null || index === preferred) return;
  preferred = index;
  try { localStorage.setItem('vt_client8', String(index)); } catch {}
  log('cliente preferido ahora', index);
}

/** maxTries: cuántos clientes probar como máximo (la revisión de audio solo prueba 2). */
export async function playable(id, seconds, attempt = 0, maxTries = 6) {
  await init();
  // ANDROID_VR e iOS se cortan a los pocos segundos en conexiones normales: solo clientes web
  // MWEB con el token ligado al video o a la sesión (YouTube cambia cuál pide); luego TV y WEB
  // Como yt-dlp (dic-2026): Smart TV Samsung y visionOS primero
  const base = ['TVS:none', 'VISIONOS:none', 'MWEB:video', 'MWEB:sesion', 'TV:video', 'WEB:video'];
  const order = [base[preferred], ...base.filter((_, i) => i !== preferred)];
  // El pedido como Smart TV arranca ya, en paralelo: si otro cliente falla, su espera ya corrió
  if (!attempt) tvsFetch(id).catch(() => {});
  const errors = [];
  for (const entry of order.slice(attempt, attempt + maxTries)) {
    const [client, binding] = entry.split(':');
    if (client === 'VISIONOS' || client === 'TVS') {
      try {
        const sd = client === 'TVS' ? await tvsFetch(id) : await visionOsStreaming(id);
        const left = (sd.readyAt || 0) - Date.now();
        if (left > 0) { log(`TV: YouTube pide esperar ${Math.ceil(left / 1000)} s más`); await new Promise((res) => setTimeout(res, left)); }
        if (sd.live && (sd.hls_manifest_url || sd.dash_manifest_url)) {
          log('reproduciendo con', entry, '(en vivo)');
          return { src: sd.hls_manifest_url || sd.dash_manifest_url, live: true, captions: sd.captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry };
        }
        const dash = await buildDash(sd, seconds || sd.seconds, null);
        if (dash) { log('reproduciendo con', entry); return { src: dash, captions: sd.captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry }; }
        errors.push(client + ': sin formatos');
      } catch (e) {
        errors.push(client + ': ' + e.message);
        log('cliente ' + client + ' falló:', e.message);
      }
      continue;
    }
    try {
      // Token del reproductor (ligado al video) y token de descarga (ligado a la sesión)
      let pot = null;
      let gvsPot = null;
      if (client !== 'ANDROID_VR' && client !== 'IOS') {
        try { pot = await mintPot(id); } catch (e) { log('token falló', e.message); }
        const visitor = yt.session.context.client.visitorData;
        if (binding === 'sesion') { try { gvsPot = visitor ? await mintPot(visitor) : pot; } catch (e) { gvsPot = pot; } }
        else gvsPot = pot;
      }
      const b = await yt.getBasicInfo(id, pot ? { client, po_token: pot } : { client });
      const st = b.playability_status?.status;
      if (st && st !== 'OK') { errors.push(`${client}: ${b.playability_status?.reason || st}`); log('cliente', client, 'no disponible:', b.playability_status?.reason || st); continue; }
      const sd = b.streaming_data;
      if (!sd) { errors.push(`${client}: sin datos`); continue; }
      const captions = (b.captions?.caption_tracks || []).map((c) => ({
        url: c.base_url + '&fmt=vtt',
        lang: c.language_code,
        name: txt(c.name),
        auto: c.kind === 'asr',
      }));
      if (b.basic_info?.is_live || (!sd.adaptive_formats?.length && (sd.hls_manifest_url || sd.dash_manifest_url))) {
        const live = sd.hls_manifest_url || sd.dash_manifest_url;
        if (live) { log('reproduciendo con', client, '(en vivo)'); return { src: live, live: true, captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry }; }
      }
      const dash = await buildDash(sd, seconds, gvsPot || pot);
      if (dash) { log('reproduciendo con', entry); return { src: dash, captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry }; }
      if (sd.hls_manifest_url) return { src: sd.hls_manifest_url, captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry };
      const muxed = (sd.formats || [])[0];
      if (muxed) return { src: (await decipherFormats([muxed])).get(muxed) || await muxed.decipher(yt.session.player), client, progressive: true, captions, index: base.indexOf(entry), pos: order.indexOf(entry), client: entry };
      errors.push(`${client}: sin formatos`);
    } catch (e) {
      errors.push(`${client}: ${e.message}`);
    }
  }
  log('no se pudo reproducir', errors);
  // Restricción de edad: YouTube solo lo entrega con una cuenta iniciada (Vidtube no inicia sesión).
  // Deja de aparecer en todas las listas.
  if (errors.some((x) => isAgeRestricted(x))) {
    markUnplayable(id);
    const err = new Error('Este video tiene restricción de edad: YouTube solo lo muestra con una cuenta iniciada, y Vidtube no inicia sesión. Ya no aparecerá en tus listas.');
    err.details = errors;
    err.ageRestricted = true;
    throw err;
  }
  const err = new Error('No se pudo reproducir este video.\n' + errors.join('\n'));
  err.details = errors;
  throw err;
}

/**
 * TV abierta: el directo que está transmitiendo ahora el canal oficial de YouTube.
 * Acepta un enlace de video (watch, youtu.be, /live/…) o de canal (/@nombre, /channel/UC…).
 * Devuelve { id, title } o null si no está en vivo.
 */
export async function channelLive(raw) {
  await init();
  const s = String(raw || '').trim();
  if (!s) return null;
  const vid = /(?:[?&]v=|youtu\.be\/|\/live\/|\/shorts\/)([\w-]{11})/.exec(s);
  if (vid) return { id: vid[1], title: '' };
  let browseId = (/\/channel\/(UC[\w-]{22})/.exec(s) || [])[1] || null;
  if (!browseId) {
    const url = /^https?:/i.test(s) ? s : 'https://www.youtube.com/' + (s.startsWith('@') ? s : '@' + s);
    const ep = await yt.resolveURL(url);
    browseId = ep?.payload?.browseId || null;
  }
  if (!browseId) return null;
  const ch = await getChannel(browseId);
  const ls = await ch.getLiveStreams();
  const walk = (n, out) => {
    if (!n) return out;
    if (Array.isArray(n)) { n.forEach((x) => walk(x, out)); return out; }
    if (n.id && /^[\w-]{11}$/.test(n.id) && (n.is_live || /\b(live|en vivo|en directo)\b/i.test(JSON.stringify(n.badges || n.thumbnail_overlays || '')))) out.push(n);
    walk(n.contents, out); walk(n.items, out); walk(n.content, out);
    return out;
  };
  const live = walk(ls.videos || ls.current_tab?.content?.contents || [], [])[0];
  return live ? { id: live.id, title: txt(live.title) } : null;
}
