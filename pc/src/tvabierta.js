// TV abierta: canales en directo de tu panel (como en la app de Android).
import shaka from 'shaka-player/dist/shaka-player.compiled.js';
import muxjs from 'mux.js';
import * as YT from './yt.js';
import { channels, cachedChannels, isUp, splitHeaders, hasPanel } from './panel.js';

// Muchas señales de TV llegan en MPEG-TS: el reproductor necesita mux.js para convertirlas
window.muxjs = muxjs;

const FAVS = 'vt_tv_favs';
const favs = () => { try { return new Set(JSON.parse(localStorage.getItem(FAVS) || '[]')); } catch { return new Set(); } };
const saveFavs = (s) => { try { localStorage.setItem(FAVS, JSON.stringify([...s])); } catch {} };
/** Estado de cada señal en esta sesión: true en vivo, false sin señal. */
const liveState = new Map();

export function tvRoutes(h) {
  const { el, esc, icon, go, emptyBox, errorBox, bindRetry } = h;

  const card = (c, fav, onFav) => {
    const st = liveState.get(c.name);
    const b = el(`
      <div class="tv-card ${st === false ? 'off' : ''}" role="button" tabindex="0" aria-label="${esc(c.name)}">
        <div class="tv-logo">${c.logo ? `<img src="${esc(c.logo)}" alt="" loading="lazy">` : `<span>${esc(c.name.slice(0, 2).toUpperCase())}</span>`}</div>
        ${st === true ? '<span class="tv-live">EN VIVO</span>' : ''}
        <button class="tv-fav ${fav ? 'on' : ''}" title="${fav ? 'Quitar de favoritos' : 'Agregar a favoritos'}" aria-label="Favorito">${icon(fav ? 'star' : 'star_outline', 20)}</button>
        <div class="tv-name">${esc(c.name)}</div>
        <div class="tv-cat">${esc(st === false ? 'Sin señal ahora' : c.category)}</div>
      </div>`);
    b.querySelector('img')?.addEventListener('error', (e) => { e.target.replaceWith(el(`<span>${esc(c.name.slice(0, 2).toUpperCase())}</span>`)); });
    b.querySelector('.tv-fav').onclick = (e) => { e.stopPropagation(); onFav(); };
    const open = () => go('tvplay', { ch: c });
    b.onclick = open;
    b.onkeydown = (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(); } };
    return b;
  };

  async function checkAll(list, onUpdate) {
    const queue = list.filter((c) => c.url && !liveState.has(c.name));
    const worker = async () => {
      while (queue.length) {
        const c = queue.shift();
        liveState.set(c.name, await isUp(c.url).catch(() => false));
        onUpdate();
      }
    };
    await Promise.all([worker(), worker(), worker(), worker()]);
  }

  return {
    async tvabierta(v) {
      if (!hasPanel()) { v.innerHTML = emptyBox('tv', 'TV abierta no está configurada', 'Esta versión de la app no trae la conexión con tu panel de canales.'); return; }
      v.innerHTML = `
        <div class="tv-head">
          <div><h1>TV abierta</h1><p class="muted">Canales en directo</p></div>
          <label class="tv-search">${icon('search', 18)}<input type="search" placeholder="Buscar canal" aria-label="Buscar canal"></label>
        </div>
        <div class="chips tv-filters" role="tablist"></div>
        <div class="tv-grid"></div>`;
      const grid = v.querySelector('.tv-grid');
      const filtersBox = v.querySelector('.tv-filters');
      const input = v.querySelector('input');
      let list = cachedChannels() || [];
      let filter = 'all';
      let fav = favs();
      let dirty = false;
      const draw = () => {
        const q = input.value.trim().toLowerCase();
        // Sin repetir los filtros fijos (una categoría «Nacionales» ya la cubre el filtro)
        const cats = [...new Set(list.map((c) => c.category).filter(Boolean))]
          .filter((c) => !/^(todos|favoritos|nacionales)$/i.test(c.trim()));
        const opts = [['all', 'Todos'], ['fav', 'Favoritos'], ['nat', 'Nacionales'], ...cats.map((c) => ['c:' + c, c])];
        filtersBox.innerHTML = '';
        opts.forEach(([id, label]) => {
          const b = el(`<button class="chip ${id === filter ? 'on' : ''}" role="tab" aria-selected="${id === filter}"><span>${esc(label)}</span></button>`);
          b.onclick = () => { filter = id; draw(); };
          filtersBox.appendChild(b);
        });
        let shown = list.filter((c) => !q || c.name.toLowerCase().includes(q));
        if (filter === 'fav') shown = shown.filter((c) => fav.has(c.name));
        else if (filter === 'nat') shown = shown.filter((c) => c.national);
        else if (filter.startsWith('c:')) shown = shown.filter((c) => c.category === filter.slice(2));
        // Los que no tienen señal van al final
        shown = [...shown].sort((a, b) => (liveState.get(a.name) === false) - (liveState.get(b.name) === false));
        grid.innerHTML = '';
        if (!shown.length) {
          grid.appendChild(el(emptyBox('tv', filter === 'fav' ? 'Aún no tienes favoritos' : 'No hay canales', filter === 'fav' ? 'Toca la estrella de un canal para tenerlo aquí.' : '')));
          return;
        }
        shown.forEach((c) => grid.appendChild(card(c, fav.has(c.name), () => {
          fav.has(c.name) ? fav.delete(c.name) : fav.add(c.name);
          saveFavs(fav); draw();
        })));
      };
      input.oninput = draw;
      if (list.length) draw(); else grid.innerHTML = '<div class="loader"><div class="spinner"></div></div>';
      try {
        list = await channels();
        draw();
      } catch (e) {
        if (!list.length) { v.innerHTML = errorBox(e); bindRetry(() => go('tvabierta', {}, false)); return; }
      }
      // Señales: se revisan en segundo plano y la grilla se actualiza sola
      let alive = true;
      const tick = () => { if (!dirty && alive) { dirty = true; requestAnimationFrame(() => { dirty = false; if (alive) draw(); }); } };
      checkAll(list, tick);
      return () => { alive = false; };
    },

    async tvplay(v, { ch }) {
      if (!ch) { go('tvabierta', {}, false); return; }
      v.innerHTML = `
        <div class="tvp">
          <div class="tvp-main">
            <div class="tvp-stage">
              <video playsinline autoplay></video>
              <div class="tvp-msg" hidden></div>
              <div class="tvp-bar">
                <button class="iconbtn tvp-play" title="Reproducir" aria-label="Reproducir o pausar">${icon('play', 26)}</button>
                <button class="iconbtn tvp-mute" title="Silenciar" aria-label="Silenciar">${icon('volume', 24)}</button>
                <input class="tvp-vol" type="range" min="0" max="1" step="0.05" value="1" aria-label="Volumen">
                <span class="tvp-live" hidden>EN VIVO</span>
                <span class="tvp-sp"></span>
                <button class="iconbtn tvp-fs" title="Pantalla completa (F)" aria-label="Pantalla completa">${icon('fullscreen', 24)}</button>
              </div>
            </div>
            <div class="tvp-info">
              <div class="tv-logo sm">${ch.logo ? `<img src="${esc(ch.logo)}" alt="">` : `<span>${esc(ch.name.slice(0, 2).toUpperCase())}</span>`}</div>
              <div><h2>${esc(ch.name)}</h2><p class="muted">${esc(ch.category || 'Canal en directo')}</p></div>
            </div>
          </div>
          <aside class="tvp-side"><h3>Otros canales</h3><div class="tvp-list"></div></aside>
        </div>`;
      const video = v.querySelector('video');
      const stage = v.querySelector('.tvp-stage');
      const msg = v.querySelector('.tvp-msg');
      const player = new shaka.Player();
      await player.attach(video);
      player.configure({ streaming: { bufferingGoal: 20, rebufferingGoal: 2, retryParameters: { maxAttempts: 3 } }, abr: { enabled: true } });
      let headers = {};
      // Encabezados del enlace (identificación del navegador, página de origen): van con nombre propio
      // y el proceso principal los convierte en los reales (el navegador no deja poner Referer)
      player.getNetworkingEngine().registerRequestFilter((_type, req) => {
        if (headers['User-Agent']) req.headers['X-VT-UA'] = headers['User-Agent'];
        if (headers.Referer) req.headers['X-VT-Referer'] = headers.Referer;
        if (headers.Origin) req.headers['X-VT-Origin'] = headers.Origin;
      });
      const show = (t) => { msg.hidden = !t; msg.innerHTML = t || ''; };
      let alive = true;

      async function play() {
        show('<div class="spinner"></div>');
        // 1º el directo del canal oficial de YouTube, si está transmitiendo
        if (ch.youtube) {
          const live = await YT.withTimeout(YT.channelLive(ch.youtube).catch(() => null), 9000, null);
          if (!alive) return;
          if (live) { go('watch', { v: { id: live.id, title: live.title || ch.name, channel: ch.name, live: true } }, true); return; }
        }
        // 2º la señal del panel y sus respaldos
        const urls = [ch.url, ...(ch.backups || [])].filter(Boolean);
        for (const raw of urls) {
          const p = splitHeaders(raw);
          headers = p.headers;
          const mime = /\.mpd(\?|$)/i.test(p.url) ? 'application/dash+xml' : /\.mp4(\?|$)/i.test(p.url) ? 'video/mp4' : 'application/x-mpegurl';
          try {
            await player.load(p.url, null, mime);
            if (!alive) return;
            show('');
            v.querySelector('.tvp-live').hidden = false;
            liveState.set(ch.name, true);
            video.play().catch(() => {});
            return;
          } catch (e) {
            YT.debug.push(`TV abierta: ${ch.name} falló (${e?.code || e?.message || e})`);
          }
        }
        liveState.set(ch.name, false);
        v.querySelector('.tvp-live').hidden = true;
        show(`<b>Este canal no tiene señal ahora</b><span>Probamos ${urls.length > 1 ? 'todos sus enlaces' : 'su enlace'}. Puede volver en unos minutos.</span><button class="btn-red tvp-retry">${icon('refresh', 18)}<span>Reintentar</span></button>`);
        msg.querySelector('.tvp-retry').onclick = play;
      }

      // Controles
      const btnPlay = v.querySelector('.tvp-play');
      const btnMute = v.querySelector('.tvp-mute');
      const vol = v.querySelector('.tvp-vol');
      btnPlay.onclick = () => (video.paused ? video.play() : video.pause());
      video.onplay = () => { btnPlay.innerHTML = icon('pause', 26); btnPlay.title = 'Pausa'; };
      video.onpause = () => { btnPlay.innerHTML = icon('play', 26); btnPlay.title = 'Reproducir'; };
      btnMute.onclick = () => { video.muted = !video.muted; btnMute.innerHTML = icon(video.muted ? 'mute' : 'volume', 24); };
      vol.oninput = () => { video.volume = +vol.value; video.muted = +vol.value === 0; };
      const fs = () => (document.fullscreenElement ? document.exitFullscreen() : stage.requestFullscreen()).catch(() => {});
      v.querySelector('.tvp-fs').onclick = fs;
      video.ondblclick = fs;
      const onKey = (e) => {
        if (e.target.closest('input, textarea')) return;
        if (e.key === 'f' || e.key === 'F') fs();
        else if (e.key === ' ' || e.key === 'k') { e.preventDefault(); btnPlay.click(); }
        else if (e.key === 'm') btnMute.click();
      };
      document.addEventListener('keydown', onKey);

      // Otros canales a la derecha (cambia sin volver a la grilla)
      const listBox = v.querySelector('.tvp-list');
      (cachedChannels() || []).filter((c) => c.name !== ch.name).forEach((c) => {
        const st = liveState.get(c.name);
        const r = el(`<button class="tvp-item ${st === false ? 'off' : ''}"><div class="tv-logo xs">${c.logo ? `<img src="${esc(c.logo)}" alt="">` : `<span>${esc(c.name.slice(0, 2).toUpperCase())}</span>`}</div><span>${esc(c.name)}</span>${st === true ? '<i class="dot" title="En vivo"></i>' : ''}</button>`);
        r.onclick = () => go('tvplay', { ch: c }, false);
        listBox.appendChild(r);
      });

      play();
      return async () => {
        alive = false;
        document.removeEventListener('keydown', onKey);
        if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
        try { await player.destroy(); } catch {}
      };
    },
  };
}
