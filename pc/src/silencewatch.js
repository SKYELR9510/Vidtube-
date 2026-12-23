// Escucha el audio mientras suena (sin modificarlo), como SilenceWatch.kt en Android.
// - Silencio total de 1,2 s o más (lo que deja YouTube al cortar canciones por derechos de autor):
//   se salta solo, adelantando hasta donde vuelve el sonido.
// - Si un mix o concierto largo tiene un silencio así a mitad del video, queda marcado para no
//   volver a mostrarlo en las listas.
// Se escucha una copia del audio (captureStream): lo que oyes no pasa por aquí y no cambia.
// Si el equipo no permite escuchar la copia, no se hace nada.

const DEAD_AIR = 1.2; // s
const LONG_SILENCE = 2.0; // s
const SILENT = 0.004;
const TICK = 100; // ms

/**
 * video: el <video>. opts: { enabled(): bool, onLongSilence(): void, log(msg) }.
 * Devuelve { stop() }.
 */
export function watchSilence(video, opts = {}) {
  let ctx = null; let src = null; let an = null; let buf = null; let trackId = '';
  let timer = 0; let silentSince = 0; let reported = false; let skipping = false;
  const log = opts.log || (() => {});

  const ensure = () => {
    if (an && src && trackId) {
      const cur = stream && stream.getAudioTracks()[0];
      if (cur && cur.id === trackId && cur.readyState === 'live') return true;
    }
    try {
      if (!stream) stream = (video.captureStream || video.mozCaptureStream).call(video);
      const t = stream.getAudioTracks()[0];
      if (!t) return false;
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!ctx) {
        ctx = new Ctx();
        an = ctx.createAnalyser();
        an.fftSize = 2048;
        buf = new Float32Array(an.fftSize);
        // Salida en volumen cero: solo para que el audio corra por el analizador
        const mute = ctx.createGain(); mute.gain.value = 0;
        an.connect(mute); mute.connect(ctx.destination);
      }
      if (src) { try { src.disconnect(); } catch {} }
      src = ctx.createMediaStreamSource(new MediaStream([t]));
      src.connect(an);
      trackId = t.id;
      if (ctx.state === 'suspended') ctx.resume().catch(() => {});
      return true;
    } catch (e) {
      log('escucha de silencios no disponible: ' + ((e && e.message) || e));
      disabled = true;
      return false;
    }
  };
  let stream = null;
  let disabled = !(video.captureStream || video.mozCaptureStream);

  const peak = () => {
    if (an.getFloatTimeDomainData) an.getFloatTimeDomainData(buf);
    else { const b = new Uint8Array(an.fftSize); an.getByteTimeDomainData(b); for (let i = 0; i < b.length; i++) buf[i] = (b[i] - 128) / 128; }
    let p = 0;
    for (let i = 0; i < buf.length; i++) { const v = buf[i] < 0 ? -buf[i] : buf[i]; if (v > p) p = v; }
    return p;
  };

  const reset = () => { silentSince = 0; };
  const listening = () => !video.paused && !video.ended && !video.seeking && video.readyState >= 3 && !video.muted && video.volume > 0 && video.playbackRate <= 2;

  const tick = async () => {
    if (disabled || skipping || !(opts.enabled ? opts.enabled() : true)) { reset(); return; }
    if (!listening()) { reset(); return; }
    if (!ensure()) return;
    const now = performance.now() / 1000;
    if (peak() > SILENT) { reset(); return; }
    if (!silentSince) { silentSince = now; return; }
    const quiet = now - silentSince;
    const d = video.duration || 0;
    const t = video.currentTime;
    if (!reported && quiet >= LONG_SILENCE && d >= 600 && t > d * 0.03 && t < d * 0.97) {
      reported = true;
      try { opts.onLongSilence && opts.onLongSilence(); } catch {}
    }
    if (quiet >= DEAD_AIR && t > 3 && (!d || t < d - 5)) await skip();
  };

  /** Escucha un momento en el punto actual: true si hay sonido. */
  const soundAt = async (t) => {
    video.currentTime = t;
    await new Promise((r) => { const done = () => { video.removeEventListener('seeked', done); r(); }; video.addEventListener('seeked', done); setTimeout(done, 4000); });
    // Espera a que vuelva a sonar (si hubo que cargar) y escucha 0,35 s
    const until = performance.now() + 6000;
    while (performance.now() < until && (video.readyState < 3 || video.paused)) await new Promise((r) => setTimeout(r, 100));
    let loud = false;
    const end = performance.now() + 350;
    while (performance.now() < end) { if (peak() > SILENT) { loud = true; break; } await new Promise((r) => setTimeout(r, 50)); }
    return loud;
  };

  /**
   * Adelanta a saltos cada vez más grandes hasta que vuelve el sonido y después busca hacia
   * atrás el momento justo (así no se pierde el comienzo de la canción siguiente).
   */
  const skip = async () => {
    skipping = true;
    const start = video.currentTime;
    const d = video.duration || Infinity;
    log(`silencio total en ${Math.round(start)} s: se salta`);
    try {
      let lo = start; let hi = null; let step = 4;
      while (!hi) {
        const t = Math.min(lo + step, d - 1);
        if (t <= lo + 0.5) return;
        if (await soundAt(t)) hi = t; else { lo = t; step = Math.min(step * 2, 60); }
      }
      // Busca el comienzo del sonido entre lo (silencio) y hi (sonido), con medio segundo de margen
      while (hi - lo > 1) {
        const mid = (lo + hi) / 2;
        if (await soundAt(mid)) hi = mid; else lo = mid;
      }
      if (Math.abs(video.currentTime - hi) > 0.3) video.currentTime = Math.max(start, hi - 0.3);
      log(`sonido otra vez en ${Math.round(hi)} s`);
    } catch (e) {
      log('salto de silencio falló: ' + ((e && e.message) || e));
    } finally {
      reset();
      skipping = false;
    }
  };

  const onSeek = () => { if (!skipping) reset(); };
  video.addEventListener('seeking', onSeek);
  video.addEventListener('pause', reset);
  video.addEventListener('waiting', reset);
  video.addEventListener('emptied', () => { reported = false; reset(); });
  timer = setInterval(tick, TICK);

  return {
    /** Video nuevo: se vuelve a escuchar desde cero. */
    reset() { reported = false; reset(); },
    get skipping() { return skipping; },
    stop() {
      clearInterval(timer);
      video.removeEventListener('seeking', onSeek);
      try { src && src.disconnect(); } catch {}
      try { ctx && ctx.close(); } catch {}
    },
  };
}
