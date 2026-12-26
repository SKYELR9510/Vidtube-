// Vidtube para TV Samsung (Tizen): misma lógica que la PC, interfaz para control remoto
import 'core-js/stable';
import * as YT from '../../pc/src/yt.js';
import { icon } from '../../pc/src/icons.js';
import { store, onChange, addHistory, toggleLater, toggleLike, isLater, isLiked, isSub, toggleSub, addSearch, removeSearch, setSettings, interests, savePosition, position, addListening, onHidden } from '../../pc/src/store.js';
import shaka from 'shaka-player/dist/shaka-player.compiled.js';
import * as Audio from '../../pc/src/audiocheck.js';
import { isMix } from '../../pc/src/homemix.js';
import { ForYouFeed, visible, homeReady, loadTrending, loadPopular, loadNew, loadShortsRow, SHORTS, splitSections } from '../../pc/src/foryou.js';
import { keepAwakeWhilePlaying } from '../../pc/src/awake.js';
import { watchSilence } from '../../pc/src/silencewatch.js';
import { seasonNow, looksLikeMusic } from '../../pc/src/season.js';

const VERSION = '__VERSION__';
const app = document.getElementById('app');
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const el = (html) => { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstElementChild; };
const dot = (...p) => p.filter(Boolean).map(esc).join(' · ');
const loading = () => '<div class="loader"><div class="spinner"></div></div>';
function toast(msg) {
  const t = el(`<div class="toast">${esc(msg)}</div>`);
  document.body.appendChild(t);
  setTimeout(() => t.classList.add('on'), 10);
  setTimeout(() => { t.classList.remove('on'); setTimeout(() => t.remove(), 300); }, 2400);
}

// ---------- Teclas del control remoto ----------
const KEY = { LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, ENTER: 13, IME_DONE: 65376, BACK: 10009, ESC: 27, BACKSPACE: 8, PLAYPAUSE: 10252, PLAY: 415, PAUSE: 19, REW: 412, FF: 417, STOP: 413, PREV: 10232, NEXT: 10233 };
try {
  window.tizen && tizen.tvinputdevice.registerKeyBatch(['MediaPlayPause', 'MediaPlay', 'MediaPause', 'MediaRewind', 'MediaFastForward', 'MediaStop', 'MediaTrackPrevious', 'MediaTrackNext']);
} catch (e) {}

// ---------- Navegación con flechas (busca el elemento más cercano en esa dirección) ----------
let focused = null;
function focusables() {
  return [...document.querySelectorAll('.f')].filter((e) => {
    if (e.closest('.hidden') || e.closest('.off')) return false;
    const r = e.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  });
}
let warmTimer = 0;
function setFocus(e, scroll = true) {
  if (!e) return;
  if (focused) focused.classList.remove('focus');
  focused = e;
  e.classList.add('focus');
  clearTimeout(warmTimer);
  if (e._warm) warmTimer = setTimeout(e._warm, 600);
  if (e._onFocus) e._onFocus();
  // La barra lateral se abre (con nombres) cuando el foco está en ella
  app.querySelector('.rail').classList.toggle('open', e.classList.contains('nav'));
  const sb = e.closest('.search-box');
  document.querySelectorAll('.search-box').forEach((b) => b.classList.toggle('focused', b === sb));
  if (e.tagName === 'INPUT') e.focus(); else if (document.activeElement && document.activeElement.tagName === 'INPUT') document.activeElement.blur();
  if (scroll) {
    const row = e.closest('.row-scroll');
    if (row) {
      const r = e.getBoundingClientRect(), rr = row.getBoundingClientRect();
      if (r.left < rr.left + 40) row.scrollLeft -= rr.left + 40 - r.left;
      else if (r.right > rr.right - 40) row.scrollLeft += r.right - rr.right + 40;
    }
    const pane = e.closest('.scroll-y');
    if (pane) {
      const r = e.getBoundingClientRect(), pr = pane.getBoundingClientRect();
      if (r.top < pr.top + 120) pane.scrollTop -= pr.top + 120 - r.top;
      else if (r.bottom > pr.bottom - 60) pane.scrollTop += r.bottom - pr.bottom + 60;
    }
  }
}
function move(dir) {
  const list = focusables();
  if (!focused || !document.body.contains(focused) || !list.includes(focused)) { setFocus(list[0]); return; }
  const a = focused.getBoundingClientRect();
  const ax = a.left + a.width / 2, ay = a.top + a.height / 2;
  let best = null, bestScore = Infinity;
  const inRail = !!focused.closest('.rail');
  const cands = [];
  for (const e of list) {
    if (e === focused) continue;
    // Arriba/abajo no salta entre el menú lateral y el contenido (solo izquierda/derecha)
    if ((dir === 'up' || dir === 'down') && !!e.closest('.rail') !== inRail) continue;
    const b = e.getBoundingClientRect();
    const bx = b.left + b.width / 2, by = b.top + b.height / 2;
    let main, cross;
    if (dir === 'left') { if (b.right > a.left + 2) continue; main = a.left - b.right; cross = Math.abs(by - ay); }
    if (dir === 'right') { if (b.left < a.right - 2) continue; main = b.left - a.right; cross = Math.abs(by - ay); }
    if (dir === 'up') { if (b.bottom > a.top + 2) continue; main = a.top - b.bottom; cross = Math.abs(bx - ax); }
    if (dir === 'down') { if (b.top < a.bottom - 2) continue; main = b.top - a.bottom; cross = Math.abs(bx - ax); }
    cands.push({ e, main, cross });
  }
  // Arriba/abajo: primero la fila más cercana (aunque sus tarjetas no estén justo debajo, como
  // el carrusel «Para ti»), y dentro de ella la más alineada
  if ((dir === 'up' || dir === 'down') && cands.length) {
    const near = Math.min.apply(null, cands.map((c) => c.main));
    cands.filter((c) => c.main <= near + 70).forEach((c) => { if (c.cross < bestScore) { bestScore = c.cross; best = c.e; } });
  } else {
    cands.forEach((c) => { const score = c.main + c.cross * 2.2; if (score < bestScore) { bestScore = score; best = c.e; } });
  }
  if (best) setFocus(best);
}

// ---------- Estructura: barra lateral + contenido ----------
app.innerHTML = `
  <nav class="rail">
    <img class="rail-mark" src="assets/mark.png" alt="">
    <button class="f nav" data-go="home">${icon('home', 34)}<span>Inicio</span></button>
    <button class="f nav" data-go="search">${icon('compass', 34)}<span>Explorar</span></button>
    <button class="f nav" data-go="subs">${icon('subs', 34)}<span>Suscripciones</span></button>
    <button class="f nav" data-go="library">${icon('bookmark', 34)}<span>Biblioteca</span></button>
    <button class="f nav" data-go="settings">${icon('settings', 34)}<span>Configuración</span></button>
  </nav>
  <main id="view" class="scroll-y"></main>
  <div id="watch" class="hidden"></div>`;
const view = document.getElementById('view');
const watchBox = document.getElementById('watch');
app.querySelectorAll('.nav').forEach((b) => (b.onclick = () => { stack.length = 0; go(b.dataset.go, {}, false); }));

const stack = [];
let current = null;
let cleanup = null;
async function go(name, params = {}, push = true) {
  if (cleanup) { try { await cleanup(); } catch (e) {} cleanup = null; }
  if (push && current) stack.push(current);
  current = { name, params };
  app.querySelectorAll('.nav').forEach((b) => b.classList.toggle('on', b.dataset.go === name));
  view.scrollTop = 0;
  view.innerHTML = loading();
  try {
    cleanup = (await routes[name](params)) || null;
  } catch (e) {
    // Título que dice qué pasó (sin conexión, verificación de YouTube…) y una sola acción
    const msg = String(e && e.message || e);
    const t = /failed to fetch|network|internet|conexi[oó]n|timed? ?out/i.test(msg) ? 'Sin conexión'
      : /bot|sign in|verific|captcha/i.test(msg) ? 'YouTube pide una pausa' : 'No se pudo cargar';
    view.innerHTML = `<div class="empty"><h2>${t}</h2><p>${esc(msg)}</p><button class="f btn-red retry">Reintentar</button></div>`;
    view.querySelector('.retry').onclick = () => go(name, params, false);
  }
  const first = view.querySelector('.f');
  setFocus(first || app.querySelector('.nav.on'));
}
function back() {
  if (!watchBox.classList.contains('hidden')) { closeWatch(); return; }
  const prev = stack.pop();
  if (prev) go(prev.name, prev.params, false);
  else if (focused && !focused.classList.contains('nav')) setFocus(app.querySelector('.nav.on'));
  else { try { tizen.application.getCurrentApplication().exit(); } catch (e) {} }
}

// ---------- Tarjetas y filas ----------
/** Barra roja con lo que ya viste del video. */
function progBar(v) {
  const pos = position(v.id);
  if (!pos || !v.seconds || v.live) return '';
  return `<span class="prog"><i style="width:${Math.min(100, Math.max(2, pos / v.seconds * 100)).toFixed(1)}%"></i></span>`;
}
/** Mixes y conciertos largos: pila con momentos del mismo video asomando detrás (como en Android). */
function mixLayers(v) {
  const id = encodeURIComponent(v.id);
  return `<div class="mix-layers"><i style="background-image:url('https://i.ytimg.com/vi/${id}/hq3.jpg')"></i><i style="background-image:url('https://i.ytimg.com/vi/${id}/hq2.jpg')"></i></div>`;
}
const mixBadge = (v) => (isMix(v) ? `<span class="mix-badge">${icon('mix', 22)}Mix</span>` : '');
// Un video que deja de poder mostrarse (restricción de edad o partes calladas por derechos) sale de la pantalla
onHidden((id) => [].slice.call(document.querySelectorAll('[data-vid]')).forEach((n) => { if (n.getAttribute('data-vid') === id) { if (n === focused) move('right'); n.parentNode && n.parentNode.removeChild(n); } }));
function card(v, list) {
  const c = el(`
    <button class="f card ${v.short ? 'short' : ''} ${isMix(v) ? 'card-mix' : ''}" data-vid="${esc(v.id)}">
      ${isMix(v) ? mixLayers(v) : ''}
      <div class="thumb"><img src="${esc(v.thumb)}" alt="">${mixBadge(v)}${v.live ? '<span class="dur live"><i></i>EN VIVO</span>' : v.duration ? `<span class="dur">${esc(v.duration)}</span>` : ''}${progBar(v)}</div>
      <div class="title">${esc(v.title)}</div>
      <div class="sub">${dot(v.channel, v.views)}</div>
    </button>`);
  c.onclick = () => openWatch(v, list);
  // Si el foco se queda un momento en el video, se prepara su ficha: al abrirlo carga antes
  if (!v.short && !v.live) c._warm = () => YT.warm(v.id);
  return c;
}
function row(title, videos, sub) {
  const r = el(`<section class="row"><h2>${esc(title)}${sub ? `<small>${esc(sub)}</small>` : ''}</h2><div class="row-scroll"></div></section>`);
  const box = r.querySelector('.row-scroll');
  videos = videos.filter(visible);
  videos.forEach((v) => box.appendChild(card(v, videos)));
  return r;
}
function grid(videos) {
  const g = el('<div class="grid"></div>');
  videos = videos.filter(visible);
  videos.forEach((v) => g.appendChild(card(v, videos)));
  return g;
}
/** Destacados que pasan solos cada 3 segundos (se detiene mientras el foco está en ellos). */
function hero(list) {
  const items = list.slice(0, 5);
  const h = el(`<section class="hero">${items.map((v, i) => `
      <div class="hero-slide ${i === 0 ? 'on' : 'off'}">
        <img src="${esc((v.thumb || '').replace(/hq720|hqdefault|mqdefault/, 'maxresdefault'))}" alt="">
        <div class="hero-shade"></div>
        <div class="hero-info">
          ${v.live ? '<span class="live-badge"><i></i>EN VIVO</span>' : '<span class="kicker">Destacado</span>'}
          <h1>${esc(v.title)}</h1>
          <p>${dot(v.channel, v.views, v.published, v.live ? '' : v.duration)}</p>
          <div class="hero-btns">
            <button class="f btn-red play">${icon('play', 34)} Reproducir</button>
            <button class="f btn-glass save">${icon(isLater(v.id) ? 'check' : 'plus', 30)} <span>${isLater(v.id) ? 'En Mi lista' : 'Mi lista'}</span></button>
          </div>
        </div>
      </div>`).join('')}
      <div class="hero-dots">${items.map((_, i) => `<i class="${i === 0 ? 'on' : ''}"></i>`).join('')}</div>
    </section>`);
  const slides = [].slice.call(h.querySelectorAll('.hero-slide'));
  const dots = [].slice.call(h.querySelectorAll('.hero-dots i'));
  slides.forEach((sl, i) => {
    const v = items[i];
    sl.querySelector('.play').onclick = () => openWatch(v, list);
    sl.querySelector('.save').onclick = (e) => {
      const on = toggleLater(v);
      e.currentTarget.innerHTML = `${icon(on ? 'check' : 'plus', 30)} <span>${on ? 'En Mi lista' : 'Mi lista'}</span>`;
      toast(on ? 'Guardado en Mi lista' : 'Quitado de Mi lista');
    };
  });
  let cur = 0;
  const timer = setInterval(() => {
    if (!document.body.contains(h)) { clearInterval(timer); return; }
    if (items.length < 2 || (focused && h.contains(focused))) return;
    cur = (cur + 1) % items.length;
    slides.forEach((sl, k) => { sl.classList.toggle('on', k === cur); sl.classList.toggle('off', k !== cur); });
    dots.forEach((d, k) => d.classList.toggle('on', k === cur));
  }, 3000);
  return h;
}

// Categorías (usan la búsqueda real) y sección Descubre
const CATS = [
  ['Películas', 'peliculas', 'movie'], ['Series', 'series', 'tv'], ['Música', 'musica', 'music'],
  ['Conciertos', 'conciertos', 'mic'], ['Deportes', 'deportes', 'sports'], ['Noticias', 'noticias', 'news'],
  ['Videojuegos', 'videojuegos', 'game'], ['Infantil', 'infantil', 'kids'], ['Tecnología', 'tecnologia', 'tech'],
  ['En vivo', 'envivo', 'live'],
];
function catChips() {
  const r = el('<section class="row cat-row"><div class="row-scroll"></div></section>');
  const box = r.querySelector('.row-scroll');
  CATS.forEach(([l, id, ic]) => { const b = el(`<button class="f chip">${icon(ic, 28)}${esc(l)}</button>`); b.onclick = () => go('cat', { id }); box.appendChild(b); });
  const more = el(`<button class="f chip">${icon('compass', 28)}Más categorías</button>`);
  more.onclick = () => go('search', {});
  box.appendChild(more);
  return r;
}
function discover() {
  const tiles = [['Películas', 'peliculas', 'movie', '#7a1020'], ['Series', 'series', 'tv', '#3b2a8a'], ['Música', 'musica', 'music', '#8a1f6e'],
    ['Deportes', 'deportes', 'sports', '#16704a'], ['Infantil', 'infantil', 'kids', '#a8611a'], ['Tecnología', 'tecnologia', 'tech', '#1a5f8a']];
  const r = el('<section class="row"><h2>Descubre<small>Explora por categoría</small></h2><div class="row-scroll"></div></section>');
  tiles.forEach(([l, q, ic, c]) => {
    const t = el(`<button class="f disc" style="background:linear-gradient(150deg,${c},#101114 85%)"><span class="disc-ic">${icon(ic, 90)}</span><b>${esc(l)}</b><small>Explorar ›</small></button>`);
    t.onclick = () => go('cat', { id: q });
    r.querySelector('.row-scroll').appendChild(t);
  });
  return r;
}
const skeleton = () => '<div class="sk-card"></div><div class="sk-card"></div><div class="sk-card"></div><div class="sk-card"></div>';

const interleave = (lists) => {
  const out = []; const seen = new Set(); const q = lists.map((l) => [...l]);
  while (q.some((l) => l.length)) q.forEach((l) => { const v = l.shift(); if (v && !seen.has(v.id)) { seen.add(v.id); out.push(v); } });
  return out;
};

// ---------- Nuevo Inicio ----------
/**
 * Como en Android: Seguir viendo, «Para ti» como carrusel infinito según lo que escuchas, y debajo
 * Tendencias, Populares y Nuevos lanzamientos, cada uno con su fila de videos y de Shorts. Cada
 * sección se pide recién cuando llegas a ella con el control (así el Inicio abre rápido).
 */
function homeTodo() {
  view.innerHTML = '';
  view.appendChild(catChips());
  const offs = [];
  if (!store.subs.length && store.history.length < 3) {
    view.appendChild(el(`<section class="home-tip">${icon('sparkle', 40)}<div><b>Tu Inicio aprende de ti</b><span>Mira algunos videos y suscríbete a canales: el Inicio se irá ajustando a tus gustos.</span></div></section>`));
  }
  const cont = store.history.filter((v) => !v.short && position(v.id) && v.seconds && visible(v)).slice(0, 15);
  if (cont.length) view.appendChild(row('Seguir viendo', cont));
  const car = forYouCarousel();
  view.appendChild(car.el);
  offs.push(car.stop);
  // Lo que ya está al comienzo de «Para ti» no se repite en Tendencias (se espera a que cargue, como máximo 8 s)
  const topReady = YT.withTimeout(car.feed.ready, 8000, null);
  let topIds = null;
  const top = () => topIds || (topIds = new Set(car.feed.items.slice(0, 10).map((p) => p.video.id)));
  const none = { videos: [] };
  const io = new IntersectionObserver((ents) => ents.forEach((e) => { if (e.isIntersecting) { io.unobserve(e.target); e.target._load(); } }), { root: view, rootMargin: '500px' });
  offs.push(() => io.disconnect());
  /** Pone la fila nueva en lugar de la de carga (sin perder el foco si estaba ahí). */
  const swap = (holder, r) => {
    const keep = focused && holder.contains(focused);
    if (!holder.parentNode) return;
    if (r) { holder.parentNode.replaceChild(r, holder); if (keep) setFocus(r.querySelector('.f')); }
    else { if (keep) move('down'); holder.parentNode.removeChild(holder); }
  };
  /** Fila que se pide recién al llegar a ella: load() devuelve la fila armada, o null si no hay nada. */
  const lazyRow = (title, sub, load) => {
    const holder = el(`<section class="row"><h2>${esc(title)}<small>${esc(sub)}</small></h2><div class="row-scroll">${skeleton()}</div></section>`);
    view.appendChild(holder);
    holder._load = () => Promise.resolve().then(load).then((r) => swap(holder, r)).catch(() => swap(holder, null));
    io.observe(holder);
    return holder;
  };
  // Tendencias: las 10 primeras van al Top 10 y la fila Tendencias sigue con las demás
  let trendP = null;
  const trendSplit = () => trendP || (trendP = topReady.then(() => loadTrending()).then((t) => {
    const all = splitSections({ trend: t.videos }, top(), 25).trend;
    return all.length >= 13 ? { top10: all.slice(0, 10), rest: all.slice(10) } : { top10: [], rest: all };
  }));
  const allTrend = () => trendSplit().then((t) => t.top10.concat(t.rest)).catch(() => []);
  const mainSec = (key, title, sub, load) => {
    const shortsHolder = el('<div></div>');
    lazyRow(title, sub, () => {
      loadShortsRow(key).then((list) => { if (list.length >= 2) shortsHolder.appendChild(row(SHORTS[key].title, list.slice(0, 15))); }).catch(() => {});
      return topReady.then(load).then((list) => (list.length ? row(title, list, sub) : null));
    });
    view.appendChild(shortsHolder);
  };

  // Novedades de tus canales
  if (store.subs.length) {
    const subs = store.subs.slice(0, 12);
    const av = el('<section class="row"><h2>Novedades de tus canales<small>Lo último de los canales que sigues</small></h2><div class="row-scroll ch-row"></div></section>');
    subs.forEach((c) => {
      const b = el(`<button class="f ch"><div class="avatar">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div><span>${esc(c.name)}</span></button>`);
      b.onclick = () => go('channel', { id: c.id });
      av.querySelector('.row-scroll').appendChild(b);
    });
    view.appendChild(av);
    lazyRow('Lo nuevo de tus canales', 'Videos recientes', () => Promise.all(subs.map((c) => YT.withTimeout(YT.channelLatest(c.id, 3), 6000, [])))
      .then((lists) => { const l = interleave(lists).filter((v) => !v.short && !v.live).slice(0, 15); return l.length ? row('Lo nuevo de tus canales', l, 'Videos recientes') : null; }));
  }
  /** Fila simple de videos (grupo 2): load() da la lista; vacía = no se muestra. */
  const videoRow = (title, sub, load) => lazyRow(title, sub, () => load().then((l) => {
    l = (l || []).filter((v) => !v.short && visible(v)).slice(0, 15);
    return l.length ? row(title, l, sub) : null;
  }));
  const freshOrSearch = (q) => YT.withTimeout(YT.search(q, { uploadDate: 'month' }).then((p) => p.videos), 9000, [])
    .then((l) => (l.length >= 8 ? l : YT.withTimeout(YT.search(q).then((p) => p.videos), 9000, l)));
  // Fila de temporada (Navidad, Año Nuevo, Fiestas Patrias…)
  const season = seasonNow();
  if (season) videoRow(season.title, season.sub, () => freshOrSearch(season.q));
  // Top 10 de hoy (estilo ranking)
  lazyRow('Top 10 en Perú hoy', 'Lo que más se está viendo', () => trendSplit().then((t) => {
    if (!t.top10.length) return null;
    const r = row('Top 10 en Perú hoy', t.top10, 'Lo que más se está viendo');
    r.classList.add('rank-row');
    [].slice.call(r.querySelectorAll('.card')).forEach((c, i) => { if (i >= 9) c.classList.add('rank-2'); c.insertAdjacentHTML('afterbegin', `<span class="rank-n">${i + 1}</span>`); });
    return r;
  }));
  mainSec('trend', 'Tendencias', 'Lo que está sonando ahora', () => trendSplit().then((t) => t.rest));
  // En vivo ahora: directos de tus canales y los del momento
  lazyRow('En vivo ahora', 'Directos de este momento', () => Promise.all([
    Promise.all(store.subs.slice(0, 12).map((c) => YT.withTimeout(YT.channelLatest(c.id, 3), 6000, []))).then((l) => [].concat.apply([], l).filter((v) => v.live)),
    YT.withTimeout(YT.category('envivo').then((p) => p.videos), 9000, []),
  ]).then((lists) => { const l = interleave(lists).filter((v) => v.live).slice(0, 15); return l.length ? row('En vivo ahora', l, 'Directos de este momento') : null; }));
  // Películas y series completas (sin tráileres)
  lazyRow('Películas y series', 'Completas, para ver ahora', () => Promise.all([
    YT.withTimeout(YT.category('peliculas').then((p) => p.videos), 10000, []),
    YT.withTimeout(YT.category('series').then((p) => p.videos), 10000, []),
  ]).then((lists) => { const l = interleave(lists).slice(0, 15); return l.length ? row('Películas y series', l, 'Completas, para ver ahora') : null; }));
  // Música para ti: lo que escuchaste y lo más sonado en Perú
  const again = [];
  const seenIds = new Set();
  store.history.forEach((v) => { if (again.length < 15 && !seenIds.has(v.id) && looksLikeMusic(v, isMix) && visible(v)) { seenIds.add(v.id); again.push(v); } });
  if (again.length) view.appendChild(row('Música para ti', again, 'Escuchar de nuevo'));
  videoRow(again.length ? 'Lo más sonado en Perú' : 'Música para ti', again.length ? 'Música en tendencia' : 'Lo más sonado en Perú',
    () => YT.withTimeout(YT.category('musica').then((p) => p.videos), 10000, []));
  mainSec('popular', 'Populares', 'Lo más visto del mes', () => Promise.all([allTrend(), loadPopular()]).then((r) => splitSections({ trend: r[0], popular: r[1].videos }, top()).popular));
  // Porque te gusta…: tus 2 temas o canales más fuertes
  interests(2).forEach((q) => videoRow(`Porque te gusta «${q.length > 28 ? q.slice(0, 27) + '…' : q}»`, 'Más de lo que buscas y ves', () => freshOrSearch(q)));
  mainSec('new', 'Nuevos lanzamientos', 'Lo que salió en los últimos días', () => Promise.all([allTrend(), loadPopular().catch(() => none), loadNew()]).then((r) => splitSections({ trend: r[0], popular: r[1].videos, new: r[2].videos }, top()).new));
  // Noticias de hoy
  videoRow('Noticias de hoy', 'Lo último de los noticieros', () => YT.withTimeout(YT.category('noticias').then((p) => p.videos), 10000, []));
  // Lo guardaste para después (Mi lista)
  const later = store.later.filter((v) => !v.short && visible(v) && !(v.seconds && position(v.id) >= v.seconds * 0.95)).slice(0, 15);
  if (later.length) view.appendChild(row('Lo guardaste para después', later, 'Tu lista de Ver más tarde'));
  const pre = setTimeout(() => { loadTrending().catch(() => {}); }, 1200);
  offs.push(() => clearTimeout(pre));
  return () => offs.forEach((f) => f());
}

/**
 * Carrusel «Para ti» para el control remoto: ← → pasan de tarjeta en tarjeta y la elegida queda al
 * centro, grande y a color; las de los lados más chicas y en gris (estilo Expo). No se acaba.
 */
function forYouCarousel() {
  const sec = el(`<section class="row py-row"><h2>Para ti<small>Según lo que escuchas</small></h2><div class="py"><div class="py-card py-sk"></div><div class="py-card py-sk"></div><div class="py-card py-sk"></div></div></section>`);
  const box = sec.querySelector('.py');
  const nodes = {};
  let centeredIdx = 0;
  const feed = new ForYouFeed(() => render());
  const cards = () => [].slice.call(box.querySelectorAll('.py-card[data-vid]'));
  const paint = (ci) => {
    centeredIdx = ci;
    feed.position = ci;
    const list = cards();
    list.forEach((c, i) => {
      const f = Math.max(-1, Math.min(1, i - ci));
      c.style.setProperty('--f', f);
      c.style.setProperty('--af', Math.abs(f));
    });
    const c = list[ci];
    if (c) box.style.transform = `translateX(${Math.round(box.parentNode ? (box.parentNode.clientWidth / 2 - (c.offsetLeft + c.offsetWidth / 2)) : 0)}px)`;
    if (list.length && ci >= list.length - 4) feed.loadMore();
  };
  const node = (p) => {
    const v = p.video;
    if (nodes[v.id]) return nodes[v.id];
    const n = el(`<button class="f py-card" data-vid="${esc(v.id)}">
        <img class="py-img" src="${esc(v.thumb)}" alt="">
        <img class="py-gray" src="${esc(v.thumb)}" alt="">
        <div class="py-dim"></div><div class="py-shade"></div>
        ${mixBadge(v)}${v.duration && !v.live ? `<span class="dur">${esc(v.duration)}</span>` : ''}
        <div class="py-info">
          <div class="py-why">${icon('sparkle', 24)}<span>${esc(p.reason)}</span></div>
          <div class="py-title">${esc(v.title)}</div>
          <div class="py-meta">${dot(v.channel, v.views, v.published)}</div>
        </div>
      </button>`);
    n.onclick = () => openWatch(v, feed.items.map((x) => x.video));
    n._warm = () => YT.warm(v.id);
    n._onFocus = () => paint(cards().indexOf(n));
    nodes[v.id] = n;
    return n;
  };
  function render() {
    const items = feed.items;
    if (!items.length) {
      if (feed.error && !feed.loading) {
        box.innerHTML = `<div class="empty"><h2>No se pudo cargar «Para ti»</h2><button class="f btn-red retry">Reintentar</button></div>`;
        box.querySelector('.retry').onclick = () => feed.start();
      }
      return;
    }
    [].slice.call(box.querySelectorAll('.py-sk, .empty')).forEach((x) => x.parentNode.removeChild(x));
    const ids = {};
    items.forEach((p) => { ids[p.video.id] = true; });
    Object.keys(nodes).forEach((id) => { if (!ids[id]) { const n = nodes[id]; if (n === focused) move('right'); if (n.parentNode) n.parentNode.removeChild(n); delete nodes[id]; } });
    let prev = null;
    items.forEach((p) => {
      const n = node(p);
      const want = prev ? prev.nextSibling : box.firstChild;
      if (want !== n) box.insertBefore(n, want);
      prev = n;
    });
    const keep = focused && box.contains(focused) ? cards().indexOf(focused) : Math.min(centeredIdx, items.length - 1);
    paint(Math.max(0, keep));
  }
  feed.start();
  return { el: sec, feed, stop: () => feed.destroy() };
}

// ---------- Pantallas ----------
const routes = {
  async home() {
    return homeTodo();
  },

  async cat({ id }) {
    const c = YT.CATEGORIES[id] || { label: id };
    view.innerHTML = `<h1 class="page-title">${esc(c.label)}</h1><div class="row-scroll">${skeleton()}</div>`;
    const p = await YT.category(id);
    view.innerHTML = `<h1 class="page-title">${esc(c.label)}</h1>`;
    view.appendChild(p.videos.length ? grid(p.videos) : el('<div class="empty"><h2>No hay videos ahora</h2></div>'));
  },

  async search({ q, f = {} }) {
    view.innerHTML = `
      <div class="search-top">
        <div class="search-box">${icon('search', 36)}<input class="f" type="text" placeholder="Buscar en Vidtube" value="${esc(q || '')}"></div>
        <button class="f voice-btn">${icon('mic', 34)}<span>Buscar por voz</span></button>
      </div>
      <div class="voice-hint hidden">${icon('mic', 44)}<div><b>Di lo que quieres ver</b><span>Mantén presionado el botón del micrófono del control y habla. Si tu control no tiene micrófono, usa el micrófono del teclado en pantalla.</span></div></div>
      <div class="search-body"></div>`;
    const input = view.querySelector('input');
    const body = view.querySelector('.search-body');
    const hint = view.querySelector('.voice-hint');
    const submit = () => { const v = input.value.trim(); if (!v) return; clearTimeout(voiceTimer); input.blur(); go('search', { q: v }, true); };
    input.addEventListener('keydown', (e) => {
      // OK del control o «Listo» del teclado de Samsung
      if ((e.keyCode === KEY.ENTER || e.keyCode === KEY.IME_DONE) && input.value.trim()) { e.stopPropagation(); submit(); }
    });
    // Búsqueda por voz: el TV escribe lo dicho en la caja (teclado de Samsung con micrófono).
    // Mientras está activa, cuando el texto llega y se queda quieto un momento, se busca solo.
    let voice = false, voiceTimer = 0;
    const stopVoice = () => { voice = false; clearTimeout(voiceTimer); hint.classList.add('hidden'); };
    input.addEventListener('input', () => {
      if (!voice) return;
      clearTimeout(voiceTimer);
      if (input.value.trim()) voiceTimer = setTimeout(submit, 1500);
    });
    input.addEventListener('blur', () => { if (voice && !input.value.trim()) setTimeout(() => { if (document.activeElement !== input) stopVoice(); }, 300); });
    view.querySelector('.voice-btn').onclick = () => {
      voice = true;
      input.value = '';
      hint.classList.remove('hidden');
      setFocus(input);
      // Algunos TV solo muestran el teclado al volver a enfocar la caja
      setTimeout(() => { if (document.activeElement !== input) input.focus(); }, 150);
    };
    if (q) {
      addSearch(q);
      // Filtros para el control remoto: cada chip pasa a la siguiente opción con OK
      // y los resultados se recargan aquí mismo, sin perder el foco.
      const FILTERS = [
        ['type', 'Tipo', [['', 'Todo'], ['video', 'Videos'], ['shorts', 'Shorts'], ['channel', 'Canales']]],
        ['duration', 'Duración', [['', 'Cualquiera'], ['short', 'Menos de 4 min'], ['medium', '4 a 20 min'], ['long', 'Más de 20 min']]],
        ['date', 'Fecha', [['', 'Cualquiera'], ['today', 'Hoy'], ['week', 'Esta semana'], ['month', 'Este mes'], ['year', 'Este año']]],
      ];
      const filt = { ...f };
      body.innerHTML = `<h2 class="page-sub">Resultados para “${esc(q)}”</h2><div class="chips filters"></div><div class="results"></div>`;
      const bar = body.querySelector('.filters');
      const results = body.querySelector('.results');
      let runId = 0;
      const run = async () => {
        const my = ++runId;
        if (current && current.name === 'search') current.params = { q, f: { ...filt } };
        results.innerHTML = loading();
        let p;
        try { p = await YT.searchAll(q, filt); } catch (e) { p = null; }
        if (my !== runId) return;
        results.innerHTML = '';
        if (!p) {
          const box = el('<div class="empty"><h2>No se pudo buscar</h2><p>Revisa la conexión e inténtalo otra vez.</p><button class="f btn-red">Reintentar</button></div>');
          box.querySelector('button').onclick = () => run();
          results.appendChild(box);
          return;
        }
        const filtered = Object.keys(filt).length > 0;
        results.appendChild(p.videos.length ? grid(p.videos) : el(filtered
          ? '<div class="empty"><h2>Nada con estos filtros</h2><p>Prueba con otro filtro o quítalos.</p></div>'
          : '<div class="empty"><h2>Sin resultados</h2><p>Prueba con otras palabras.</p></div>'));
      };
      const paint = () => {
        const keep = focused && bar.contains(focused) ? [...bar.children].indexOf(focused) : -1;
        bar.innerHTML = '';
        FILTERS.forEach(([k, label, opts]) => {
          const cur = opts.find((o) => o[0] === (filt[k] || '')) || opts[0];
          const b = el(`<button class="f chip${cur[0] ? ' on' : ''}">${esc(label)}: ${esc(cur[1])}</button>`);
          b.onclick = () => {
            const i = opts.indexOf(cur);
            const nx = opts[(i + 1) % opts.length][0];
            if (nx) filt[k] = nx; else delete filt[k];
            paint(); run();
          };
          bar.appendChild(b);
        });
        if (Object.keys(filt).length) {
          const c = el('<button class="f chip">Quitar filtros</button>');
          c.onclick = () => { Object.keys(filt).forEach((k) => delete filt[k]); paint(); run(); };
          bar.appendChild(c);
        }
        if (keep >= 0) setFocus(bar.children[Math.min(keep, bar.children.length - 1)], false);
      };
      paint();
      await run();
      return;
    }
    const recent = store.searches.slice(0, 8);
    if (recent.length) {
      const r = el('<section class="row"><h2>Búsquedas recientes</h2><div class="chips"></div></section>');
      recent.forEach((s) => { const b = el(`<button class="f chip">${icon('history', 26)} ${esc(s)}</button>`); b.onclick = () => go('search', { q: s }); r.querySelector('.chips').appendChild(b); });
      // Con el control no hay ✕ por búsqueda: un solo botón las borra todas
      const clr = el('<button class="f chip chip-quiet">Borrar recientes</button>');
      clr.onclick = () => { store.searches.slice().forEach((s) => removeSearch(s)); r.remove(); setFocus(view.querySelector('.f') || app.querySelector('.nav.on')); };
      r.querySelector('.chips').appendChild(clr);
      body.appendChild(r);
    }
    const cats = [
      ['Películas', 'películas completas en español', 'movie', '#7A1F2B', '#2A0A10'], ['Series', 'series tráiler oficial', 'tv', '#3b2a8a', '#120b33'],
      ['Conciertos', 'concierto en vivo completo', 'mic', '#8a1f6e', '#2b0a22'], ['Videojuegos', 'videojuegos gameplay', 'game', '#2346B8', '#0B1640'],
      ['Música', 'música 2026', 'music', '#8E2DC6', '#2B0B42'], ['Deportes', 'deportes resumen', 'sports', '#1F8A4C', '#0A2E19'],
      ['Noticias', 'noticias hoy', 'news', '#B5462A', '#3A130A'], ['Infantil', 'canciones infantiles', 'kids', '#E0912B', '#4A2A06'],
      ['Ciencia y tecnología', 'ciencia y tecnología', 'science', '#1B8FA6', '#06303A'], ['Viajes', 'viajes vlog', 'travel', '#2B6FD6', '#0A2450'],
      ['Comida y recetas', 'recetas fáciles', 'food', '#C7502A', '#43160A'], ['Tendencias', 'tendencias perú', 'live', '#b0101f', '#3a050b'],
    ];
    const g = el('<section class="row"><h2>Explorar categorías</h2><div class="cats"></div></section>');
    cats.forEach(([l, qq, ic, a, b]) => {
      // Mosaico neutro: el color de la categoría queda solo en el ícono, como en Android y PC
      const t = el(`<button class="f cat" style="--cat:${a}">${icon(ic, 44)}<span>${esc(l)}</span></button>`);
      const map = { 'Películas': 'peliculas', 'Series': 'series', 'Conciertos': 'conciertos', 'Deportes': 'deportes', 'Noticias': 'noticias', 'Infantil': 'infantil', 'Música': 'musica', 'Videojuegos': 'videojuegos' };
      t.onclick = () => (map[l] ? go('cat', { id: map[l] }) : go('search', { q: qq }));
      g.querySelector('.cats').appendChild(t);
    });
    body.appendChild(g);
  },

  async subs() {
    const subs = store.subs;
    view.innerHTML = '<h1 class="page-title">Suscripciones</h1>';
    if (!subs.length) { view.appendChild(el('<div class="empty"><h2>Aún no tienes suscripciones</h2><p>Abre un video y toca Suscribirse.</p></div>')); return; }
    const r = el('<section class="row"><div class="row-scroll ch-row"></div></section>');
    subs.forEach((c) => {
      const b = el(`<button class="f ch"><div class="avatar">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div><span>${esc(c.name)}</span></button>`);
      b.onclick = () => go('channel', { id: c.id });
      r.querySelector('.row-scroll').appendChild(b);
    });
    view.appendChild(r);
    // Un canal lento no detiene a los demás
    const lists = await Promise.all(subs.slice(0, 15).map((c) => YT.withTimeout(YT.channelLatest(c.id, 6), 6000, [])));
    view.appendChild(el('<h2 class="page-sub">Lo más nuevo</h2>'));
    view.appendChild(grid(interleave(lists)));
  },

  async library() {
    view.innerHTML = '<h1 class="page-title">Biblioteca</h1>';
    const parts = [['Historial', store.history], ['Ver más tarde', store.later], ['Videos que me gustan', store.liked]];
    let any = false;
    parts.forEach(([t, l]) => { if (l.length) { any = true; view.appendChild(row(t, l.slice(0, 30))); } });
    if (!any) view.appendChild(el('<div class="empty"><h2>Tu biblioteca está vacía</h2><p>Los videos que veas y guardes aparecerán aquí.</p></div>'));
  },

  async channel({ id }) {
    const c = await YT.channel(id);
    view.innerHTML = '';
    const head = el(`<section class="ch-head">${c.banner ? `<img class="banner" src="${esc(c.banner)}">` : ''}
      <div class="ch-info"><div class="ring"><div class="avatar big">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div></div>
      <div><h1>${esc(c.name)}</h1><p>${esc(c.subs)}</p></div><button class="f btn-red sub"></button></div></section>`);
    const sb = head.querySelector('.sub');
    const paint = () => { const on = isSub(id); sb.textContent = on ? 'Suscrito' : 'Suscribirse'; sb.classList.toggle('subbed', on); };
    paint();
    sb.onclick = () => { const on = toggleSub({ id, name: c.name, avatar: c.avatar }); paint(); toast(on ? 'Suscrito a ' + c.name : 'Suscripción cancelada'); };
    view.appendChild(head);
    view.appendChild(grid(c.videos.map((x) => ({ ...x, channel: x.channel || c.name, channelId: id }))));
  },

  async settings() {
    const s = store.settings;
    const qOpts = ['auto', '2160', '1080', '720', '480'];
    view.innerHTML = `<h1 class="page-title">Configuración</h1>
      <div class="set">
        <button class="f set-row q"><b>Calidad</b><span>${s.quality === 'auto' ? 'Automática' : s.quality + 'p'}</span></button>
        <button class="f set-row a"><b>Reproducción automática</b><span>${s.autoplay ? 'Activada' : 'Desactivada'}</span></button>
        <button class="f set-row h"><b>Guardar historial</b><span>${s.saveHistory ? 'Activado' : 'Desactivado'}</span></button>
        <button class="f set-row d"><b>Diagnóstico</b><span>Registro para revisar problemas</span></button>
        <button class="f set-row u"><b>Actualizaciones</b><span class="u-st">${tvUpdate ? 'Versión ' + esc(tvUpdate.ver) + ' disponible' : 'Buscar versión nueva'}</span></button>
        <div class="upd-box ${tvUpdate ? '' : 'hidden'}"></div>
        <div class="set-row info"><b>Vidtube para TV</b><span>Versión ${esc(VERSION)}</span></div>
        <pre class="dbg hidden"></pre>
      </div>`;
    view.querySelector('.q').onclick = () => { const i = qOpts.indexOf(String(store.settings.quality)); setSettings({ quality: qOpts[(i + 1) % qOpts.length] }); go('settings', {}, false); };
    view.querySelector('.a').onclick = () => { setSettings({ autoplay: !store.settings.autoplay }); go('settings', {}, false); };
    view.querySelector('.h').onclick = () => { setSettings({ saveHistory: !store.settings.saveHistory }); go('settings', {}, false); };
    const paintUpd = () => {
      const box = view.querySelector('.upd-box');
      if (!tvUpdate) { box.classList.add('hidden'); return; }
      box.innerHTML = `<b>Vidtube TV ${esc(tvUpdate.ver)} · por qué se actualiza:</b><ul>${tvUpdate.reasons.map((x) => `<li>${esc(x)}</li>`).join('')}</ul><p>Para instalarla, abre Apps2Samsung en tu PC y elige el archivo Vidtube-TV-${esc(tvUpdate.ver)}.wgt de GitHub.</p>`;
      box.classList.remove('hidden');
    };
    paintUpd();
    view.querySelector('.u').onclick = async () => {
      view.querySelector('.u-st').textContent = 'Revisando…';
      const r = await checkTvUpdate();
      view.querySelector('.u-st').textContent = r;
      paintUpd();
    };
    view.querySelector('.d').onclick = () => { const d = view.querySelector('.dbg'); d.textContent = YT.debug.join('\n') || 'Sin registros todavía.'; d.classList.toggle('hidden'); };
  },
};

// ---------- Actualizaciones (avisa la versión nueva y por qué) ----------
let tvUpdate = null;
const verNum = (x) => String(x).split('.').map((n) => parseInt(n, 10) || 0);
const isNewer = (a, b) => { const x = verNum(a), y = verNum(b); for (let i = 0; i < 3; i++) { if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); } return false; };
async function checkTvUpdate() {
  try {
    const r = await fetch('https://api.github.com/repos/SKYELR9510/Vidtube-/releases?per_page=60');
    const rel = (await r.json()).find((x) => /^tv-\d/.test(x.tag_name || ''));
    if (!rel) return 'No hay versiones publicadas';
    const ver = rel.tag_name.replace(/^tv-/, '');
    if (!isNewer(ver, VERSION)) { tvUpdate = null; return 'Tienes la última versión'; }
    const reasons = String(rel.body || '').split(/\n-{3,}/)[0].split('\n').filter((l) => /^\s*[-*] /.test(l)).map((l) => l.replace(/^\s*[-*] /, '').trim()).filter(Boolean);
    tvUpdate = { ver, reasons: reasons.length ? reasons : ['Mejoras internas de estabilidad y rendimiento'] };
    return 'Versión ' + ver + ' disponible';
  } catch (e) { return 'No se pudo revisar'; }
}

// ---------- Reproductor a pantalla completa ----------
shaka.polyfill.installAll();
let wp = null; // estado del video abierto
const trail = []; // videos vistos en esta sesión, para ⏮

function fmt(s) {
  s = Math.max(0, Math.floor(s || 0));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(x).padStart(2, '0')}` : `${m}:${String(x).padStart(2, '0')}`;
}
async function cleanVtt(url) {
  const raw = await (await fetch(url)).text();
  const out = ['WEBVTT', '']; let last = '';
  raw.replace(/\r/g, '').split(/\n\n+/).forEach((b) => {
    const lines = b.split('\n'); const t = lines.findIndex((l) => l.indexOf('-->') >= 0);
    if (t < 0) return;
    const text = lines.slice(t + 1).map((l) => l.replace(/<[^>]+>/g, '').trim()).filter(Boolean);
    const fresh = text.filter((l) => l !== last);
    if (!fresh.length) return;
    last = text[text.length - 1];
    out.push(lines[t].replace(/(-->\s*\S+).*$/, '$1'), ...fresh.slice(-2), '');
  });
  return URL.createObjectURL(new Blob([out.join('\n')], { type: 'text/vtt' }));
}

async function openWatch(v, list, byAutoplay) {
  if (wp) await closeWatch(true);
  watchBox.classList.remove('hidden');
  view.classList.add('hidden');
  app.querySelector('.rail').classList.add('hidden');
  watchBox.innerHTML = `
    <video class="tv-video"></video>
    <div class="w-spinner"><div class="spinner"></div></div>
    <div class="w-flash"></div>
    <div class="w-error hidden"></div>
    <div class="w-notice hidden"></div>
    <div class="w-ui show">
      <div class="w-top"><img src="assets/wordmark.png" class="w-logo"><div class="w-grow"></div><span class="w-badge"></span></div>
      <div class="w-title"><h1>${esc(v.title)}</h1><p class="w-sub">${esc(v.channel || '')}</p></div>
      <div class="w-center">
        <button class="f glass skip prev">${icon('prev', 40)}</button>
        <button class="f glass side back10">${icon('replay10', 44)}</button>
        <button class="f glass main play">${icon('pause', 60)}</button>
        <button class="f glass side fwd10">${icon('forward10', 44)}</button>
        <button class="f glass skip next off">${icon('next', 40)}</button>
      </div>
      <div class="w-bottom">
        <div class="w-time">0:00 / 0:00</div>
        <div class="w-track"><div class="w-buf"></div><div class="w-prog"></div><div class="w-thumb"></div></div>
        <div class="w-actions">
          <button class="f pill like">${icon('thumbUp', 30)}<span>Me gusta</span></button>
          <button class="f pill save">${icon('playlistAdd', 30)}<span>Guardar</span></button>
          <button class="f pill cc">${icon('cc', 30)}<span>Subtítulos</span></button>
          <button class="f pill sub hidden">${icon('subs', 30)}<span>Suscribirse</span></button>
          <div class="w-grow"></div>
          <button class="f next-card hidden"><img><div><small>Siguiente:</small><b></b></div>${icon('play', 40)}</button>
        </div>
        <div class="w-related hidden"><h2>Más videos</h2><div class="row-scroll"></div></div>
      </div>
    </div>`;
  const $ = (s) => watchBox.querySelector(s);
  const video = $('video');
  const ui = $('.w-ui');
  const player = new shaka.Player(video);
  let rn = 0;
  player.getNetworkingEngine().registerRequestFilter((type, req) => {
    const u = req.uris && req.uris[0] || '';
    if (u.indexOf('googlevideo.com') < 0) return;
    const url = new URL(u);
    const range = req.headers.Range || req.headers.range;
    if (range) { url.searchParams.set('range', range.replace(/^bytes=/, '')); delete req.headers.Range; delete req.headers.range; }
    url.searchParams.set('rn', String(++rn));
    url.searchParams.set('alr', 'yes');
    req.uris = [url.toString()];
    // Enlaces del cliente Smart TV: por GET (la TV ya se identifica como TV)
    if (url.searchParams.get('c') === 'TVHTML5') { req.method = 'GET'; req.body = null; return; }
    req.method = 'POST';
    req.body = new Uint8Array([0x78, 0]).buffer;
  });
  player.configure({ streaming: { bufferingGoal: 30, bufferBehind: 20, rebufferingGoal: 2 }, abr: { enabled: true } });
  wp = { v, list, player, video, src: null, attempt: 0, startedAt: null, retried: 0, refreshes: 0, hideTimer: 0, subsOn: false, next: null, details: null, blocked: false };
  // El protector de pantalla del TV no aparece mientras el video avanza
  wp.releaseAwake = keepAwakeWhilePlaying(video);
  // Partes calladas por derechos de autor: se saltan solas; un mix largo así queda marcado
  const bufferedAhead = () => { const b = video.buffered; const t = video.currentTime; for (let i = 0; i < b.length; i++) if (b.start(i) <= t + 0.5 && b.end(i) >= t) return b.end(i) - t; return 0; };
  Audio.playback.playingId = v.id;
  Audio.playback.room = () => video.paused || video.ended || bufferedAhead() >= 20;
  wp.silence = watchSilence(video, {
    enabled: () => !!wp && wp.video === video && !!wp.src && !wp.src.live && !v.short,
    log: (m) => YT.debug.push('TV ' + m),
    onLongSilence: () => {
      if (!wp || wp.video !== video) return;
      if (!Audio.isCandidate({ ...v, seconds: video.duration, live: false, short: false })) return;
      Audio.markMuted(v.id);
      const n = $('.w-notice');
      n.textContent = 'Este video tiene partes calladas por derechos de autor. Se saltan solas, y ya no aparecerá en tus listas.';
      n.classList.remove('hidden');
      setTimeout(() => n.classList.add('hidden'), 10000);
    },
  });

  const show = () => {
    ui.classList.add('show');
    clearTimeout(wp.hideTimer);
    wp.hideTimer = setTimeout(() => { if (!video.paused && wp) ui.classList.remove('show'); }, 4000);
  };
  wp.show = show;
  const flash = (t) => { const f = $('.w-flash'); f.textContent = t; f.classList.remove('on'); void f.offsetWidth; f.classList.add('on'); };
  wp.flash = flash;
  wp.seek = (s) => { video.currentTime = Math.max(0, Math.min((video.duration || 0) - 1, video.currentTime + s)); flash(s < 0 ? '−10 s' : '+10 s'); show(); };
  wp.toggle = () => { if (video.paused) video.play(); else video.pause(); show(); };
  const setPlayIcon = () => { $('.play').innerHTML = icon(video.paused ? 'play' : 'pause', 60); };
  video.addEventListener('play', setPlayIcon);
  video.addEventListener('pause', () => { setPlayIcon(); ui.classList.add('show'); });
  video.addEventListener('waiting', () => watchBox.classList.add('loading'));
  video.addEventListener('playing', () => watchBox.classList.remove('loading'));
  video.addEventListener('timeupdate', () => {
    const d = video.duration || 0;
    $('.w-time').textContent = `${fmt(video.currentTime)} / ${fmt(d)}`;
    if (d) { const f = video.currentTime / d; $('.w-prog').style.width = f * 100 + '%'; $('.w-thumb').style.left = f * 100 + '%'; }
    if (video.buffered.length && d) $('.w-buf').style.width = (video.buffered.end(video.buffered.length - 1) / d) * 100 + '%';
    if (d && Math.floor(video.currentTime) % 5 === 0) savePosition(v.id, video.currentTime, d);
    if (wp && wp.startedAt == null && video.currentTime > 0) wp.startedAt = video.currentTime;
  });
  video.addEventListener('ended', () => { if (store.settings.autoplay && wp && wp.next) openWatch(wp.next, wp.list, true); });
  // Con restricción de edad no se puede ver: si llegó solo (reproducción automática), pasa al siguiente
  wp.skipBlocked = () => { if (wp && wp.v.id === v.id && wp.blocked && byAutoplay && wp.next) { const n = wp.next; setTimeout(() => { if (wp && wp.v.id === v.id) openWatch(n, wp.list, true); }, 2500); } };
  // ⏮ si ya avanzó unos segundos vuelve al inicio; si no, al video anterior. ⏭ el siguiente
  if (!trail.length || trail[trail.length - 1].id !== v.id) trail.push(v);
  if (trail.length > 30) trail.shift();
  wp.prev = () => {
    if (video.currentTime > 5 || trail.length < 2) { video.currentTime = 0; show(); return; }
    trail.pop(); openWatch(trail.pop(), wp.list);
  };
  wp.goNext = () => { if (wp.next) openWatch(wp.next, wp.list); else flash('Aún no hay siguiente'); };
  $('.prev').onclick = () => wp.prev();
  $('.next').onclick = () => wp.goNext();
  $('.back10').onclick = () => wp.seek(-10);
  $('.fwd10').onclick = () => wp.seek(10);
  $('.play').onclick = () => wp.toggle();
  const paintLike = () => $('.like').classList.toggle('on', isLiked(v.id));
  const paintSave = () => { const on = isLater(v.id); $('.save').classList.toggle('on', on); $('.save span').textContent = on ? 'Guardado' : 'Guardar'; };
  paintLike(); paintSave();
  $('.like').onclick = () => { const on = toggleLike(v); paintLike(); toast(on ? 'Agregado a Videos que me gustan' : 'Quitado'); };
  $('.save').onclick = () => { const on = toggleLater(v); paintSave(); toast(on ? 'Guardado en Ver más tarde' : 'Quitado de Ver más tarde'); };
  $('.cc').onclick = async () => {
    const caps = wp.src && wp.src.captions || [];
    if (!caps.length) { flash('Este video no tiene subtítulos'); return; }
    wp.subsOn = !wp.subsOn;
    if (wp.subsOn && !player.getTextTracks().length) {
      const pick = caps.slice().sort((a, b) => (a.lang.indexOf('es') === 0 ? 0 : 1) - (b.lang.indexOf('es') === 0 ? 0 : 1) || (a.auto ? 1 : 0) - (b.auto ? 1 : 0))[0];
      try { await player.addTextTrackAsync(await cleanVtt(pick.url), pick.lang, 'subtitles', 'text/vtt'); } catch (e) { wp.subsOn = false; flash('No se pudieron cargar'); return; }
    }
    const t = player.getTextTracks()[0]; if (t) player.selectTextTrack(t);
    player.setTextTrackVisibility(wp.subsOn);
    $('.cc').classList.toggle('on', wp.subsOn);
    flash(wp.subsOn ? 'Subtítulos activados' : 'Subtítulos desactivados');
  };

  async function load(attempt) {
    if (!wp || wp.v !== v) return;
    $('.w-error').classList.add('hidden');
    watchBox.classList.add('loading');
    const resume = video.currentTime || 0;
    try {
      const src = await YT.playable(v.id, v.seconds, attempt);
      if (!wp || wp.v !== v) return;
      wp.src = src;
      await player.unload();
      const q = store.settings.quality;
      await player.load(src.src, src.live ? undefined : (resume || position(v.id) || undefined));
      if (q !== 'auto') {
        const t = player.getVariantTracks().filter((x) => x.height && x.height <= +q).sort((a, b) => b.height - a.height)[0];
        if (t) { player.configure({ abr: { enabled: false } }); player.selectVariantTrack(t, true); }
      }
      const act = player.getVariantTracks().find((x) => x.active);
      $('.w-badge').textContent = act && act.height >= 2160 ? '4K' : act && act.height >= 720 ? 'HD' : '';
      video.play().catch(() => {});
      show();
    } catch (e) {
      if (!wp || wp.v !== v) return;
      const pos = wp.src && wp.src.pos != null ? wp.src.pos : attempt;
      if (e && e.code && pos + 1 < 5 && attempt < 4) { YT.debug.push(`TV shaka ${e.code} con ${wp.src && wp.src.client}`); wp.src = null; return load(pos + 1); }
      watchBox.classList.remove('loading');
      const err = $('.w-error');
      if (e && e.ageRestricted) {
        err.innerHTML = `<div><h2>No se puede ver este video</h2><p>${esc(e.message)}</p>${wp.next ? '<button class="f btn-red">Ver el siguiente</button>' : '<button class="f btn-red">Volver</button>'}</div>`;
        err.classList.remove('hidden');
        err.querySelector('button').onclick = () => (wp && wp.next ? openWatch(wp.next, wp.list) : back());
        setFocus(err.querySelector('button'));
        wp.blocked = true;
        wp.skipBlocked();
        return;
      }
      err.innerHTML = `<div><h2>No se pudo reproducir</h2><p>${esc(e && e.code ? 'Error del reproductor (' + e.code + ')' : (e && e.message || e))}</p><button class="f btn-red">Reintentar</button></div>`;
      err.classList.remove('hidden');
      err.querySelector('button').onclick = () => load(0);
      setFocus(err.querySelector('button'));
    }
  }
  player.addEventListener('error', (ev) => {
    if (!wp || !wp.src) return;
    const err = ev.detail || {};
    const status = err.data && err.data[1];
    YT.debug.push(`TV error ${err.code} con ${wp.src.client} (HTTP ${status})`);
    // YouTube dejó de aceptar el enlace a mitad del video (venció): se piden enlaces nuevos y se
    // sigue desde el mismo segundo, sin mostrar error
    if ((status === 401 || status === 403 || status === 410) && wp.refreshes < 4 && video.currentTime > 0) {
      wp.refreshes++;
      YT.debug.push('TV enlace vencido: se renueva');
      YT.forget(v.id);
      const same = wp.src.pos || 0;
      wp.src = null;
      load(same);
      return;
    }
    const ok = wp.startedAt != null && video.currentTime - wp.startedAt > 20;
    const pos = wp.src.pos || 0;
    wp.src = null;
    if (ok && wp.retried < 3) { wp.retried++; load(pos); } else if (pos + 1 < 5) load(pos + 1);
  });

  addHistory(v);
  setFocus($('.play'));
  load(0);

  // Detalles: canal, siguiente y relacionados
  try {
    const d = await YT.details(v.id);
    if (!wp || wp.v !== v) return;
    wp.details = d;
    const full = { ...v, title: d.title || v.title, channel: d.channel || v.channel, channelId: d.channelId || v.channelId, avatar: d.avatar || v.avatar, seconds: d.seconds || v.seconds };
    wp.v = full; Object.assign(v, full);
    addHistory(full);
    // Lo relacionado alimenta «Para ti» del Inicio («Porque escuchaste…»)
    addListening(full, d.related);
    const related = d.related.filter(visible);
    Audio.enqueue(related.slice(0, 10), true);
    const mins = full.seconds ? (full.seconds >= 3600 ? `${Math.floor(full.seconds / 3600)}h ${Math.floor((full.seconds % 3600) / 60)}min` : `${Math.max(1, Math.round(full.seconds / 60))} min`) : '';
    $('.w-sub').textContent = [full.channel, mins, d.year].filter(Boolean).join(' • ');
    const watched = new Set(store.history.slice(0, 50).map((x) => x.id));
    wp.next = related.find((r) => !watched.has(r.id) && homeReady(r)) || related.find((r) => homeReady(r)) || null;
    wp.skipBlocked();
    $('.next').classList.toggle('off', !wp.next);
    if (wp.next) {
      const n = $('.next-card'); n.classList.remove('hidden');
      n.querySelector('img').src = wp.next.thumb; n.querySelector('b').textContent = wp.next.title;
      n.onclick = () => openWatch(wp.next, related);
    }
    if (full.channelId) {
      const sb = $('.sub'); sb.classList.remove('hidden');
      const paint = () => { const on = isSub(full.channelId); sb.querySelector('span').textContent = on ? 'Suscrito' : 'Suscribirse'; sb.classList.toggle('on', on); };
      paint();
      sb.onclick = () => { const on = toggleSub({ id: full.channelId, name: full.channel, avatar: full.avatar }); paint(); toast(on ? 'Suscrito a ' + full.channel : 'Suscripción cancelada'); };
    }
    if (related.length) {
      const rel = $('.w-related'); rel.classList.remove('hidden');
      related.slice(0, 20).forEach((r) => rel.querySelector('.row-scroll').appendChild(card(r, related)));
    }
  } catch (e) {}
}

async function closeWatch(keep) {
  if (!wp) return;
  const w = wp; wp = null;
  clearTimeout(w.hideTimer);
  try { w.silence.stop(); w.releaseAwake(); } catch (e) {}
  if (Audio.playback.playingId === w.v.id) { Audio.playback.playingId = null; Audio.playback.room = () => true; }
  try { if (w.video.duration) savePosition(w.v.id, w.video.currentTime, w.video.duration); } catch (e) {}
  try { await w.player.destroy(); } catch (e) {}
  watchBox.innerHTML = '';
  if (keep) return;
  watchBox.classList.add('hidden');
  view.classList.remove('hidden');
  app.querySelector('.rail').classList.remove('hidden');
  setFocus(view.querySelector('.f') || app.querySelector('.nav.on'));
}

// ---------- Manejo de teclas ----------
document.addEventListener('keydown', (e) => {
  const k = e.keyCode;
  const inWatch = !!wp && !watchBox.classList.contains('hidden');
  if (k === KEY.BACK || k === KEY.ESC || (k === KEY.BACKSPACE && !(document.activeElement && document.activeElement.tagName === 'INPUT'))) {
    e.preventDefault();
    if (inWatch && wp.video && wp.ui !== null) { const ui = watchBox.querySelector('.w-ui'); if (ui && ui.classList.contains('show') && !wp.video.paused) { ui.classList.remove('show'); return; } }
    back();
    return;
  }
  if (inWatch) {
    const ui = watchBox.querySelector('.w-ui');
    if (k === KEY.PLAYPAUSE) { wp.toggle(); return; }
    if (k === KEY.PLAY) { wp.video.play(); return; }
    if (k === KEY.PAUSE) { wp.video.pause(); return; }
    if (k === KEY.PREV) { wp.prev(); return; }
    if (k === KEY.NEXT) { wp.goNext(); return; }
    if (k === KEY.REW) { wp.seek(-10); return; }
    if (k === KEY.FF) { wp.seek(10); return; }
    if (k === KEY.STOP) { back(); return; }
    // Con los controles ocultos: ← → adelantan/retroceden, cualquier otra tecla los muestra
    if (!ui.classList.contains('show') && watchBox.querySelector('.w-error').classList.contains('hidden')) {
      e.preventDefault();
      if (k === KEY.LEFT) wp.seek(-10);
      else if (k === KEY.RIGHT) wp.seek(10);
      else { wp.show(); setFocus(watchBox.querySelector('.play')); }
      return;
    }
    wp.show();
  }
  // En la caja de búsqueda ← → mueven el cursor; al llegar al borde salen de la caja (→ lleva a «Buscar por voz»)
  const inp = document.activeElement && document.activeElement.tagName === 'INPUT' ? document.activeElement : null;
  const atStart = inp && (inp.selectionStart || 0) === 0 && (inp.selectionEnd || 0) === 0;
  const atEnd = inp && (inp.selectionStart == null || inp.selectionStart >= inp.value.length);
  if (k === KEY.LEFT) { if (!inp || atStart) { e.preventDefault(); move('left'); } }
  else if (k === KEY.RIGHT) { if (!inp || atEnd) { e.preventDefault(); move('right'); } }
  else if (k === KEY.UP) { e.preventDefault(); move('up'); }
  else if (k === KEY.DOWN) { e.preventDefault(); move('down'); }
  else if (k === KEY.ENTER) {
    if (focused && focused.tagName === 'INPUT') return;
    e.preventDefault();
    if (focused) focused.click();
  }
});

// ---------- Arranque ----------
(async () => {
  document.documentElement.dataset.theme = 'dark';
  try { await YT.init(); } catch (e) { YT.debug.push('init: ' + (e && e.message)); }
  setTimeout(() => document.getElementById('splash').classList.add('hide'), 400);
  setTimeout(() => { const s = document.getElementById('splash'); if (s) s.remove(); }, 1200);
  go('home', {}, false);
  // Aviso de versión nueva con el motivo (los detalles están en Configuración)
  setTimeout(async () => { await checkTvUpdate(); if (tvUpdate) toast('Vidtube TV ' + tvUpdate.ver + ': ' + tvUpdate.reasons[0] + ' — mira Configuración'); }, 8000);
})();
