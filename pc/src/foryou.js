// «Para ti» y las secciones del nuevo Inicio (lo mismo que HomeFeeds.kt en Android), para PC y TV.
//
// Carrusel «Para ti»: no se acaba y se arma con lo que vas escuchando.
// 1. Primero, lo relacionado a lo último que escuchaste (está guardado: sale al instante).
// 2. Luego lo nuevo de tus temas y de tus suscripciones.
// 3. Al acercarte al final se piden más: búsquedas de los canales y temas que más escuchas, y
//    cuando se agotan, tendencias y temas generales para descubrir (sin fin).
// Cada vez que escuchas algo nuevo, lo relacionado entra justo después de la tarjeta que estás
// viendo. Los mixes largos esperan a que se revise el audio y los que tienen partes calladas por
// derechos de autor no aparecen nunca; tampoco los videos con restricción de edad.
import * as YT from './yt.js';
import * as M from './homemix.js';
import * as Audio from './audiocheck.js';
import { store, listening, onListening, interests, isUnplayable, onHidden } from './store.js';

/** ¿Se puede mostrar en cualquier lista? (sin restricción de edad ni partes calladas) */
export const visible = (v) => !!v && !isUnplayable(v.id) && !Audio.isMuted(v.id);
/** ¿Se puede mostrar en el Inicio o en «A continuación»? (los mixes largos, solo ya revisados) */
export const homeReady = (v) => visible(v) && Audio.ready(v);

const CACHE = 'vt_parati';
/** Temas generales para seguir descubriendo cuando se acaba lo tuyo. */
const DISCOVER = [
  'música nueva 2026', 'videos virales', 'documentales', 'comedia', 'cocina fácil',
  'fútbol mejores jugadas', 'viajes', 'tecnología novedades', 'curiosidades del mundo',
  'conciertos en vivo', 'historia', 'naturaleza',
];
const watchedNow = () => new Set(store.history.map((v) => v.id));

export class ForYouFeed {
  /** onChange(items) se llama cada vez que cambia la lista. */
  constructor(onChange) {
    this.onChange = onChange || (() => {});
    this.items = [];
    /** Tarjeta que está al centro del carrusel (lo nuevo entra justo después). */
    this.position = 0;
    this.loading = false;
    this.loaded = false;
    this.error = null;
    this.sources = [];
    this.waiting = new Map();
    this.discoverRound = 0;
    /** Se cumple cuando «Para ti» terminó de cargar (las secciones esperan para no repetir sus videos). */
    this.ready = new Promise((r) => { this.markReady = r; });
    this.offs = [
      onListening(() => this.#onListen()),
      Audio.onAudio(({ id, muted }) => this.#onAudio(id, muted)),
      onHidden((id) => this.#drop(id)),
    ];
  }

  destroy() { this.offs.forEach((f) => f()); this.dead = true; }

  #set(items) { this.items = items; if (!this.dead) this.onChange(items); }

  async start() {
    if (this.loading) return;
    this.loading = true;
    this.error = null;
    try {
      const watched = watchedNow();
      // Lo guardado de la vez anterior se ve al instante mientras llega lo nuevo
      if (!this.items.length) {
        try {
          const cached = JSON.parse(localStorage.getItem(CACHE) || '[]');
          const ok = cached.filter((p) => p && p.video && M.fitsForYou(p.video, watched) && homeReady(p.video));
          if (ok.length) this.#set(ok);
        } catch {}
      }
      // 1. Lo que acabas de escuchar (sin internet: ya está guardado)
      const heard = M.listeningOrder(listening(), watched, 40);
      // 2. Lo nuevo de tus temas y de tus suscripciones (cada parte con tiempo máximo)
      const subsJob = YT.withTimeout(
        Promise.all(store.subs.slice(0, 8).map((c) => YT.withTimeout(YT.channelLatest(c.id, 4), 6000, []))).then((l) => M.roundRobin(l)),
        7000, [],
      ).then((l) => l.slice(0, 30).map((video) => ({ video, reason: 'De tus suscripciones' })));
      const topicJobs = interests(2).map((q) => YT.withTimeout(
        YT.search(q, { uploadDate: 'month' }).then((p) => p.videos).catch(() => []), 7000, [],
      ).then((l) => l.map((video) => ({ video, reason: `Porque te interesa «${M.short(q, 24)}»` }))));
      const topics = (await Promise.all(topicJobs)).reduce((a, b) => M.interleave(a, b), []);
      const fresh = M.interleave(topics, await subsJob);
      // Lo que escuchas manda: 2 de lo escuchado por cada 1 de temas y suscripciones
      const first = M.interleave(heard, fresh, 2);
      this.#buildSources();
      // Lo que ya pasaste o estás viendo se queda; lo que viene se renueva
      this.#set(this.position > 0 ? this.items.slice(0, this.position + 2) : []);
      this.#add(first);
      if (this.items.length < 8) await this.#pullMore(8);
      this.loaded = true;
      try { localStorage.setItem(CACHE, JSON.stringify(this.items.slice(0, 30))); } catch {}
      if (!this.items.length) this.error = 'No se pudo cargar «Para ti».';
    } catch (e) {
      YT.debug.push('Para ti: ' + ((e && e.message) || e));
      if (!this.items.length) this.error = (e && e.message) || String(e);
    } finally {
      this.loading = false;
      this.markReady();
      if (!this.dead) this.onChange(this.items);
    }
  }

  /** Se acerca el final del carrusel: llegan más videos. */
  async loadMore() {
    if (this.loading || !this.loaded) return;
    this.loading = true;
    try { await this.#pullMore(6); } catch (e) { YT.debug.push('Para ti (más): ' + ((e && e.message) || e)); }
    finally { this.loading = false; if (!this.dead) this.onChange(this.items); }
  }

  /** Pide a las fuentes, por turnos, hasta juntar [minNew] videos nuevos (o probar 4 fuentes). */
  async #pullMore(minNew) {
    let added = 0;
    for (let tries = 0; added < minNew && tries < 4; tries++) {
      if (!this.sources.length) this.#addDiscover();
      const s = this.sources.shift();
      let page = null;
      try {
        const call = !s.started ? s.first : s.next;
        if (call) page = await YT.withTimeout(call(), 10000, null);
      } catch {}
      s.started = true;
      s.next = page && page.more;
      added += this.#add(((page && page.videos) || []).map((video) => ({ video, reason: s.reason })));
      if (page && s.next) this.sources.push(s);
    }
  }

  /** Fuentes según lo que escuchas: los canales que más suenan y tus temas. */
  #buildSources() {
    const channels = [...new Set(store.history.slice(0, 40).filter((v) => !v.short && v.channel).map((v) => v.channel))].slice(0, 4);
    const byChannel = channels.map((ch) => ({ reason: `Porque escuchas a «${M.short(ch, 24)}»`, first: () => YT.search(ch, { uploadDate: 'year' }) }));
    const byTopic = interests(5).map((t) => ({ reason: `Porque te interesa «${M.short(t, 24)}»`, first: () => YT.search(t) }));
    this.sources = M.interleave(byChannel, byTopic);
  }

  /** Sin fin: tendencias y temas generales para descubrir, por rondas. */
  #addDiscover() {
    if (this.discoverRound === 0) this.sources.push({ reason: 'Tendencia', first: () => loadTrending() });
    const start = (this.discoverRound * 3) % DISCOVER.length;
    for (let i = 0; i < 3; i++) {
      const q = DISCOVER[(start + i) % DISCOVER.length];
      this.sources.push({ reason: 'Para descubrir', first: () => YT.search(q) });
    }
    this.discoverRound++;
  }

  /** Agrega al final lo que se puede mostrar; devuelve cuántos entraron. */
  #add(picks) {
    if (!picks.length) return 0;
    const watched = watchedNow();
    const have = new Set([...this.items.map((p) => p.video.id), ...this.waiting.keys()]);
    const show = [];
    const check = [];
    for (const p of picks) {
      if (!p.video || have.has(p.video.id) || !M.fitsForYou(p.video, watched) || !visible(p.video)) continue;
      have.add(p.video.id);
      if (Audio.ready(p.video)) show.push(p);
      else { this.waiting.set(p.video.id, p); check.push(p.video); }
    }
    if (check.length) Audio.enqueue(check, true);
    if (show.length) this.#set([...this.items, ...show]);
    return show.length;
  }

  /** Escuchaste algo nuevo: lo relacionado entra justo después de la tarjeta del centro. */
  #onListen() {
    if (!this.loaded) return;
    const newest = listening()[0];
    if (!newest) return;
    const watched = watchedNow();
    const picks = M.listeningOrder([newest], watched, 10).filter((p) => homeReady(p.video));
    this.#set(M.insertAfter(this.items, this.position, picks));
  }

  #onAudio(id, muted) {
    if (muted) { this.waiting.delete(id); this.#drop(id); return; }
    const p = this.waiting.get(id);
    if (!p) return;
    this.waiting.delete(id);
    if (visible(p.video)) this.#set([...this.items, p]);
  }

  #drop(id) {
    if (this.items.some((p) => p.video.id === id)) this.#set(this.items.filter((p) => p.video.id !== id));
  }
}

// ---------- Secciones del Inicio (Tendencias, Populares, Nuevos lanzamientos) ----------
const memo = new Map();
/** Cada sección queda guardada 15 minutos (volver al Inicio no la pide otra vez). */
function cached(key, load) {
  const hit = memo.get(key);
  if (hit && Date.now() - hit.at < 15 * 60e3) return hit.p;
  const p = load();
  memo.set(key, { at: Date.now(), p });
  p.catch(() => memo.delete(key));
  return p;
}
const vids = (p) => p.then((r) => r.videos).catch(() => []);

/** Tendencias: música, videojuegos, películas y series, y podcasts de la semana, mezclados. */
export const loadTrending = () => cached('trend', async () => {
  const qs = ['tendencias música', 'tendencias videojuegos', 'tendencias películas y series', 'podcast más escuchado'];
  const lists = await Promise.all(qs.map((q) => vids(YT.search(q, { uploadDate: 'week' }))));
  const videos = M.roundRobin(lists).filter((v) => !v.short && !v.live);
  if (!videos.length) throw new Error('Sin tendencias');
  // Los mixes de las secciones también se revisan (los que no están listos esperan)
  Audio.enqueue(videos.slice(0, 20));
  return { videos, more: null };
});

/** Populares: lo más visto del último mes (tendencias y búsquedas generales, por vistas). */
export const loadPopular = () => cached('popular', async () => {
  const [trend, ...rest] = await Promise.all([
    loadTrending().then((r) => r.videos).catch(() => []),
    vids(YT.search('lo más visto', { uploadDate: 'month', sortBy: 'view_count' })),
    vids(YT.search('video viral', { uploadDate: 'month', sortBy: 'view_count' })),
  ]);
  const videos = M.popularOrder([...trend, ...rest.flat()]);
  if (!videos.length) throw new Error('Sin populares');
  Audio.enqueue(videos.slice(0, 20));
  return { videos, more: null };
});

/** Nuevos lanzamientos: estrenos de los últimos 14 días, lo más nuevo primero. */
export const loadNew = () => cached('new', async () => {
  const qs = ['estreno video oficial', 'nuevo video oficial', 'lanzamiento oficial'];
  const lists = await Promise.all(qs.map((q) => vids(YT.search(q, { uploadDate: 'month' }))));
  const videos = M.newestOrder(lists.flat());
  if (!videos.length) throw new Error('Sin estrenos');
  Audio.enqueue(videos.slice(0, 20));
  return { videos, more: null };
});

/** Filas de Shorts de cada sección: de la semana, los más vistos y los de hoy. */
export const SHORTS = {
  trend: { title: 'Shorts en tendencia', q: 'tendencias', opts: { uploadDate: 'week' } },
  popular: { title: 'Shorts populares', q: 'viral', opts: { sortBy: 'view_count' } },
  new: { title: 'Shorts nuevos', q: 'nuevo', opts: { uploadDate: 'today' } },
};
export const loadShortsRow = (kind) => cached('shorts:' + kind, async () => {
  const k = SHORTS[kind];
  let list = await YT.shorts(k.q, k.opts).catch(() => []);
  // Si con ese filtro salen muy pocos, se usa la búsqueda normal de Shorts
  if (list.length < 4) list = await YT.shorts(k.q).catch(() => []);
  return list.filter(visible);
});

/**
 * Las tres secciones sin repetirse entre ellas ni con el comienzo de «Para ti».
 * Devuelve { trend, popular, new } con hasta [row] videos cada una.
 */
export function splitSections(lists, carouselTop, row = 15) {
  const ok = (v) => homeReady(v);
  const trend = (lists.trend || []).filter((v) => !carouselTop.has(v.id) && ok(v)).slice(0, row);
  const skip1 = new Set(trend.map((v) => v.id));
  const popular = (lists.popular || []).filter((v) => !skip1.has(v.id) && ok(v)).slice(0, row);
  const skip2 = new Set([...skip1, ...popular.map((v) => v.id)]);
  const neu = (lists.new || []).filter((v) => !skip2.has(v.id) && ok(v)).slice(0, row);
  return { trend, popular, new: neu };
}
