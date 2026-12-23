// Datos guardados en esta PC (historial, listas, suscripciones, ajustes)
//
// Se leen del disco una sola vez y se mantienen en memoria: antes cada tarjeta volvía a leer y
// convertir el historial y las posiciones completas (decenas de veces por pantalla).
// Las escrituras se agrupan y se hacen un momento después, sin trabar la interfaz.
const mem = new Map();
const dirty = new Set();
let flushTimer = 0;

const read = (k, d) => {
  if (mem.has(k)) return mem.get(k);
  let v = d;
  try { const raw = localStorage.getItem('vt_' + k); if (raw) v = JSON.parse(raw); } catch {}
  mem.set(k, v);
  return v;
};
function flush() {
  clearTimeout(flushTimer); flushTimer = 0;
  dirty.forEach((k) => { try { localStorage.setItem('vt_' + k, JSON.stringify(mem.get(k))); } catch {} });
  dirty.clear();
}
const write = (k, v) => {
  mem.set(k, v);
  dirty.add(k);
  if (!flushTimer) flushTimer = setTimeout(flush, 1200);
};
// Al cerrar o esconder la ventana se escribe lo pendiente
addEventListener('pagehide', flush);
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') flush(); });
export const flushNow = flush;

const listeners = new Set();
export const onChange = (fn) => { listeners.add(fn); return () => listeners.delete(fn); };
const emit = () => listeners.forEach((f) => f());

const SETTINGS = { light: false, quality: 'auto', autoplay: true, saveHistory: true, volume: 1 };
export const store = {
  get history() { return read('history', []); },
  get later() { return read('later', []); },
  get liked() { return read('liked', []); },
  get subs() { return read('subs', []); },
  get searches() { return read('searches', []); },
  get settings() { return { ...SETTINGS, ...read('settings', {}) }; },
};

// Búsquedas rápidas (¿está en Mi lista? ¿me gusta? ¿suscrito?) sin recorrer las listas en cada tarjeta
const idSets = new Map();
const idsOf = (key) => {
  const list = read(key, []);
  const c = idSets.get(key);
  if (c && c.list === list) return c.ids;
  const ids = new Set(list.map((x) => x.id));
  idSets.set(key, { list, ids });
  return ids;
};

const slim = (v) => ({
  id: v.id, title: v.title, thumb: v.thumb, channel: v.channel, channelId: v.channelId,
  avatar: v.avatar, views: v.views, published: v.published, duration: v.duration, seconds: v.seconds, short: !!v.short,
});

export function addHistory(v) {
  if (!store.settings.saveHistory) return;
  write('history', [slim(v), ...store.history.filter((x) => x.id !== v.id)].slice(0, 400));
  emit();
}
export function removeHistory(id) { write('history', store.history.filter((x) => x.id !== id)); emit(); }
export function clearHistory() { write('history', []); write('searches', []); write('positions', {}); write('listening', []); emit(); }

function toggleIn(key, v) {
  const list = read(key, []);
  const has = idsOf(key).has(v.id);
  write(key, has ? list.filter((x) => x.id !== v.id) : [slim(v), ...list]);
  emit();
  return !has;
}
export const toggleLater = (v) => toggleIn('later', v);
export const toggleLike = (v) => toggleIn('liked', v);
export const isLater = (id) => idsOf('later').has(id);
export const isLiked = (id) => idsOf('liked').has(id);
// 👎 se guarda (solo el id) para que la marca siga al volver al video; marcarlo quita el 👍
export const isDisliked = (id) => idsOf('disliked').has(id);
export function toggleDislike(v) {
  const list = read('disliked', []);
  const has = idsOf('disliked').has(v.id);
  write('disliked', has ? list.filter((x) => x.id !== v.id) : [{ id: v.id }, ...list].slice(0, 500));
  if (!has && isLiked(v.id)) write('liked', read('liked', []).filter((x) => x.id !== v.id));
  emit();
  return !has;
}
export function clearDislike(id) {
  if (!idsOf('disliked').has(id)) return;
  write('disliked', read('disliked', []).filter((x) => x.id !== id));
  emit();
}

export const isSub = (id) => !!id && idsOf('subs').has(id);
export function toggleSub(c) {
  const list = store.subs;
  const has = idsOf('subs').has(c.id);
  write('subs', has ? list.filter((x) => x.id !== c.id) : [{ id: c.id, name: c.name, avatar: c.avatar }, ...list]);
  emit();
  return !has;
}

export function addSearch(q) {
  q = q.trim();
  if (!q || !store.settings.saveHistory) return;
  write('searches', [q, ...store.searches.filter((s) => s.toLowerCase() !== q.toLowerCase())].slice(0, 30));
}

/** Borra una sola búsqueda reciente (botón ✕ de la lista). */
export function removeSearch(q) {
  write('searches', store.searches.filter((s) => s.toLowerCase() !== q.toLowerCase()));
  emit();
}

export function setSettings(patch) {
  write('settings', { ...store.settings, ...patch });
  flush(); // los ajustes se guardan al momento (son pocos datos)
  emit();
}

export const position = (id) => read('positions', {})[id] || 0;
export function savePosition(id, sec, dur) {
  const p = { ...read('positions', {}) };
  if (dur && (sec < 15 || sec > dur - 20)) delete p[id]; else p[id] = Math.floor(sec);
  const keys = Object.keys(p);
  if (keys.length > 300) delete p[keys[0]];
  write('positions', p);
}

/** Temas que más te interesan (búsquedas y canales que más ves). */
export function interests(max = 5) {
  const counts = new Map();
  store.searches.slice(0, 12).forEach((s, i) => counts.set(s, (counts.get(s) || 0) + 6 - Math.min(i, 5)));
  store.history.slice(0, 60).forEach((v) => { if (v.channel) counts.set(v.channel, (counts.get(v.channel) || 0) + 1); });
  return [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, max).map(([q]) => q);
}

// ---------- Lo que escuchas («Para ti» del Inicio) ----------
// Grupos de videos relacionados a lo último que viste, cada uno con el título del video del que
// salió (para «Porque escuchaste…»). Del más nuevo al más viejo, como en Android.
const listenListeners = new Set();
/** Avisa cada vez que escuchas algo nuevo (el carrusel «Para ti» se pone al día). */
export const onListening = (fn) => { listenListeners.add(fn); return () => listenListeners.delete(fn); };
export function addListening(from, related) {
  if (!store.settings.saveHistory || !from) return;
  const batch = (related || []).filter((v) => v && !v.live && !v.short && v.seconds !== 0).slice(0, 15).map(slim);
  if (!batch.length) return;
  const rest = read('listening', []).filter((b) => b.fromId !== from.id);
  write('listening', [{ from: from.title || '', fromId: from.id, list: batch }, ...rest].slice(0, 12));
  listenListeners.forEach((f) => f());
}
export const listening = () => read('listening', []).map((b) => ({ from: b.from || null, list: b.list || [] }));

// ---------- Videos que no se pueden ver (restricción de edad) ----------
// YouTube solo los entrega con una cuenta iniciada; Vidtube no inicia sesión. En cuanto se
// descubre uno, deja de aparecer en todas las listas.
const hiddenListeners = new Set();
/** Avisa cuando un video deja de poder mostrarse (para quitarlo de lo que está en pantalla). */
export const onHidden = (fn) => { hiddenListeners.add(fn); return () => hiddenListeners.delete(fn); };
export const emitHidden = (id) => hiddenListeners.forEach((f) => f(id));
export const isUnplayable = (id) => idsOf('unplayable').has(id);
export function markUnplayable(id) {
  if (!id || isUnplayable(id)) return;
  write('unplayable', [{ id }, ...read('unplayable', [])].slice(0, 3000));
  emitHidden(id);
}
/** ¿YouTube pide iniciar sesión para confirmar la edad? */
export function isAgeRestricted(e) {
  const m = String((e && (e.message || (e.details && e.details.join(' ')))) || e || '').toLowerCase();
  return /confirm your age|age-restricted|age restricted|inappropriate for some users|inapropiado para algunos usuarios|confirmar? tu edad|restricci[oó]n de edad/.test(m);
}

// ---------- Revisión de audio (partes calladas por derechos de autor) ----------
/** Resultado guardado de cada mix revisado: 'muted' (tiene partes calladas) u 'ok'. */
export const audioVerdict = (id) => read('audiocheck', {})[id];
export function setAudioVerdict(id, verdict) {
  const all = { ...read('audiocheck', {}), [id]: verdict };
  const keys = Object.keys(all);
  if (keys.length > 3000) keys.slice(0, keys.length - 3000).forEach((k) => delete all[k]);
  write('audiocheck', all);
}
