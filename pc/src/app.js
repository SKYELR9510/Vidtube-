// Vidtube para PC: interfaz (Inicio, Shorts, Suscripciones, Biblioteca, Buscar, Canal, Video, Configuración)
import * as YT from './yt.js';
import { icon } from './icons.js';
import { createPlayer } from './player.js';
import { tvRoutes } from './tvabierta.js';
import * as Panel from './panel.js';
import { seasonNow, looksLikeMusic } from './season.js';
import { setupVoiceSearch } from './voice.js';
import {
  store, onChange, addHistory, removeHistory, clearHistory, toggleLater, toggleLike, isLater, isLiked,
  isDisliked, toggleDislike, clearDislike, removeSearch,
  isSub, toggleSub, addSearch, setSettings, interests, position, savePosition, addListening, onHidden,
} from './store.js';
import * as Audio from './audiocheck.js';
import { isMix } from './homemix.js';
import { ForYouFeed, visible, homeReady, loadTrending, loadPopular, loadNew, loadShortsRow, SHORTS, splitSections } from './foryou.js';

const VERSION = new URLSearchParams(location.search).get('v') || 'dev';
const REPO = 'SKYELR9510/Vidtube-';
const app = document.getElementById('app');
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const el = (html) => { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstElementChild; };
const dot = (...p) => p.filter(Boolean).map(esc).join(' · ');
// Aviso abajo; con undo lleva «Deshacer» y dura un poco más (como en Android)
function toast(msg, undo) {
  document.querySelectorAll('.toast').forEach((x) => x.remove());
  const t = el(`<div class="toast" role="status">${esc(msg)}${undo ? '<button class="toast-undo">Deshacer</button>' : ''}</div>`);
  document.body.appendChild(t);
  const close = () => { t.classList.remove('on'); setTimeout(() => t.remove(), 300); };
  if (undo) t.querySelector('.toast-undo').onclick = () => { undo(); close(); };
  setTimeout(() => t.classList.add('on'));
  setTimeout(close, undo ? 4500 : 2200);
}
const applyTheme = () => document.documentElement.dataset.theme = store.settings.light ? 'light' : 'dark';
applyTheme();
onChange(applyTheme);

// ---------- Estructura ----------
app.innerHTML = `
  <aside class="side" aria-label="Navegación principal">
    <div class="side-logo"><img class="logo" alt="Vidtube"><img class="mark" src="assets/mark.png" alt="Vidtube"></div>
    <nav>
      <button data-go="home" title="Inicio">${icon('home')}<span>Inicio</span></button>
      <button data-go="shorts" title="Shorts">${icon('bolt')}<span>Shorts</span></button>
      <button data-go="explore" title="Explorar">${icon('compass')}<span>Explorar</span></button>
      <button data-go="tvabierta" title="TV abierta">${icon('tv')}<span>TV abierta</span></button>
      <button data-go="subs" title="Suscripciones">${icon('subs')}<span>Suscripciones</span></button>
      <button data-go="library" title="Biblioteca">${icon('bookmark')}<span>Biblioteca</span></button>
      <div class="side-sep"></div>
      <button data-go="settings" title="Configuración">${icon('settings')}<span>Configuración</span></button>
    </nav>
    <div class="side-subs"></div>
    <div class="side-promo"><img src="assets/mark.png" alt=""><b>Tu mundo de videos,</b><span>en un solo lugar</span></div>
  </aside>
  <div class="mainwrap">
    <header class="top">
      <button class="iconbtn menu-btn" title="Contraer o expandir el menú" aria-label="Contraer o expandir el menú">${icon('menu')}</button>
      <button class="iconbtn back" title="Atrás" aria-label="Atrás">${icon('back')}</button>
      <form class="searchbar" role="search">
        <span class="s-ic">${icon('search', 20)}</span>
        <input type="search" placeholder="Buscar videos, canales, música…" autocomplete="off" aria-label="Buscar">
        <button type="submit" class="s-go" title="Buscar" aria-label="Buscar"><span>Buscar</span>${icon('search', 20)}</button>
        <div class="suggest"></div>
      </form>
      <div class="top-right">
        <span class="update-pill"></span>
        <div class="prof">
          <button class="avatar-btn" title="Tu perfil" aria-label="Tu perfil" aria-haspopup="menu">${icon('person', 22)}</button>
          <div class="prof-menu" role="menu"></div>
        </div>
      </div>
    </header>
    <main id="view"></main>
  </div>`;
const view = document.getElementById('view');
const logoImgs = () => document.querySelectorAll('img.logo').forEach((i) => i.src = store.settings.light ? 'assets/wordmark_light.png' : 'assets/wordmark.png');
logoImgs(); onChange(logoImgs);

// Barra lateral contraíble (se recuerda en esta PC)
const SIDE_KEY = 'vt_side_collapsed';
const setCollapsed = (on) => { app.classList.toggle('collapsed', on); try { localStorage.setItem(SIDE_KEY, on ? '1' : ''); } catch {} };
setCollapsed((() => { try { return !!localStorage.getItem(SIDE_KEY); } catch { return false; } })());
app.querySelector('.menu-btn').onclick = () => setCollapsed(!app.classList.contains('collapsed'));

// Menú del perfil (datos reales guardados en esta PC)
const prof = app.querySelector('.prof');
const profMenu = prof.querySelector('.prof-menu');
function paintProf() {
  const s = store.settings;
  profMenu.innerHTML = `
    <div class="pm-head"><span class="avatar-btn sm">${icon('person', 20)}</span><div><b>Vidtube en esta PC</b><span>${store.subs.length} suscripciones · ${store.later.length} en Mi lista</span></div></div>
    <button role="menuitem" data-go="library">${icon('bookmark', 20)}<span>Biblioteca</span></button>
    <button role="menuitem" data-list="history">${icon('history', 20)}<span>Historial</span></button>
    <button role="menuitem" data-list="later">${icon('clock', 20)}<span>Mi lista</span></button>
    <button role="menuitem" data-go="subs">${icon('subs', 20)}<span>Suscripciones</span></button>
    <div class="pm-sep"></div>
    <button role="menuitem" data-theme>${icon('sun', 20)}<span>${s.light ? 'Usar tema oscuro' : 'Usar tema claro'}</span></button>
    <button role="menuitem" data-go="settings">${icon('settings', 20)}<span>Configuración</span></button>`;
}
prof.querySelector('.avatar-btn').onclick = () => { paintProf(); prof.classList.toggle('open'); profMenu.querySelector('button')?.focus(); };
profMenu.onclick = (e) => {
  const b = e.target.closest('button'); if (!b) return;
  prof.classList.remove('open');
  if (b.hasAttribute('data-theme')) { setSettings({ light: !store.settings.light }); if (current?.name === 'settings') go('settings', {}, false); return; }
  if (b.dataset.list) go('list', { kind: b.dataset.list, title: b.dataset.list === 'history' ? 'Historial' : 'Ver más tarde' });
  else if (b.dataset.go) { stack.length = 0; go(b.dataset.go, {}, false); }
};
document.addEventListener('mousedown', (e) => { if (!prof.contains(e.target)) prof.classList.remove('open'); });

// ---------- Navegación ----------
const stack = [];
/** Videos vistos en esta sesión, para el botón ⏮ del reproductor. */
const trail = [];
let current = null;
let cleanup = null;
async function go(name, params = {}, push = true) {
  closeMenu();
  if (cleanup) { const c = cleanup; cleanup = null; try { await c(name, params); } catch {} }
  // El reproductor flotante se cierra al abrir Shorts u otro video
  if (mini && (name === 'shorts' || (name === 'watch' && params.v?.id !== mini.video.id))) closeMini();
  if (push && current) stack.push(current);
  current = { name, params };
  document.querySelectorAll('.side nav button').forEach((b) => { const on = b.dataset.go === name; b.classList.toggle('on', on); on ? b.setAttribute('aria-current', 'page') : b.removeAttribute('aria-current'); });
  app.querySelector('.back').style.display = stack.length ? '' : 'none';
  view.scrollTop = 0;
  view.innerHTML = '';
  view.className = 'view-' + name;
  // Al ver un video la barra lateral se achica para que el reproductor sea más grande
  app.classList.toggle('compact', name === 'watch');
  const fn = routes[name];
  try { cleanup = (await fn(view, params)) || null; }
  catch (e) { view.innerHTML = errorBox(e, () => go(name, params, false)); bindRetry(() => go(name, params, false)); }
}
function back() { const prev = stack.pop(); if (prev) go(prev.name, prev.params, false); }
app.querySelector('.back').onclick = back;
window.addEventListener('mouseup', (e) => { if (e.button === 3) back(); });
app.querySelector('.side nav').addEventListener('click', (e) => {
  const b = e.target.closest('button[data-go]');
  if (b) { stack.length = 0; go(b.dataset.go, {}, false); }
});
const emptyBox = (ic, title, text = '', btn = '') => `<div class="empty"><div class="empty-ic">${icon(ic, 34)}</div><h3>${esc(title)}</h3>${text ? `<p>${esc(text)}</p>` : ''}${btn}</div>`;
/** Error con un título que dice qué pasó y una sola acción clara. */
const errorBox = (e) => {
  const msg = e?.message || String(e);
  const m = msg.toLowerCase();
  const title = /failed to fetch|network|enotfound|internet|conexi[oó]n|timed? ?out/.test(m) ? 'Sin conexión'
    : /bot|sign in|verific|captcha/.test(m) ? 'YouTube pide una pausa'
    : 'No se pudo cargar';
  return emptyBox('info', title, msg, `<button class="btn-red retry">${icon('refresh', 18)}<span>Reintentar</span></button>`);
};
const bindRetry = (fn) => view.querySelector('.retry')?.addEventListener('click', fn);
const loading = () => `<div class="loader"><div class="spinner"></div></div>`;
/** Esqueletos de carga (en lugar del círculo girando). */
const skCards = (n) => Array.from({ length: n }, () => '<div class="sk-card"><div class="sk sk-thumb"></div><div class="sk sk-line"></div><div class="sk sk-line short"></div></div>').join('');
const skeleton = (kind) => kind === 'home'
  ? `<div class="sk sk-hero"></div><div class="sk sk-h"></div><div class="sk-row">${skCards(5)}</div><div class="sk sk-h"></div><div class="sk-row">${skCards(5)}</div>`
  : `<div class="sk-grid">${skCards(8)}</div>`;

// ---------- Búsqueda (barra superior) ----------
const form = app.querySelector('.searchbar');
const input = form.querySelector('input');
const sug = form.querySelector('.suggest');
let sugTimer = 0;
form.onsubmit = (e) => { e.preventDefault(); const q = input.value.trim(); sug.classList.remove('open'); input.blur(); if (q) go('search', { q }); };
input.addEventListener('input', () => {
  clearTimeout(sugTimer);
  const q = input.value.trim();
  sugTimer = setTimeout(async () => {
    const list = q ? await YT.suggestions(q) : store.searches.slice(0, 8);
    renderSug(list, !q);
  }, 180);
});
input.addEventListener('focus', () => { if (!input.value.trim()) renderSug(store.searches.slice(0, 8), true); });
input.addEventListener('blur', () => setTimeout(() => sug.classList.remove('open'), 150));
function renderSug(list, recent) {
  // Las búsquedas recientes llevan ✕ para borrar solo esa
  sug.innerHTML = list.map((s) => `<div class="sug-row"><button type="button" data-q="${esc(s)}">${icon(recent ? 'history' : 'search', 18)}<span>${esc(s)}</span></button>${recent ? `<button type="button" class="sug-del" data-del="${esc(s)}" aria-label="Borrar ${esc(s)} de recientes">${icon('close', 16)}</button>` : ''}</div>`).join('');
  sug.classList.toggle('open', list.length > 0);
}
sug.addEventListener('mousedown', (e) => {
  const del = e.target.closest('button[data-del]');
  if (del) { e.preventDefault(); removeSearch(del.dataset.del); renderSug(store.searches.slice(0, 8), true); return; }
  const b = e.target.closest('button[data-q]');
  if (b) { e.preventDefault(); input.value = b.dataset.q; form.requestSubmit(); }
});
// Micrófono: lo que dices se busca al instante
setupVoiceSearch(form, (q) => { input.value = q; sug.classList.remove('open'); input.blur(); go('search', { q }); });

// ---------- Tarjetas ----------
/** Progreso guardado de un video (para "Continuar viendo" y la barra roja de las tarjetas). */
function progressOf(v) {
  const pos = position(v.id);
  const d = v.seconds;
  if (!pos || !d || v.live) return null;
  return { pct: Math.min(100, Math.max(2, (pos / d) * 100)), left: Math.max(0, d - pos) };
}
const leftText = (sec) => sec >= 3600 ? `Quedan ${Math.floor(sec / 3600)} h ${Math.round((sec % 3600) / 60)} min` : `Quedan ${Math.max(1, Math.round(sec / 60))} min`;
function card(v, opts = {}) {
  const pr = v.short ? null : progressOf(v);
  const c = el(`
    <div class="card ${v.short ? 'card-short' : ''} ${opts.resume ? 'card-resume' : ''} ${isMix(v) ? 'card-mix' : ''}" data-vid="${esc(v.id)}" tabindex="0" role="link" aria-label="${esc(v.title)}">
      ${isMix(v) ? mixLayers(v) : ''}
      <div class="thumb">
        <img loading="lazy" decoding="async" src="${esc(v.thumb)}" alt="">
        ${opts.resume ? `<span class="play-ov">${icon('play', 30)}</span>` : ''}
        ${isMix(v) ? `<span class="mix-badge">${icon('mix', 14)}Mix</span>` : ''}
        ${v.live ? '<span class="dur live"><i></i>EN VIVO</span>' : v.duration ? `<span class="dur">${esc(v.duration)}</span>` : ''}
        ${pr ? `<div class="prog"><i style="width:${pr.pct.toFixed(1)}%"></i></div>` : ''}
      </div>
      <div class="meta">
        ${opts.noAvatar || v.short || opts.resume ? '' : `<div class="avatar" data-ch="${esc(v.channelId)}">${v.avatar ? `<img src="${esc(v.avatar)}" alt="">` : esc((v.channel || '?').slice(0, 1))}</div>`}
        <div class="txt">
          <div class="title">${esc(v.title)}</div>
          ${v.short ? `<div class="sub">${esc(v.views)}</div>`
            : opts.resume && pr ? `<div class="sub ch" data-ch="${esc(v.channelId)}">${esc(v.channel)}</div><div class="sub resume-sub"><b>${Math.round(pr.pct)}%</b> · ${leftText(pr.left)}</div>`
            : `<div class="sub ch" data-ch="${esc(v.channelId)}">${esc(v.channel)}</div><div class="sub">${dot(v.views, v.published)}</div>`}
        </div>
        ${v.short ? '' : `<button class="iconbtn kebab" title="Más acciones" aria-label="Más acciones" aria-haspopup="menu">${icon('dots', 20)}</button>`}
      </div>
    </div>`);
  c.addEventListener('click', (e) => {
    const k = e.target.closest('.kebab');
    if (k) { e.stopPropagation(); openMenu(k, v, opts, c); return; }
    const ch = e.target.closest('[data-ch]');
    if (ch && ch.dataset.ch) { e.stopPropagation(); go('channel', { id: ch.dataset.ch }); return; }
    if (v.short) go('shorts', { start: v, list: opts.list }); else go('watch', { v });
  });
  c.addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.target === c) c.click(); });
  // Si el mouse se queda un momento sobre el video, se prepara su ficha: al hacer clic abre casi al instante
  if (!v.short && !v.live) {
    let t = 0;
    c.addEventListener('mouseenter', () => { t = setTimeout(() => YT.warm(v.id), 350); });
    c.addEventListener('mouseleave', () => clearTimeout(t));
  }
  const img = c.querySelector('.thumb img');
  const shown = () => img.classList.add('ok');
  if (img.complete) shown(); else { img.addEventListener('load', shown, { once: true }); img.addEventListener('error', shown, { once: true }); }
  return c;
}

/**
 * Mixes y conciertos largos: pila con momentos del mismo video asomando detrás (las imágenes que
 * YouTube saca de su mitad y de su final), como en Android.
 */
function mixLayers(v) {
  const id = encodeURIComponent(v.id);
  return `<div class="mix-layers" aria-hidden="true"><i style="background-image:url('https://i.ytimg.com/vi/${id}/hq3.jpg')"></i><i style="background-image:url('https://i.ytimg.com/vi/${id}/hq2.jpg')"></i></div>`;
}
// Un video que deja de poder mostrarse (restricción de edad o partes calladas por derechos) sale
// de todo lo que está en pantalla, sin recargar
onHidden((id) => document.querySelectorAll(`[data-vid="${CSS.escape(id)}"]`).forEach((n) => n.remove()));

// Menú contextual de las tarjetas (⋮)
let menuEl = null;
function closeMenu() { menuEl?.remove(); menuEl = null; }
function openMenu(anchor, v, opts, cardEl) {
  if (menuEl && menuEl.dataset.id === v.id) { closeMenu(); return; }
  closeMenu();
  const items = [
    ['later', isLater(v.id) ? 'Quitar de Mi lista' : 'Guardar en Mi lista', isLater(v.id) ? 'playlistCheck' : 'playlistAdd'],
    ['like', isLiked(v.id) ? 'Quitar de Videos que me gustan' : 'Agregar a Videos que me gustan', 'thumbUp'],
    v.channelId && ['channel', 'Ir al canal', 'subs'],
    ['copy', 'Copiar enlace', 'share'],
    opts.onRemove && ['remove', 'Quitar de esta lista', 'trash'],
  ].filter(Boolean);
  const m = el(`<div class="ctx" role="menu">${items.map(([k, l, ic]) => `<button role="menuitem" data-k="${k}">${icon(ic, 20)}<span>${esc(l)}</span></button>`).join('')}</div>`);
  m.dataset.id = v.id;
  document.body.appendChild(m);
  const r = anchor.getBoundingClientRect();
  m.style.left = Math.max(8, Math.min(innerWidth - m.offsetWidth - 8, r.right - m.offsetWidth)) + 'px';
  m.style.top = (r.bottom + m.offsetHeight + 8 > innerHeight ? Math.max(8, r.top - m.offsetHeight - 4) : r.bottom + 4) + 'px';
  m.addEventListener('click', (e) => {
    const b = e.target.closest('button'); if (!b) return;
    closeMenu();
    const k = b.dataset.k;
    if (k === 'later') toast(toggleLater(v) ? 'Guardado en Mi lista' : 'Quitado de Mi lista');
    else if (k === 'like') toast(toggleLike(v) ? 'Agregado a Videos que me gustan' : 'Quitado de Videos que me gustan');
    else if (k === 'channel') go('channel', { id: v.channelId });
    else if (k === 'copy') { navigator.clipboard.writeText('https://youtu.be/' + v.id); toast('Enlace copiado'); }
    else if (k === 'remove') { opts.onRemove(); cardEl.remove(); }
  });
  m.addEventListener('keydown', (e) => {
    const bs = [...m.querySelectorAll('button')]; const i = bs.indexOf(document.activeElement);
    if (e.key === 'ArrowDown') { e.preventDefault(); bs[(i + 1) % bs.length].focus(); }
    if (e.key === 'ArrowUp') { e.preventDefault(); bs[(i - 1 + bs.length) % bs.length].focus(); }
  });
  menuEl = m;
  m._top = view.scrollTop;
  m.querySelector('button').focus({ preventScroll: true });
}
document.addEventListener('mousedown', (e) => { if (menuEl && !menuEl.contains(e.target) && !e.target.closest('.kebab')) closeMenu(); });
document.addEventListener('keydown', (e) => { if (e.key === 'Escape') { closeMenu(); prof.classList.remove('open'); } });
view.addEventListener('scroll', () => { if (menuEl && Math.abs(view.scrollTop - menuEl._top) > 40) closeMenu(); }, { passive: true });

function grid(videos, opts) {
  const g = el(`<div class="grid ${opts?.short ? 'grid-short' : ''}"></div>`);
  videos = videos.filter(visible);
  videos.forEach((v) => g.appendChild(card(v, { ...opts, list: videos })));
  return g;
}
/** Lista infinita: carga más al bajar. */
function infinite(container, page, opts) {
  const g = grid(page.videos, opts);
  container.appendChild(g);
  let more = page.more;
  const sentinel = el('<div class="sentinel"></div>');
  container.appendChild(sentinel);
  const seen = new Set(page.videos.map((v) => v.id));
  let busy = false;
  const io = new IntersectionObserver(async (ents) => {
    if (!ents[0].isIntersecting || busy || !more) return;
    busy = true;
    sentinel.innerHTML = `<div class="sk-grid">${skCards(4)}</div>`;
    try {
      const p = await more();
      p.videos.filter((v) => !seen.has(v.id) && visible(v)).forEach((v) => { seen.add(v.id); g.appendChild(card(v, opts)); });
      more = p.more;
    } catch { more = null; }
    sentinel.innerHTML = '';
    busy = false;
  }, { root: view, rootMargin: '600px' });
  io.observe(sentinel);
  return () => io.disconnect();
}
function chips(list, selected, onPick) {
  const row = el('<div class="chips" role="tablist"></div>');
  list.forEach(([id, label, ic]) => {
    const b = el(`<button class="chip ${id === selected ? 'on' : ''}" role="tab" aria-selected="${id === selected}">${ic ? icon(ic, 18) : ''}<span>${esc(label)}</span></button>`);
    b.onclick = () => onPick(id);
    row.appendChild(b);
  });
  return row;
}
const section = (title, onMore, sub) => {
  const s = el(`<div class="section"><div class="sec-t"><h2>${esc(title)}</h2>${sub ? `<span>${esc(sub)}</span>` : ''}</div>${onMore ? `<button class="more">Ver todo ${icon('chevron', 18)}</button>` : ''}</div>`);
  if (onMore) s.querySelector('.more').onclick = onMore;
  return s;
};
/** Fila horizontal con flechas para desplazarse. */
function shelf(videos, opts = {}) {
  const wrap = el(`<div class="shelf-wrap at-start"><button class="sh-nav prev" aria-label="Anterior">${icon('first', 28)}</button><div class="shelf ${opts.cls || ''}"></div><button class="sh-nav next" aria-label="Siguiente">${icon('chevron', 28)}</button></div>`);
  const row = wrap.querySelector('.shelf');
  videos = videos.filter(visible);
  videos.forEach((v) => row.appendChild(card(v, { ...opts, list: videos })));
  const upd = () => { wrap.classList.toggle('at-start', row.scrollLeft < 8); wrap.classList.toggle('at-end', row.scrollLeft + row.clientWidth >= row.scrollWidth - 8); };
  row.addEventListener('scroll', upd, { passive: true });
  requestAnimationFrame(upd);
  wrap.querySelector('.prev').onclick = () => row.scrollBy({ left: -row.clientWidth * 0.85, behavior: 'smooth' });
  wrap.querySelector('.next').onclick = () => row.scrollBy({ left: row.clientWidth * 0.85, behavior: 'smooth' });
  return wrap;
}
/** Banner cinematográfico: destacados que pasan solos cada 3 segundos (se detiene al pasar el mouse). */
function hero(list) {
  const items = list.slice(0, 5);
  const h = el(`<div class="hero" aria-roledescription="carrusel">${items.map((v, i) => `
      <div class="hero-slide ${i === 0 ? 'on' : ''}">
        <img src="${esc(v.thumb.replace(/hq720|hqdefault|mqdefault/, 'maxresdefault'))}" alt="">
        <div class="hero-shade"></div>
        <div class="hero-info">
          ${v.live ? '<span class="live-badge"><i></i>EN VIVO</span>' : '<span class="hero-kicker">Destacado</span>'}
          <h1>${esc(v.title)}</h1>
          <div class="hero-ch">${v.avatar ? `<img src="${esc(v.avatar)}" alt="">` : ''}<b>${esc(v.channel)}</b></div>
          <p>${dot(v.views, v.published, v.live ? '' : v.duration)}</p>
          <div class="hero-btns">
            <button class="btn-red big play">${icon('play', 24)} Reproducir</button>
            <button class="btn-glass save">${icon(isLater(v.id) ? 'check' : 'plus', 22)} <span>${isLater(v.id) ? 'En Mi lista' : 'Mi lista'}</span></button>
          </div>
        </div>
      </div>`).join('')}
      <div class="hero-dots">${items.map((_, i) => `<button class="${i === 0 ? 'on' : ''}" data-i="${i}" aria-label="Destacado ${i + 1}"></button>`).join('')}</div>
    </div>`);
  const slides = [...h.querySelectorAll('.hero-slide')];
  const dots = [...h.querySelectorAll('.hero-dots button')];
  slides.forEach((sl, i) => {
    const v = items[i];
    sl.querySelector('.play').onclick = () => go('watch', { v });
    sl.querySelector('img').onclick = () => go('watch', { v });
    sl.querySelector('img').addEventListener('error', (e) => { if (e.target.src !== v.thumb) e.target.src = v.thumb; }, { once: true });
    sl.querySelector('.save').onclick = (e) => {
      const on = toggleLater(v);
      e.currentTarget.innerHTML = `${icon(on ? 'check' : 'plus', 22)} <span>${on ? 'En Mi lista' : 'Mi lista'}</span>`;
      toast(on ? 'Guardado en Mi lista' : 'Quitado de Mi lista');
    };
  });
  let cur = 0;
  let paused = false;
  const show = (i) => {
    cur = (i + items.length) % items.length;
    slides.forEach((sl, k) => sl.classList.toggle('on', k === cur));
    dots.forEach((d, k) => d.classList.toggle('on', k === cur));
  };
  dots.forEach((d) => (d.onclick = () => show(+d.dataset.i)));
  h.addEventListener('mouseenter', () => (paused = true));
  h.addEventListener('mouseleave', () => (paused = false));
  h.addEventListener('focusin', () => (paused = true));
  h.addEventListener('focusout', () => (paused = false));
  const timer = setInterval(() => {
    if (!document.body.contains(h)) { clearInterval(timer); return; }
    if (!paused && items.length > 1) show(cur + 1);
  }, 3000);
  return h;
}

// ---------- Contenido del Inicio ----------
// Cada categoría usa la búsqueda real de YouTube
const CATS = [
  ['todo', 'Todo', 'apps'], ['peliculas', 'Películas', 'movie'], ['series', 'Series', 'tv'],
  ['musica', 'Música', 'music'], ['conciertos', 'Conciertos', 'mic'], ['deportes', 'Deportes', 'sports'],
  ['noticias', 'Noticias', 'news'], ['videojuegos', 'Videojuegos', 'game'], ['infantil', 'Infantil', 'kids'],
  ['tecnologia', 'Tecnología', 'tech'], ['envivo', 'En vivo', 'live'], ['podcasts', 'Podcasts', 'mic'],
];
const DISCOVER = [
  ['peliculas', 'Películas', 'movie', '#7a1020'], ['series', 'Series', 'tv', '#3b2a8a'],
  ['musica', 'Música', 'music', '#8a1f6e'], ['deportes', 'Deportes', 'sports', '#16704a'],
  ['infantil', 'Infantil', 'kids', '#a8611a'], ['tecnologia', 'Tecnología', 'tech', '#1a5f8a'],
];
const catLabel = (cat) => CATS.find((c) => c[0] === cat)?.[1] || cat;
function catChips(cat) {
  const row = chips(CATS, cat, (c) => go('home', { cat: c }, false));
  row.classList.add('cat-chips');
  const more = el(`<button class="chip chip-more">${icon('compass', 18)}<span>Más categorías</span></button>`);
  more.onclick = () => go('explore');
  row.appendChild(more);
  return row;
}
function discover() {
  const box = el(`<div><div class="section"><div class="sec-t"><h2>Descubre</h2><span>Explora por categoría</span></div><button class="more">Ver todo ${icon('chevron', 18)}</button></div><div class="discover"></div></div>`);
  box.querySelector('.more').onclick = () => go('explore');
  const g = box.querySelector('.discover');
  DISCOVER.forEach(([q, label, ic, c]) => {
    const t = el(`<button class="disc" style="--c:${c}"><span class="disc-ic">${icon(ic, 64)}</span><b>${esc(label)}</b><small>Explorar ${icon('chevron', 16)}</small></button>`);
    t.onclick = () => go('home', { cat: q }, false);
    g.appendChild(t);
  });
  return box;
}
const interleave = (lists) => {
  const out = []; const seen = new Set();
  const q = lists.map((l) => [...l]);
  while (q.some((l) => l.length)) q.forEach((l) => { const v = l.shift(); if (v && !seen.has(v.id)) { seen.add(v.id); out.push(v); } });
  return out;
};
async function loadHome(cat) {
  const watched = new Set(store.history.map((v) => v.id));
  if (cat !== 'todo') return YT.category(cat);
  // Todo = tus temas + lo nuevo de tus suscripciones + algo de música y tendencias
  const topics = interests(3);
  const base = topics.length ? topics : ['música 2026', 'cumbia', 'reggaeton'];
  const subs = store.subs.slice(0, 6);
  const errs = [];
  const fail = (e) => { errs.push(e && e.message || String(e)); YT.debug.push('Inicio: ' + (e && e.message || e)); return []; };
  // Cada parte tiene un tiempo máximo: si algo tarda, se muestra lo que ya llegó.
  // Las tendencias son relleno: se espera menos por ellas que por lo tuyo.
  const jobs = [
    ...base.map((q) => YT.withTimeout(YT.search(q, { uploadDate: 'month' }).then((p) => p.videos).catch(fail), 7000, [])),
    YT.withTimeout(YT.search('tendencias perú').then((p) => p.videos).catch(fail), 3500, []),
    ...subs.map((c) => YT.withTimeout(YT.channelLatest(c.id, 4), 6000, [])),
  ];
  const lists = await Promise.all(jobs);
  const recent = interleave(lists.slice(lists.length - subs.length)).filter((v) => !v.short);
  const mixed = interleave(lists).filter((v) => !watched.has(v.id));
  if (!mixed.length) throw new Error('No se pudo cargar el Inicio.' + (errs.length ? ' Motivo: ' + errs[0] : ' Revisa tu conexión.'));
  return { videos: mixed, recent, more: () => YT.search(base[0]).then((p) => ({ videos: p.videos, more: p.more })) };
}

// ---------- Inicio completo: piezas de las secciones nuevas ----------
/** Top 10: número grande con borde junto a cada tarjeta. */
function rankShelf(videos) {
  const wrap = shelf([], { cls: 'shelf-rank' });
  const row = wrap.querySelector('.shelf');
  videos.forEach((v, i) => {
    const it = el(`<div class="rank-item"><span class="rank-n" aria-hidden="true">${i + 1}</span></div>`);
    it.appendChild(card(v, { list: videos, noAvatar: true }));
    row.appendChild(it);
  });
  return wrap;
}
/** Canales de TV abierta para «En vivo ahora»: favoritos y nacionales primero; se ocultan los que no tienen señal. */
async function homeTvRow() {
  if (!Panel.hasPanel()) return null;
  let list = Panel.cachedChannels();
  if (!list || !list.length) list = await Panel.channels();
  if (!list.length) return null;
  let favs; try { favs = new Set(JSON.parse(localStorage.getItem('vt_tv_favs') || '[]')); } catch { favs = new Set(); }
  const pick = [...list].sort((a, b) => (favs.has(b.name) - favs.has(a.name)) || (b.national - a.national)).slice(0, 12);
  const row = el('<div class="home-tv" role="list" aria-label="Canales de TV abierta"></div>');
  pick.forEach((c) => {
    const b = el(`<button class="home-tvc" role="listitem" aria-label="${esc(c.name)}">
        <span class="home-tvc-img">${c.cover ? `<img class="cov" src="${esc(c.cover)}" alt="" loading="lazy">` : c.logo ? `<img src="${esc(c.logo)}" alt="" loading="lazy">` : `<b>${esc(c.name.slice(0, 2).toUpperCase())}</b>`}</span>
        <span class="home-tvc-n">${esc(c.name)}</span><small>${esc(c.category)}</small></button>`);
    b.onclick = () => go('tvplay', { ch: c });
    row.appendChild(b);
    // Se revisa la señal de los que se muestran: sin señal, se ocultan; con señal, «EN VIVO»
    if (c.url) Panel.isUp(c.url, 8000).then((up) => {
      if (!up) b.remove();
      else b.querySelector('.home-tvc-img').insertAdjacentHTML('beforeend', '<span class="tv-live">EN VIVO</span>');
    }).catch(() => {});
  });
  return row;
}
// ---------- Nuevo Inicio («Todo») ----------
/**
 * «Todo» del Inicio, como en Android: Seguir viendo, «Para ti» como carrusel infinito según lo que
 * escuchas, y debajo Tendencias, Populares y Nuevos lanzamientos, cada uno con su fila de videos y
 * de Shorts. Cada sección se pide recién cuando llegas a ella (así el Inicio abre rápido).
 */
function homeTodo(body) {
  const offs = [];
  // Para quien recién empieza: el Inicio se irá ajustando a sus gustos
  if (!store.subs.length && store.history.length < 3) {
    body.appendChild(el(`<div class="home-tip card-bg">${icon('sparkle', 22)}<div><b>Tu Inicio aprende de ti</b><span>Mira algunos videos y suscríbete a canales: el Inicio se irá ajustando a tus gustos.</span></div></div>`));
  }
  const cont = store.history.filter((x) => !x.short && progressOf(x) && visible(x)).slice(0, 12);
  if (cont.length) {
    body.appendChild(section('Seguir viendo', () => go('list', { kind: 'history', title: 'Historial' })));
    body.appendChild(shelf(cont, { resume: true, cls: 'shelf-cont' }));
  }
  body.appendChild(section('Para ti', null, 'Según lo que escuchas'));
  const car = forYouCarousel();
  body.appendChild(car.el);
  offs.push(car.stop);

  // Lo que ya está al comienzo de «Para ti» no se repite en Tendencias (se espera a que cargue, como máximo 8 s)
  const topReady = YT.withTimeout(car.feed.ready, 8000, null);
  let topIds = null;
  const top = () => topIds || (topIds = new Set(car.feed.items.slice(0, 10).map((p) => p.video.id)));
  const io = new IntersectionObserver((ents) => ents.forEach((e) => { if (e.isIntersecting) { io.unobserve(e.target); e.target._load(); } }), { root: view, rootMargin: '400px' });
  offs.push(() => io.disconnect());
  /** Bloque que se arma recién al llegar a él. fill(box, holder) devuelve una promesa: false = no hay nada (se quita). */
  const block = (key, title, sub, onMore, fill, sk = 5) => {
    const box = el(`<div class="home-sec" data-sec="${key}"></div>`);
    box.appendChild(section(title, onMore, sub));
    const holder = el(`<div class="sk-row">${skCards(sk)}</div>`);
    box.appendChild(holder);
    body.appendChild(box);
    box._load = () => Promise.resolve().then(() => fill(box, holder)).then((ok) => { if (ok === false) box.remove(); }).catch(() => box.remove());
    io.observe(box);
    return box;
  };
  // Tendencias: las 10 primeras van al Top 10 y la fila Tendencias sigue con las demás
  let trendP = null;
  const trendSplit = () => trendP || (trendP = topReady.then(() => loadTrending()).then((t) => {
    const all = splitSections({ trend: t.videos }, top(), 25).trend;
    return all.length >= 13 ? { top10: all.slice(0, 10), rest: all.slice(10) } : { top10: [], rest: all };
  }));
  const shortsUnder = (box, key) => loadShortsRow(key).then((list) => {
    if (list.length < 2) return;
    box.appendChild(el(`<div class="section sub-sec"><div class="sec-t"><h2>${esc(SHORTS[key].title)}</h2></div></div>`));
    box.appendChild(shelf(list.slice(0, 15), { short: true, cls: 'shelf-shorts' }));
  }).catch(() => {});
  const mainSec = (key, title, sub, load) => block(key, title, sub, () => go('more', { cat: 'sec:' + key, title }), (box, holder) => {
    shortsUnder(box, key);
    return topReady.then(load).then((list) => {
      if (!list.length) { if (box.querySelector('.shelf-shorts')) { holder.remove(); return true; } return false; }
      holder.replaceWith(shelf(list));
      return true;
    });
  });

  // Novedades de tus canales
  if (store.subs.length) {
    block('subs', 'Novedades de tus canales', 'Lo último de los canales que sigues', () => go('subs'), async (box, holder) => {
      const subs = store.subs.slice(0, 12);
      const av = el('<div class="home-avs"></div>');
      subs.forEach((c) => {
        const b = el(`<button class="home-av" title="${esc(c.name)}"><span>${c.avatar ? `<img src="${esc(c.avatar)}" alt="" loading="lazy">` : esc((c.name || '?').slice(0, 1))}</span><small>${esc(c.name)}</small></button>`);
        b.onclick = () => go('channel', { id: c.id });
        av.appendChild(b);
      });
      holder.before(av);
      const lists = await Promise.all(subs.map((c) => YT.withTimeout(YT.channelLatest(c.id, 3), 6000, [])));
      const list = interleave(lists).filter((v) => !v.short && !v.live && visible(v)).slice(0, 15);
      if (list.length) holder.replaceWith(shelf(list)); else holder.remove();
      return true;
    });
  }
  /** Fila simple de videos (grupo 2): load() da la lista; vacía = no se muestra. */
  const videoBlock = (key, title, sub, onMore, load) => block(key, title, sub, onMore, (box, holder) => load().then((list) => {
    list = (list || []).filter((v) => !v.short && visible(v)).slice(0, 15);
    if (!list.length) return false;
    holder.replaceWith(shelf(list));
    return true;
  }));
  const freshOrSearch = (q) => YT.withTimeout(YT.search(q, { uploadDate: 'month' }).then((p) => p.videos), 9000, [])
    .then((l) => (l.length >= 8 ? l : YT.withTimeout(YT.search(q).then((p) => p.videos), 9000, l)));
  // Fila de temporada (Navidad, Año Nuevo, Fiestas Patrias…)
  const season = seasonNow();
  if (season) videoBlock('season', season.title, season.sub, () => go('search', { q: season.q }), () => freshOrSearch(season.q));
  // Top 10 de hoy (estilo ranking)
  block('top10', 'Top 10 en Perú hoy', 'Lo que más se está viendo', null, (box, holder) => trendSplit().then(({ top10 }) => {
    if (!top10.length) return false;
    holder.replaceWith(rankShelf(top10));
    return true;
  }));
  mainSec('trend', 'Tendencias', 'Lo que está sonando ahora', () => trendSplit().then((t) => t.rest));
  // En vivo ahora: tu TV abierta y los directos del momento
  block('live', 'En vivo ahora', 'Tu TV abierta y directos de este momento', () => go('home', { cat: 'envivo' }, false), async (box, holder) => {
    const tv = await homeTvRow().catch(() => null);
    if (tv) holder.before(tv);
    const lists = await Promise.all([
      Promise.all(store.subs.slice(0, 12).map((c) => YT.withTimeout(YT.channelLatest(c.id, 3), 6000, []))).then((l) => l.flat().filter((v) => v.live)),
      YT.withTimeout(YT.category('envivo').then((p) => p.videos), 9000, []),
    ]);
    const list = interleave(lists).filter((v) => v.live && visible(v)).slice(0, 15);
    if (list.length) holder.replaceWith(shelf(list)); else holder.remove();
    return !!(tv || list.length);
  });
  // Películas y series completas (sin tráileres)
  block('movies', 'Películas y series', 'Completas, para ver ahora', () => go('home', { cat: 'peliculas' }, false), async (box, holder) => {
    const [m, s] = await Promise.all([
      YT.withTimeout(YT.category('peliculas').then((p) => p.videos), 10000, []),
      YT.withTimeout(YT.category('series').then((p) => p.videos), 10000, []),
    ]);
    const list = interleave([m, s]).filter(visible).slice(0, 15);
    if (!list.length) return false;
    holder.replaceWith(shelf(list));
    return true;
  });
  // Música para ti: lo que escuchaste y lo más sonado en Perú
  block('music', 'Música para ti', 'Lo que escuchas y lo más sonado', () => go('home', { cat: 'musica' }, false), async (box, holder) => {
    const again = [];
    const seen = new Set();
    store.history.forEach((v) => { if (again.length < 15 && !seen.has(v.id) && looksLikeMusic(v, isMix) && visible(v)) { seen.add(v.id); again.push(v); } });
    if (again.length) {
      holder.before(el(`<div class="section sub-sec"><div class="sec-t"><h2>Escuchar de nuevo</h2></div></div>`));
      holder.before(shelf(again));
    }
    const top = await YT.withTimeout(YT.category('musica').then((p) => p.videos), 10000, []);
    const list = top.filter((v) => !v.short && visible(v)).slice(0, 15);
    if (list.length) {
      holder.before(el(`<div class="section sub-sec"><div class="sec-t"><h2>Lo más sonado en Perú</h2></div></div>`));
      holder.replaceWith(shelf(list));
    } else holder.remove();
    return !!(again.length || list.length);
  });
  mainSec('popular', 'Populares', 'Lo más visto del mes', () => Promise.all([trendSplit().catch(() => ({ top10: [], rest: [] })), loadPopular()])
    .then(([t, p]) => splitSections({ trend: [...t.top10, ...t.rest], popular: p.videos }, top()).popular));
  // Porque te gusta…: tus 2 temas o canales más fuertes
  interests(2).forEach((q, i) => videoBlock('like' + i, `Porque te gusta «${q.length > 28 ? q.slice(0, 27) + '…' : q}»`, 'Más de lo que buscas y ves', () => go('search', { q }), () => freshOrSearch(q)));
  mainSec('new', 'Nuevos lanzamientos', 'Lo que salió en los últimos días', () => Promise.all([trendSplit().catch(() => ({ top10: [], rest: [] })), loadPopular().catch(() => ({ videos: [] })), loadNew()])
    .then(([t, p, n]) => splitSections({ trend: [...t.top10, ...t.rest], popular: p.videos, new: n.videos }, top()).new));
  // Noticias de hoy
  videoBlock('news', 'Noticias de hoy', 'Lo último de los noticieros', () => go('home', { cat: 'noticias' }, false),
    () => YT.withTimeout(YT.category('noticias').then((p) => p.videos), 10000, []));
  // Lo guardaste para después (Mi lista)
  const later = store.later.filter((x) => !x.short && visible(x) && (progressOf(x)?.pct || 0) < 95).slice(0, 15);
  if (later.length) {
    body.appendChild(section('Lo guardaste para después', () => go('list', { kind: 'later', title: 'Mi lista (Ver más tarde)' }), 'Tu lista de Ver más tarde'));
    body.appendChild(shelf(later));
  }
  // Tendencias se adelanta un poco después de «Para ti» (es lo primero que verás al bajar)
  const pre = setTimeout(() => { loadTrending().catch(() => {}); }, 1200);
  offs.push(() => clearTimeout(pre));
  return () => offs.forEach((f) => f());
}

/**
 * Carrusel «Para ti»: tarjetas grandes que no se acaban. Estilo Expo: la del centro grande y a
 * color; las de los lados más chicas y en gris. Se desliza con la rueda, las flechas o el teclado.
 */
function forYouCarousel() {
  const wrap = el(`<div class="py-wrap at-start">
      <button class="sh-nav prev" aria-label="Anterior">${icon('first', 28)}</button>
      <div class="py" role="list" aria-label="Para ti"><div class="py-card py-sk"></div><div class="py-card py-sk"></div><div class="py-card py-sk"></div></div>
      <button class="sh-nav next" aria-label="Siguiente">${icon('chevron', 28)}</button>
    </div>`);
  const row = wrap.querySelector('.py');
  const nodes = new Map();
  let first = true;
  const feed = new ForYouFeed((items) => render(items));
  const node = (p) => {
    const v = p.video;
    let n = nodes.get(v.id);
    if (n) return n;
    const meta = dot(v.channel, v.views, v.published, v.live ? '' : v.duration);
    n = el(`<div class="py-card ${isMix(v) ? 'py-mix' : ''}" role="listitem" tabindex="0" data-vid="${esc(v.id)}" aria-label="${esc(v.title)}">
        <img class="py-img" src="${esc(v.thumb)}" alt="" decoding="async">
        <img class="py-gray" src="${esc(v.thumb)}" alt="" decoding="async">
        <div class="py-dim"></div><div class="py-shade"></div>
        ${isMix(v) ? `<span class="mix-badge">${icon('mix', 14)}Mix</span>` : ''}
        ${v.duration && !v.live ? `<span class="dur">${esc(v.duration)}</span>` : ''}
        <div class="py-info">
          <div class="py-why">${icon('sparkle', 14)}<span>${esc(p.reason)}</span></div>
          <div class="py-title">${esc(v.title)}</div>
          <div class="py-meta" data-ch="${esc(v.channelId)}">${meta}</div>
        </div>
        <button class="iconbtn kebab py-kebab" title="Más acciones" aria-label="Más acciones" aria-haspopup="menu">${icon('dots', 20)}</button>
      </div>`);
    n.addEventListener('click', (e) => {
      const k = e.target.closest('.kebab');
      if (k) { e.stopPropagation(); openMenu(k, v, {}, n); return; }
      const ch = e.target.closest('[data-ch]');
      if (ch && ch.dataset.ch) { e.stopPropagation(); go('channel', { id: ch.dataset.ch }); return; }
      // Una tarjeta de un lado primero pasa al centro; la del centro se reproduce
      if (centered() !== n) { center(n); return; }
      go('watch', { v });
    });
    n.addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.target === n) go('watch', { v }); });
    n.querySelector('.py-img').addEventListener('error', function () { if (!this.src.includes('hqdefault')) { this.src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; n.querySelector('.py-gray').src = this.src; } }, { once: true });
    // Si el mouse se queda un momento, se prepara su ficha (al hacer clic abre casi al instante)
    let t = 0;
    n.addEventListener('mouseenter', () => { t = setTimeout(() => YT.warm(v.id), 350); });
    n.addEventListener('mouseleave', () => clearTimeout(t));
    nodes.set(v.id, n);
    return n;
  };
  const cards = () => [...row.querySelectorAll('.py-card[data-vid]')];
  const centered = () => {
    const mid = row.scrollLeft + row.clientWidth / 2;
    let best = null; let bd = Infinity;
    for (const c of cards()) { const d = Math.abs(c.offsetLeft + c.offsetWidth / 2 - mid); if (d < bd) { bd = d; best = c; } }
    return best;
  };
  const center = (c, smooth = true) => {
    if (!c) return;
    row.scrollTo({ left: c.offsetLeft + c.offsetWidth / 2 - row.clientWidth / 2, behavior: smooth ? 'smooth' : 'auto' });
  };
  // Estilo Expo: cada tarjeta encoge y se vuelve gris según cuánto se aleja del centro
  let raf = 0;
  const paint = () => {
    raf = 0;
    const mid = row.scrollLeft + row.clientWidth / 2;
    const list = cards();
    let ci = 0; let bd = Infinity;
    list.forEach((c, i) => {
      const w = c.offsetWidth + 14;
      const off = (c.offsetLeft + c.offsetWidth / 2 - mid) / w;
      if (Math.abs(off) < bd) { bd = Math.abs(off); ci = i; }
      if (Math.abs(off) > 2.5) return;
      const f = Math.max(-1, Math.min(1, off));
      c.style.setProperty('--f', f.toFixed(3));
      c.style.setProperty('--af', Math.abs(f).toFixed(3));
    });
    feed.position = ci;
    wrap.classList.toggle('at-start', row.scrollLeft < 8);
    wrap.classList.toggle('at-end', row.scrollLeft + row.clientWidth >= row.scrollWidth - 8);
    // Cerca del final llegan más: el carrusel no se acaba
    if (list.length && ci >= list.length - 4) feed.loadMore();
  };
  const schedule = () => { if (!raf) raf = requestAnimationFrame(paint); };
  row.addEventListener('scroll', schedule, { passive: true });
  addEventListener('resize', schedule);
  // La rueda del mouse (vertical) también pasa las tarjetas cuando el puntero está sobre el carrusel
  row.addEventListener('wheel', (e) => {
    if (Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
    const c = centered(); if (!c) return;
    const now = Date.now(); if (now < (row._lock || 0)) { e.preventDefault(); return; }
    const list = cards(); const i = list.indexOf(c) + (e.deltaY > 0 ? 1 : -1);
    if (i < 0 || i >= list.length) return;
    e.preventDefault(); row._lock = now + 350; center(list[i]);
  }, { passive: false });
  const step = (d) => { const list = cards(); const i = list.indexOf(centered()) + d; if (list[i]) center(list[i]); };
  wrap.querySelector('.prev').onclick = () => step(-1);
  wrap.querySelector('.next').onclick = () => step(1);
  row.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowRight') { e.preventDefault(); step(1); setTimeout(() => centered()?.focus({ preventScroll: true }), 350); }
    if (e.key === 'ArrowLeft') { e.preventDefault(); step(-1); setTimeout(() => centered()?.focus({ preventScroll: true }), 350); }
  });

  function render(items) {
    if (!items.length) {
      if (feed.error && !feed.loading) {
        row.innerHTML = '';
        const box = el(errorBox(new Error(feed.error)));
        box.querySelector('.retry').onclick = () => feed.start();
        row.appendChild(box);
      }
      return;
    }
    const keep = first ? null : centered();
    const keepId = keep && keep.dataset.vid;
    const before = keep ? keep.offsetLeft - row.scrollLeft : 0;
    row.querySelectorAll('.py-sk, .empty').forEach((x) => x.remove());
    const ids = new Set(items.map((p) => p.video.id));
    for (const [id, n] of nodes) if (!ids.has(id)) { n.remove(); nodes.delete(id); }
    // Se reutilizan las tarjetas que ya estaban (solo se crean las nuevas)
    let prev = null;
    for (const p of items) {
      const n = node(p);
      const want = prev ? prev.nextSibling : row.firstChild;
      if (want !== n) row.insertBefore(n, want);
      prev = n;
    }
    let sk = row.querySelector('.py-more');
    if (feed.loading && !sk) row.appendChild(el('<div class="py-card py-sk py-more"></div>'));
    else if (!feed.loading && sk) sk.remove();
    if (first) { first = false; requestAnimationFrame(() => { center(row.querySelector('.py-card[data-vid]'), false); paint(); }); return; }
    // La tarjeta que estabas viendo se queda en su lugar aunque entren videos antes o después
    if (keepId && nodes.get(keepId)) row.scrollLeft = nodes.get(keepId).offsetLeft - before;
    schedule();
  }
  feed.start();
  return { el: wrap, feed, stop: () => { feed.destroy(); removeEventListener('resize', schedule); } };
}

const routes = {
  async home(v, { cat = 'todo' }) {
    v.appendChild(catChips(cat));
    if (cat === 'todo') { const body = el('<div class="home"></div>'); v.appendChild(body); return homeTodo(body); }
    const body = el(`<div class="home">${skeleton('home')}</div>`);
    v.appendChild(body);
    const p = await loadHome(cat);
    body.innerHTML = '';
    const vids = p.videos;
    if (vids.length < 12) return infinite(body, p);
    body.appendChild(hero(vids.slice(0, 5)));
    const title = 'Lo más visto · ' + catLabel(cat);
    body.appendChild(section(title, () => go('more', { cat, title })));
    body.appendChild(shelf(vids.slice(5, 13)));
    body.appendChild(section('Más de ' + catLabel(cat)));
    return infinite(body, { videos: vids.slice(13), more: p.more });
  },

  async more(v, { cat, title }) {
    v.appendChild(el(`<h1 class="page-title">${esc(title)}</h1>`));
    const body = el(`<div>${skeleton('grid')}</div>`);
    v.appendChild(body);
    const sec = { 'sec:trend': loadTrending, 'sec:popular': loadPopular, 'sec:new': loadNew }[cat];
    if (sec) { const p = await sec(); body.innerHTML = ''; return infinite(body, { videos: p.videos, more: null }); }
    if (cat !== 'todo') { const p = await YT.category(cat); body.innerHTML = ''; return infinite(body, p); }
    const queries = ['música 2026', 'videojuegos', 'tendencias perú', 'podcast', 'deportes resumen'];
    const lists = await Promise.all(queries.map((q) => YT.search(q).catch(() => ({ videos: [] }))));
    body.innerHTML = '';
    return infinite(body, { videos: interleave(lists.map((l) => l.videos)), more: lists[0].more });
  },

  async search(v, { q, f = {} }) {
    input.value = q;
    addSearch(q);
    v.appendChild(el(`<h1 class="page-title">Resultados para “${esc(q)}”</h1>`));
    // Filtros: tipo, duración y fecha (los aplica YouTube, no se filtra después)
    const opt = (val, label, cur) => `<option value="${val}" ${cur === val ? 'selected' : ''}>${label}</option>`;
    const bar = el(`<div class="filters" role="group" aria-label="Filtros de búsqueda">
      <select data-k="type" aria-label="Tipo" class="${f.type ? 'on' : ''}">${opt('', 'Tipo: todo', f.type)}${opt('video', 'Videos', f.type)}${opt('shorts', 'Shorts', f.type)}${opt('channel', 'Canales', f.type)}</select>
      <select data-k="duration" aria-label="Duración" class="${f.duration ? 'on' : ''}">${opt('', 'Duración: cualquiera', f.duration)}${opt('short', 'Menos de 4 min', f.duration)}${opt('medium', '4 a 20 min', f.duration)}${opt('long', 'Más de 20 min', f.duration)}</select>
      <select data-k="date" aria-label="Fecha" class="${f.date ? 'on' : ''}">${opt('', 'Fecha: cualquiera', f.date)}${opt('today', 'Hoy', f.date)}${opt('week', 'Esta semana', f.date)}${opt('month', 'Este mes', f.date)}${opt('year', 'Este año', f.date)}</select>
      ${f.type || f.duration || f.date ? '<button class="pill clear-f">Quitar filtros</button>' : ''}
    </div>`);
    bar.querySelectorAll('select').forEach((s) => s.onchange = () => go('search', { q, f: { ...f, [s.dataset.k]: s.value || undefined } }, false));
    bar.querySelector('.clear-f')?.addEventListener('click', () => go('search', { q }, false));
    v.appendChild(bar);
    const body = el(`<div>${skeleton('grid')}</div>`);
    v.appendChild(body);
    const p = await YT.searchAll(q, f);
    body.innerHTML = '';
    if (p.channels.length) {
      const row = el('<div class="ch-results"></div>');
      p.channels.slice(0, 3).forEach((c) => {
        const r = el(`<div class="ch-result"><div class="avatar big">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div><div><b>${esc(c.name)}</b><span>${esc(c.subs)}</span></div></div>`);
        r.onclick = () => go('channel', { id: c.id });
        row.appendChild(r);
      });
      body.appendChild(row);
    }
    if (!p.videos.length) { body.appendChild(el(emptyBox('search', 'Sin resultados', 'Prueba con otras palabras.'))); return; }
    return infinite(body, p);
  },

  async explore(v) {
    v.appendChild(section('Explorar categorías'));
    const cats = [
      ['Películas', '#peliculas', 'movie', '#7A1F2B', '#2A0A10'],
      ['Series', '#series', 'tv', '#3b2a8a', '#120b33'],
      ['Conciertos', '#conciertos', 'mic', '#8a1f6e', '#2b0a22'],
      ['En vivo ahora', '#envivo', 'live', '#b0101f', '#3a050b'],
      ['Podcasts', '#podcasts', 'mic', '#4a4f5a', '#15171b'],
      ['Videojuegos', '#videojuegos', 'game', '#2346B8', '#0B1640'],
      ['Música', '#musica', 'music', '#8E2DC6', '#2B0B42'],
      ['Deportes', '#deportes', 'sports', '#1F8A4C', '#0A2E19'],
      ['Noticias', '#noticias', 'news', '#B5462A', '#3A130A'],
      ['Infantil', '#infantil', 'kids', '#E0912B', '#4A2A06'],
      ['Ciencia y tecnología', 'ciencia y tecnología', 'science', '#1B8FA6', '#06303A'],
      ['Viajes y estilo de vida', 'viajes vlog', 'travel', '#2B6FD6', '#0A2450'],
      ['Comida y recetas', 'recetas fáciles', 'food', '#C7502A', '#43160A'],
      ['TV abierta', '@tvabierta', 'tv', '#D92E48', '#3a050b'],
    ];
    const g = el('<div class="cats"></div>');
    cats.forEach(([label, q, ic, a]) => {
      // Tarjeta neutra: el color de la categoría queda solo en el ícono (como en Android)
      const t = el(`<button class="cat" style="--cat:${a}">${icon(ic, 34)}<span>${esc(label)}</span></button>`);
      t.onclick = () => (q === '@tvabierta' ? go('tvabierta') : q.startsWith('#') ? go('home', { cat: q.slice(1) }) : go('search', { q }));
      g.appendChild(t);
    });
    v.appendChild(g);
  },

  async watch(v, { v: video, auto: byAutoplay }) {
    v.innerHTML = `
      <div class="watch">
        <div class="watch-main">
          <div class="player-host"></div>
          <div class="w-info">${loading()}</div>
        </div>
        <aside class="watch-side"><div class="autoplay-row"></div><div class="related"></div></aside>
      </div>`;
    const info = v.querySelector('.w-info');
    let details = null;
    let nextVideo = null;
    let full = video;
    let p, popts;
    if (mini && mini.video.id === video.id) {
      ({ p, popts } = takeMini());
      v.querySelector('.player-host').appendChild(p.root);
    } else {
      popts = {};
      p = createPlayer(v.querySelector('.player-host'), popts);
      p.load(video.id, video);
    }
    popts.onClose = () => back();
    popts.onTitle = () => info.querySelector('.desc')?.classList.add('open');
    popts.onEnded = () => { if (store.settings.autoplay && nextVideo) go('watch', { v: nextVideo, auto: true }, false); };
    // Con restricción de edad no se puede ver: si llegó solo (reproducción automática), pasa al siguiente
    let blocked = false;
    const skipBlocked = () => { if (blocked && byAutoplay && nextVideo) setTimeout(() => { if (current?.params?.v?.id === video.id) go('watch', { v: nextVideo, auto: true }, false); }, 2500); };
    popts.onUnplayable = () => { blocked = true; skipBlocked(); };
    // Anterior / siguiente en el reproductor
    if (trail[trail.length - 1]?.id !== video.id) trail.push(video);
    if (trail.length > 30) trail.shift();
    popts.onPrev = trail.length > 1 ? () => { trail.pop(); go('watch', { v: trail.pop() }, false); } : null;
    popts.onNext = () => { if (nextVideo) go('watch', { v: nextVideo }, false); };
    p.setNav?.({ next: false });
    // Al salir mientras se reproduce, el video sigue en el reproductor flotante
    const leave = (next) => {
      if (next !== 'watch' && next !== 'shorts' && !p.video.paused && !p.video.ended && !document.fullscreenElement) return toMini(p, popts, full);
      return p.destroy();
    };
    addHistory(video);
    try {
      details = await YT.details(video.id);
    } catch (e) {
      info.innerHTML = `<h1 class="w-title">${esc(video.title)}</h1><p class="muted">No se pudieron cargar los detalles: ${esc(e.message)}</p>`;
      return leave;
    }
    full = { ...video, title: details.title || video.title, channel: details.channel || video.channel, channelId: details.channelId || video.channelId, avatar: details.avatar || video.avatar, seconds: details.seconds || video.seconds };
    addHistory(full);
    // Lo relacionado alimenta «Para ti» del Inicio («Porque escuchaste…»)
    addListening(full, details.related);
    // Mixes con partes calladas por derechos y videos con restricción de edad no aparecen;
    // los mixes largos de «A continuación» se revisan primero
    const related = details.related.filter(visible);
    Audio.enqueue(related.slice(0, 10), true);
    const watched = new Set(store.history.slice(0, 50).map((x) => x.id));
    nextVideo = related.find((r) => !watched.has(r.id) && homeReady(r)) || related.find((r) => homeReady(r)) || null;
    p.setNav?.({ next: !!nextVideo });
    skipBlocked();

    const likes = details.likes >= 0 ? Intl.NumberFormat('es', { notation: 'compact' }).format(details.likes + (isLiked(video.id) ? 1 : 0)) : '';
    info.innerHTML = `
      <h1 class="w-title">${esc(full.title)}</h1>
      <div class="w-bar">
        <div class="w-channel">
          <div class="avatar big" data-ch="${esc(full.channelId)}">${full.avatar ? `<img src="${esc(full.avatar)}" alt="">` : ''}</div>
          <div class="w-chname" data-ch="${esc(full.channelId)}"><b>${esc(full.channel)}</b><span>${esc(details.subs)}</span></div>
          <button class="btn-red sub"></button>
        </div>
        <div class="w-actions">
          <div class="pill likes"><button class="like">${icon('thumbUp', 20)}<span>${likes}</span></button><i></i><button class="dislike">${icon('thumbDown', 20)}</button></div>
          <button class="pill share">${icon('share', 20)}<span>Compartir</span></button>
          <button class="pill save">${icon('playlistAdd', 20)}<span>Agregar a lista</span></button>
        </div>
      </div>
      <div class="desc card-bg"><b>${dot(details.views, details.published)}</b><div class="desc-text">${esc(details.description)}</div><button class="desc-more" aria-expanded="false">...más</button></div>
      <div class="comments"><h3>Comentarios</h3><div class="c-list">${loading()}</div></div>`;
    const $ = (s) => info.querySelector(s);
    info.querySelectorAll('[data-ch]').forEach((x) => x.onclick = () => full.channelId && go('channel', { id: full.channelId }));
    const subBtn = $('.sub');
    const paintSub = () => { const on = isSub(full.channelId); subBtn.textContent = on ? 'Suscrito' : 'Suscribirse'; subBtn.classList.toggle('subbed', on); };
    paintSub();
    subBtn.onclick = () => { if (!full.channelId) return; const on = toggleSub({ id: full.channelId, name: full.channel, avatar: full.avatar }); paintSub(); toast(on ? 'Suscrito a ' + full.channel : 'Suscripción cancelada'); };
    const paintLike = () => { $('.like').classList.toggle('on', isLiked(video.id)); };
    paintLike();
    const paintDislike = () => { $('.dislike').classList.toggle('on', isDisliked(video.id)); };
    paintDislike();
    $('.like').onclick = () => {
      const on = toggleLike(full); if (on) clearDislike(video.id); paintLike(); paintDislike();
      toast(on ? 'Agregado a Videos que me gustan' : 'Quitado de Videos que me gustan', () => { toggleLike(full); paintLike(); });
    };
    $('.dislike').onclick = () => { toggleDislike(full); paintLike(); paintDislike(); };
    $('.share').onclick = () => { navigator.clipboard.writeText('https://youtu.be/' + video.id); toast('Enlace copiado'); };
    const paintSave = () => { const on = isLater(video.id); $('.save').innerHTML = `${icon(on ? 'playlistCheck' : 'playlistAdd', 20)}<span>${on ? 'En tu lista' : 'Agregar a lista'}</span>`; $('.save').classList.toggle('on', on); };
    paintSave();
    $('.save').onclick = () => { const on = toggleLater(full); paintSave(); toast(on ? 'Agregado a Ver más tarde' : 'Quitado de Ver más tarde', () => { toggleLater(full); paintSave(); }); };
    $('.desc-more').onclick = (e) => {
      const open = $('.desc').classList.toggle('open');
      e.currentTarget.textContent = open ? 'Mostrar menos' : '...más';
      e.currentTarget.setAttribute('aria-expanded', open);
    };

    // Modo cine (pantalla completa): título, canal • duración • año, botones y "Siguiente"
    const mins = full.seconds ? (full.seconds >= 3600 ? `${Math.floor(full.seconds / 3600)}h ${Math.floor((full.seconds % 3600) / 60)}min` : `${Math.max(1, Math.round(full.seconds / 60))} min`) : '';
    const cineActions = el(`<div class="cine-row">
      <div class="pill glassy likes"><button class="like">${icon('thumbUp', 22)}<span>${likes}</span></button><i></i><button class="dislike">${icon('thumbDown', 22)}</button></div>
      <button class="pill glassy share">${icon('share', 22)}<span>Compartir</span></button>
      <button class="pill glassy save">${icon('playlistAdd', 22)}<span>Agregar a lista</span></button>
      <div class="vp-grow"></div>
      ${nextVideo ? `<button class="next-card"><img src="${esc(nextVideo.thumb)}"><div><small>Siguiente:</small><b>${esc(nextVideo.title)}</b></div><i></i>${icon('play', 30)}</button>` : ''}
    </div>`);
    cineActions.querySelector('.like').onclick = () => $('.like').click();
    cineActions.querySelector('.dislike').onclick = () => $('.dislike').click();
    cineActions.querySelector('.share').onclick = () => $('.share').click();
    cineActions.querySelector('.save').onclick = () => { $('.save').click(); cineActions.querySelector('.save').innerHTML = $('.save').innerHTML; };
    cineActions.querySelector('.next-card')?.addEventListener('click', () => go('watch', { v: nextVideo }, false));
    p.setCinema({ title: full.title, subtitle: [full.channel, mins, details.year].filter(Boolean).join(' • '), actions: cineActions });

    // Columna derecha: siguiente + relacionados
    const auto = v.querySelector('.autoplay-row');
    const paintAuto = () => {
      auto.innerHTML = `<div><b>Reproducción automática</b><span>${store.settings.autoplay && nextVideo ? 'A continuación: ' + esc(nextVideo.title) : store.settings.autoplay ? '' : 'Desactivada'}</span></div><label class="switch"><input type="checkbox" ${store.settings.autoplay ? 'checked' : ''}><i></i></label>`;
      auto.querySelector('input').onchange = (e) => { setSettings({ autoplay: e.target.checked }); paintAuto(); };
    };
    paintAuto();
    const rel = v.querySelector('.related');
    related.forEach((r) => {
      // Fila enfocable con Tab y abrible con Enter o Espacio (antes solo con el mouse)
      const row = el(`<div class="rel" role="link" tabindex="0" data-vid="${esc(r.id)}"><div class="thumb"><img loading="lazy" src="${esc(r.thumb)}">${r.duration ? `<span class="dur">${esc(r.duration)}</span>` : ''}</div><div class="txt"><div class="title">${esc(r.title)}</div><div class="sub">${esc(r.channel)}</div><div class="sub">${dot(r.views, r.published)}</div></div></div>`);
      row.onclick = () => go('watch', { v: r }, false);
      row.onkeydown = (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); row.click(); } };
      rel.appendChild(row);
    });

    // Comentarios: después de que el video arranque (o a los 3 s), para no competir con él por la conexión
    const started = new Promise((res) => {
      if (!p.video.paused && p.video.readyState >= 3) return res();
      p.video.addEventListener('playing', res, { once: true });
      setTimeout(res, 3000);
    });
    started.then(() => YT.comments(video.id)).then((c) => {
      const box = $('.c-list');
      if (!box) return;
      info.querySelector('.comments h3').textContent = 'Comentarios' + (c.count ? ' · ' + c.count.replace(/comentarios?/i, '').trim() : '');
      box.innerHTML = c.list.length ? c.list.slice(0, 40).map((x) => `
        <div class="cm"><div class="avatar">${x.avatar ? `<img src="${esc(x.avatar)}">` : ''}</div>
        <div><b>${esc(x.author)}</b> <span class="muted">${esc(x.date)}</span><p>${esc(x.text)}</p>${x.likes ? `<span class="muted">${icon('thumbUp', 14)} ${esc(x.likes)}</span>` : ''}</div></div>`).join('')
        : '<p class="muted">No hay comentarios.</p>';
    });
    return leave;
  },

  async shorts(v, { start, list }) {
    v.innerHTML = `<div class="shorts"><div class="short-stage"><div class="player-host"></div>
      <div class="short-info"></div>
      <div class="short-actions">
        <button class="sa like">${icon('thumbUp', 26)}<span>Me gusta</span></button>
        <button class="sa share">${icon('share', 26)}<span>Compartir</span></button>
        <button class="sa save">${icon('playlistAdd', 26)}<span>Guardar</span></button>
      </div></div>
      <div class="short-nav"><button class="glass up" title="Anterior (↑)">${icon('down', 30)}</button><button class="glass dn" title="Siguiente (↓)">${icon('down', 30)}</button></div></div>`;
    let items = list && list.length ? list.filter((x) => x.short && visible(x)) : [];
    if (start && !items.some((x) => x.id === start.id)) items.unshift(start);
    let idx = Math.max(0, items.findIndex((x) => x.id === start?.id));
    const topics = [...interests(4), 'música', 'humor', 'fútbol', 'baile', 'recetas', 'viral'];
    let round = 0;
    const loadMore = async () => {
      const q = topics[round++ % topics.length];
      const more = await YT.shorts(q).catch((e) => { YT.debug.push('shorts ' + q + ': ' + e.message); return []; });
      const seen = new Set(items.map((x) => x.id));
      items.push(...more.filter((x) => !seen.has(x.id) && visible(x)).sort(() => Math.random() - 0.5));
    };
    // Probamos varios temas hasta encontrar Shorts
    for (let tries = 0; !items.length && tries < 5; tries++) { v.querySelector('.short-info').innerHTML = loading(); await loadMore(); }
    if (!items.length) throw new Error('No se encontraron Shorts. Revisa tu conexión y toca Reintentar.');
    const p = createPlayer(v.querySelector('.player-host'), { vertical: true, loop: true, onClose: () => back() });
    const infoBox = v.querySelector('.short-info');
    const show = async () => {
      const s = items[idx];
      p.load(s.id, s);
      addHistory(s);
      infoBox.innerHTML = `<b>${esc(s.title)}</b><span>${esc(s.views)}</span>`;
      v.querySelector('.like').classList.toggle('on', isLiked(s.id));
      v.querySelector('.save').classList.toggle('on', isLater(s.id));
      if (idx >= items.length - 3) loadMore();
      YT.details(s.id).then((d) => {
        if (items[idx]?.id !== s.id) return;
        s.channel = d.channel; s.channelId = d.channelId; s.avatar = d.avatar;
        infoBox.innerHTML = `<div class="short-ch" data-ch="${esc(d.channelId)}"><div class="avatar">${d.avatar ? `<img src="${esc(d.avatar)}">` : ''}</div><b>${esc(d.channel)}</b></div><b>${esc(s.title)}</b><span>${esc(s.views || d.views)}</span>`;
        infoBox.querySelector('[data-ch]').onclick = () => go('channel', { id: d.channelId });
      }).catch(() => {});
    };
    const step = (d) => { const n = idx + d; if (n < 0 || n >= items.length) return; idx = n; show(); };
    v.querySelector('.up').onclick = () => step(-1);
    v.querySelector('.dn').onclick = () => step(1);
    v.querySelector('.like').onclick = (e) => { const on = toggleLike(items[idx]); e.currentTarget.classList.toggle('on', on); };
    v.querySelector('.save').onclick = (e) => { const on = toggleLater(items[idx]); e.currentTarget.classList.toggle('on', on); toast(on ? 'Guardado en Ver más tarde' : 'Quitado'); };
    v.querySelector('.share').onclick = () => { navigator.clipboard.writeText('https://youtube.com/shorts/' + items[idx].id); toast('Enlace copiado'); };
    let wheelLock = 0;
    const onWheel = (e) => { if (Date.now() < wheelLock) return; wheelLock = Date.now() + 600; step(e.deltaY > 0 ? 1 : -1); };
    const onKey = (e) => { if (e.key === 'ArrowDown') { e.preventDefault(); step(1); } if (e.key === 'ArrowUp') { e.preventDefault(); step(-1); } };
    v.querySelector('.short-stage').addEventListener('wheel', onWheel, { passive: true });
    document.addEventListener('keydown', onKey);
    show();
    return () => { document.removeEventListener('keydown', onKey); return p.destroy(); };
  },

  async subs(v) {
    const subs = store.subs;
    v.appendChild(el('<h1 class="page-title">Suscripciones</h1>'));
    if (!subs.length) { v.appendChild(el(emptyBox('subs', 'Aún no tienes suscripciones', 'Entra a un canal y toca Suscribirse para ver aquí sus videos nuevos.', '<button class="btn-red go-explore">Explorar</button>'))); v.querySelector('.go-explore').onclick = () => go('explore'); return; }
    const row = el('<div class="sub-row"></div>');
    subs.forEach((c) => {
      const b = el(`<button class="sub-ch"><div class="avatar big">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div><span>${esc(c.name)}</span></button>`);
      b.onclick = () => go('channel', { id: c.id });
      row.appendChild(b);
    });
    v.appendChild(row);
    const body = el(`<div>${skeleton('grid')}</div>`);
    v.appendChild(body);
    // Un canal lento no detiene a los demás
    const lists = await Promise.all(subs.slice(0, 20).map((c) => YT.withTimeout(YT.channelLatest(c.id, 8), 6000, [])));
    body.innerHTML = '';
    const vids = interleave(lists);
    if (!vids.length) { body.appendChild(el(emptyBox('subs', 'Sin videos nuevos'))); return; }
    body.appendChild(grid(vids));
  },

  async library(v) {
    v.appendChild(el('<h1 class="page-title">Biblioteca</h1>'));
    const lists = [
      ['history', 'Historial', 'history', store.history],
      ['later', 'Mi lista (Ver más tarde)', 'clock', store.later],
      ['liked', 'Videos que me gustan', 'thumbUp', store.liked],
    ];
    const menu = el('<div class="lib-menu"></div>');
    lists.forEach(([k, label, ic, list]) => {
      const b = el(`<button class="lib-item card-bg"><span class="tile">${icon(ic, 24)}</span><div><b>${label}</b><span>${list.length} videos</span></div>${icon('chevron', 22)}</button>`);
      b.onclick = () => go('list', { kind: k, title: label });
      menu.appendChild(b);
    });
    v.appendChild(menu);
    if (store.history.length) {
      v.appendChild(section('Historial', () => go('list', { kind: 'history', title: 'Historial' })));
      v.appendChild(shelf(store.history.slice(0, 16)));
    }
    if (store.later.length) {
      v.appendChild(section('Ver más tarde', () => go('list', { kind: 'later', title: 'Ver más tarde' })));
      v.appendChild(shelf(store.later.slice(0, 16)));
    }
  },

  async list(v, { kind, title }) {
    v.appendChild(el(`<h1 class="page-title">${esc(title)}</h1>`));
    const list = store[kind] || [];
    if (!list.length) { v.appendChild(el(emptyBox(kind === 'history' ? 'history' : kind === 'later' ? 'clock' : 'thumbUp', 'No hay videos aquí', kind === 'later' ? 'Usa “Mi lista” o el menú ⋮ de una tarjeta para guardar videos.' : ''))); return; }
    const remove = { history: (x) => removeHistory(x.id), later: (x) => toggleLater(x), liked: (x) => toggleLike(x) }[kind];
    const g = el('<div class="grid"></div>');
    list.forEach((x) => g.appendChild(card(x, { onRemove: () => remove(x) })));
    v.appendChild(g);
  },

  async channel(v, { id }) {
    v.innerHTML = loading();
    const c = await YT.channel(id);
    v.innerHTML = '';
    const head = el(`
      <div class="channel-head">
        ${c.banner ? `<img class="banner" src="${esc(c.banner)}">` : ''}
        <div class="ch-row">
          <div class="ring"><div class="avatar huge">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div></div>
          <div class="ch-text"><h1>${esc(c.name)}</h1><span>${esc(c.subs)}</span><p>${esc(c.description).slice(0, 220)}</p></div>
          <button class="btn-red sub"></button>
        </div>
      </div>`);
    const subBtn = head.querySelector('.sub');
    const paint = () => { const on = isSub(id); subBtn.textContent = on ? 'Suscrito' : 'Suscribirse'; subBtn.classList.toggle('subbed', on); };
    paint();
    subBtn.onclick = () => { const on = toggleSub({ id, name: c.name, avatar: c.avatar }); paint(); toast(on ? 'Suscrito a ' + c.name : 'Suscripción cancelada'); };
    v.appendChild(head);
    const body = el('<div></div>');
    let stop = null;
    const show = async (tab) => {
      if (stop) stop();
      tabs.replaceWith(tabs = chips([['videos', 'Videos'], ['shorts', 'Shorts']], tab, show));
      body.innerHTML = '';
      if (tab === 'videos') {
        const vids = c.videos.map((x) => ({ ...x, channel: x.channel || c.name, channelId: id, avatar: x.avatar || c.avatar }));
        stop = infinite(body, { videos: vids, more: c.more }, { noAvatar: true });
      } else {
        body.innerHTML = loading();
        const s = await c.getShorts();
        body.innerHTML = '';
        body.appendChild(s.length ? grid(s, { short: true }) : el('<div class="empty"><h3>Este canal no tiene Shorts</h3></div>'));
      }
    };
    let tabs = chips([['videos', 'Videos'], ['shorts', 'Shorts']], 'videos', show);
    v.appendChild(tabs);
    v.appendChild(body);
    await show('videos');
    return () => stop?.();
  },

  async settings(v) {
    const s = store.settings;
    const sw = (key, on) => `<label class="switch"><input type="checkbox" data-k="${key}" ${on ? 'checked' : ''}><i></i></label>`;
    v.innerHTML = `<div class="settings-wrap">
      <h1 class="page-title">Configuración</h1>
      <div class="set-group"><h4>Apariencia</h4><div class="card-bg">
        <div class="set-row"><span class="tile">${icon('sun', 22)}</span><div><b>Modo claro</b><span>${s.light ? 'Activado' : 'Desactivado · la app usa el modo oscuro'}</span></div>${sw('light', s.light)}</div>
      </div></div>
      <div class="set-group"><h4>Reproducción y calidad</h4><div class="card-bg">
        <div class="set-row"><span class="tile">${icon('hq', 22)}</span><div><b>Calidad predeterminada</b><span>Menos calidad = menos datos</span></div>
          <select data-k="quality">${['auto', '2160', '1440', '1080', '720', '480', '360'].map((q) => `<option value="${q}" ${String(s.quality) === q ? 'selected' : ''}>${q === 'auto' ? 'Automática' : q + 'p'}</option>`).join('')}</select></div>
        <div class="set-row"><span class="tile">${icon('skip', 22)}</span><div><b>Reproducción automática</b><span>Al terminar un video, sigue con uno relacionado</span></div>${sw('autoplay', s.autoplay)}</div>
      </div></div>
      <div class="set-group"><h4>Privacidad</h4><div class="card-bg">
        <div class="set-row"><span class="tile">${icon('history', 22)}</span><div><b>Guardar historial</b><span>Videos vistos y búsquedas recientes</span></div>${sw('saveHistory', s.saveHistory)}</div>
        <button class="set-row clear"><span class="tile">${icon('trash', 22)}</span><div><b>Borrar historial</b><span>Videos vistos, búsquedas y posiciones</span></div>${icon('chevron', 22)}</button>
      </div></div>
      <div class="set-group"><h4>Acerca de</h4><div class="card-bg">
        <button class="set-row upd"><span class="tile">${icon('update', 22)}</span><div><b>Buscar actualizaciones</b><span class="upd-st">Desde GitHub</span></div>${icon('chevron', 22)}</button>
        <div class="set-row"><span class="tile">${icon('info', 22)}</span><div><b>Vidtube para PC</b><span>Versión ${esc(VERSION)} · Funciona con YouTube.js · Atajos: espacio, ← →, F, M, C, P</span></div></div>
        <button class="set-row dbg"><span class="tile">${icon('bug', 22)}</span><div><b>Diagnóstico</b><span>Registro para revisar problemas de reproducción</span></div>${icon('chevron', 22)}</button>
        <pre class="dbg-log"></pre>
      </div></div></div>`;
    v.querySelectorAll('input[data-k]').forEach((i) => i.onchange = () => { setSettings({ [i.dataset.k]: i.checked }); if (i.dataset.k === 'light') go('settings', {}, false); });
    v.querySelector('select').onchange = (e) => setSettings({ quality: e.target.value });
    v.querySelector('.clear').onclick = () => { if (confirm('¿Borrar historial? Se borrarán los videos vistos, las búsquedas y las posiciones.')) { clearHistory(); toast('Historial borrado'); } };
    v.querySelector('.upd').onclick = async () => { v.querySelector('.upd-st').textContent = 'Revisando…'; const r = await checkUpdate(true); v.querySelector('.upd-st').textContent = r; };
    v.querySelector('.dbg').onclick = () => { const l = v.querySelector('.dbg-log'); l.textContent = YT.debug.join('\n') || 'Sin registros todavía.'; l.classList.toggle('open'); };
  },
};
// TV abierta (canales de tu panel)
Object.assign(routes, tvRoutes({ el, esc, icon, go, emptyBox, errorBox, bindRetry }));

// ---------- Explorar desde la barra de búsqueda vacía ----------
input.addEventListener('keydown', (e) => { if (e.key === 'Escape') input.blur(); });
app.querySelector('.searchbar button').addEventListener('click', (e) => { if (!input.value.trim()) { e.preventDefault(); go('explore'); } });

// ---------- Reproductor flotante ----------
let mini = null;
function toMini(p, popts, video) {
  const d = el(`<div class="mini" role="region" aria-label="Reproductor flotante">
      <div class="mini-host"><div class="mini-hit" title="Volver al video"></div></div>
      <div class="mini-bar">
        <div class="mini-txt"><b>${esc(video.title)}</b><span>${esc(video.channel || '')}</span></div>
        <button class="iconbtn m-play" title="Pausar o reproducir" aria-label="Pausar o reproducir"></button>
        <button class="iconbtn m-pip" title="Imagen en imagen" aria-label="Imagen en imagen">${icon('pip', 20)}</button>
        <button class="iconbtn m-open" title="Volver al video" aria-label="Volver al video">${icon('expand', 20)}</button>
        <button class="iconbtn m-close" title="Cerrar" aria-label="Cerrar">${icon('close', 20)}</button>
      </div>
    </div>`);
  d.querySelector('.mini-host').prepend(p.root);
  p.root.classList.remove('show');
  document.body.appendChild(d);
  const paint = () => { d.querySelector('.m-play').innerHTML = icon(p.video.paused ? 'play' : 'pause', 22); };
  paint();
  p.video.addEventListener('play', paint);
  p.video.addEventListener('pause', paint);
  popts.onEnded = () => closeMini();
  popts.onClose = () => closeMini();
  popts.onTitle = () => {};
  const open = () => go('watch', { v: video });
  d.querySelector('.mini-hit').onclick = open;
  d.querySelector('.m-open').onclick = open;
  d.querySelector('.m-play').onclick = () => (p.video.paused ? p.video.play() : p.video.pause());
  d.querySelector('.m-pip').onclick = async () => {
    try { document.pictureInPictureElement ? await document.exitPictureInPicture() : await p.video.requestPictureInPicture(); }
    catch (e) { toast('Imagen en imagen no disponible'); }
  };
  d.querySelector('.m-close').onclick = () => closeMini();
  mini = { p, popts, video, d, paint };
}
function takeMini() {
  const m = mini; mini = null;
  m.p.video.removeEventListener('play', m.paint);
  m.p.video.removeEventListener('pause', m.paint);
  m.d.remove();
  return m;
}
function closeMini() {
  if (!mini) return;
  const m = takeMini();
  if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {});
  m.p.destroy();
}

// ---------- Suscripciones en la barra lateral ----------
function paintSideSubs() {
  const box = app.querySelector('.side-subs');
  const subs = store.subs;
  box.innerHTML = subs.length ? `<h5>Suscripciones</h5>` + subs.slice(0, 12).map((c) => `<button data-id="${esc(c.id)}"><div class="avatar sm">${c.avatar ? `<img src="${esc(c.avatar)}">` : ''}</div><span>${esc(c.name)}</span></button>`).join('') : '';
  box.querySelectorAll('button').forEach((b) => b.onclick = () => go('channel', { id: b.dataset.id }));
}
paintSideSubs(); onChange(paintSideSubs);

// ---------- Actualizaciones (GitHub) ----------
const verNum = (s) => String(s).split('.').map((n) => parseInt(n, 10) || 0);
const newer = (a, b) => { const x = verNum(a), y = verNum(b); for (let i = 0; i < 3; i++) { if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); } return false; };
/** Razones de la actualización (lista "Por qué se actualiza" de la versión publicada). */
const reasonsOf = (body) => String(body || '').split(/\n-{3,}/)[0].split('\n')
  .filter((l) => /^\s*[-*] /.test(l)).map((l) => l.replace(/^\s*[-*] /, '').trim()).filter(Boolean);
function updateDialog(ver, url, reasons) {
  const list = reasons.length ? reasons : ['Mejoras internas de estabilidad y rendimiento'];
  const d = el(`<div class="modal-back"><div class="modal" role="dialog" aria-modal="true" aria-label="Actualización disponible">
      <h3>${icon('update', 22)} Vidtube ${esc(ver)} disponible</h3>
      <p class="muted">Por qué se actualiza:</p>
      <ul>${list.map((x) => `<li>${esc(x)}</li>`).join('')}</ul>
      <div class="modal-btns"><button class="btn-ghost later">Más tarde</button><button class="btn-red go">${icon('update', 18)} Descargar e instalar</button></div>
    </div></div>`);
  const close = () => d.remove();
  d.querySelector('.later').onclick = close;
  d.addEventListener('mousedown', (e) => { if (e.target === d) close(); });
  d.addEventListener('keydown', (e) => { if (e.key === 'Escape') close(); });
  d.querySelector('.go').onclick = () => { window.open(url); close(); };
  document.body.appendChild(d);
  d.querySelector('.go').focus();
}
async function checkUpdate(manual) {
  try {
    const r = await fetch(`https://api.github.com/repos/${REPO}/releases?per_page=60`);
    const rel = (await r.json()).find((x) => (x.assets || []).some((a) => a.name.endsWith('.exe')));
    if (!rel) return 'No hay versiones para PC todavía';
    const asset = rel.assets.find((a) => a.name.endsWith('.exe'));
    const ver = (asset.name.match(/(\d+\.\d+\.\d+)/) || [])[1];
    if (ver && VERSION !== 'dev' && newer(ver, VERSION)) {
      const reasons = reasonsOf(rel.body);
      const pill = app.querySelector('.update-pill');
      pill.innerHTML = `<button class="btn-red" title="${esc(reasons.join(' · '))}">${icon('update', 18)} Actualizar a ${esc(ver)}</button>`;
      pill.querySelector('button').onclick = () => updateDialog(ver, asset.browser_download_url, reasons);
      if (manual) updateDialog(ver, asset.browser_download_url, reasons);
      return `Disponible: ${ver}${reasons[0] ? ' · ' + reasons[0] : ''}`;
    }
    return 'Tienes la última versión';
  } catch (e) {
    return 'No se pudo revisar: ' + e.message;
  }
}

// Acceso para pruebas automáticas
window.__vt = {
  go, debug: () => YT.debug, mini: () => !!mini, history: () => store.history, savePosition,
  // Revisa el audio del primer mix largo de una búsqueda (prueba de la revisión de silencios)
  async probeAudio(q) {
    const p = await YT.search(q);
    const v = p.videos.find((x) => (x.seconds || 0) >= 600 && !x.live);
    if (!v) return { error: 'sin mix largo' };
    const t = Date.now();
    // En la prueba no se espera al video que esté sonando
    const room = Audio.playback.room;
    Audio.playback.room = () => true;
    const verdict = await YT.withTimeout(Audio.checkNow(v.id).catch((e) => 'error: ' + e.message), 120000, 'tiempo agotado');
    Audio.playback.room = room;
    return { id: v.id, title: v.title, verdict, ms: Date.now() - t };
  },
};

// ---------- Arranque ----------
(async () => {
  try { await YT.init(); } catch (e) { console.error(e); YT.debug.push('No se pudo iniciar: ' + ((e && e.message) || String(e))); }
  setTimeout(() => document.getElementById('splash')?.classList.add('hide'), 600);
  setTimeout(() => document.getElementById('splash')?.remove(), 1300);
  go('home');
  setTimeout(() => checkUpdate(false), 4000);
})();
