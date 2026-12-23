// Mixes y conciertos con el audio cortado por derechos de autor (igual que AudioCheck.kt en Android).
//
// YouTube deja esas partes en silencio total y no avisa. Aquí se escuchan unos segundos en varios
// puntos del video; si alguno está en silencio absoluto, el video no se muestra en ninguna lista.
// En el Inicio y en «A continuación» un mix largo solo aparece después de revisado. El resultado
// se guarda para no repetir la revisión. Mientras suena un video, solo se revisa si ese video ya
// tiene 20 s o más cargados (la revisión nunca le quita internet).
import * as YT from './yt.js';
import { isMix } from './homemix.js';
import { audioVerdict, setAudioVerdict, emitHidden, markUnplayable, isAgeRestricted } from './store.js';

import { POINTS, WINDOW, SILENT_PEAK, points, isMutedPattern, audioFromMpd, parseSidx, peakIn } from './audioparse.js';
export { SILENT_PEAK };
/** Revisiones como máximo por sesión (cada una es un pedido a YouTube). */
const MAX_PER_SESSION = 40;

export const isCandidate = isMix;
export const isMuted = (id) => audioVerdict(id) === 'muted';
/** Revisados sin silencios, o que no se pudieron escuchar en esta sesión (se muestran igual). */
const sessionCleared = new Set();
const isCleared = (id) => audioVerdict(id) === 'ok' || sessionCleared.has(id);
/** ¿Se puede mostrar ya en el Inicio o en «A continuación»? */
export const ready = (v) => !!v && !isMuted(v.id) && (!isCandidate(v) || isCleared(v.id));

const listeners = new Set();
/** Avisa cuando un video queda revisado: { id, muted }. */
export const onAudio = (fn) => { listeners.add(fn); return () => listeners.delete(fn); };
const emit = (id, muted) => listeners.forEach((f) => { try { f({ id, muted }); } catch {} });

/** Se detectó mientras sonaba: queda marcado para no volver a mostrarlo. */
export function markMuted(id) {
  if (!id || isMuted(id)) return;
  sessionCleared.delete(id);
  setAudioVerdict(id, 'muted');
  emit(id, true);
  emitHidden(id);
}

/** Lo que el reproductor cuenta para no estorbarlo: qué suena y si tiene de sobra cargado. */
export const playback = { playingId: null, room: () => true };

const pending = [];
let running = false;
let checks = 0;
/** Si YouTube pide confirmar que no eres un bot, la revisión se detiene un rato (no insiste). */
let pausedUntil = 0;

/** Pide revisar estos videos (los ya revisados se saltan). Con [first] pasan delante. */
export function enqueue(videos, first = false) {
  const add = (videos || []).filter((v) => isCandidate(v) && !isCleared(v.id) && !isMuted(v.id)).map((v) => v.id);
  if (!add.length) return;
  for (const id of add) { const i = pending.indexOf(id); if (i >= 0) pending.splice(i, 1); }
  if (first) pending.unshift(...add); else pending.push(...add);
  work();
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function work() {
  if (running) return;
  running = true;
  try {
    while (pending.length) {
      // Mientras suena un video, solo se revisa si este ya tiene de sobra cargado
      while (!roomNow()) await wait(3000);
      const id = pending.shift();
      if (!id || isCleared(id) || isMuted(id)) continue;
      // El que está sonando lo revisa el reproductor mientras suena (dos lecturas del mismo
      // enlace a la vez pueden hacer que YouTube lo corte)
      if (playback.playingId === id) continue;
      if (checks >= MAX_PER_SESSION || Date.now() < pausedUntil) { sessionCleared.add(id); emit(id, false); continue; }
      checks++;
      let verdict = null;
      try { verdict = await hasSilence(id); } catch (e) { YT.debug.push('revisión de audio: ' + ((e && e.message) || e)); }
      if (verdict === true) { setAudioVerdict(id, 'muted'); emit(id, true); emitHidden(id); YT.debug.push('audio cortado por derechos: ' + id); }
      else if (verdict === false) { setAudioVerdict(id, 'ok'); emit(id, false); }
      // No se pudo escuchar: se muestra igual (no se esconde lo que quizá está bien)
      else { sessionCleared.add(id); emit(id, false); }
      await wait(1500);
    }
  } finally { running = false; }
}
function roomNow() { try { return playback.room(); } catch { return true; } }

// ---------- Escuchar el audio ----------

/** Pide un pedazo del video a YouTube igual que el reproductor (rango en la dirección). */
let rn = 0;
async function gvRange(url, start, end) {
  const u = new URL(url);
  u.searchParams.set('range', `${start}-${end}`);
  u.searchParams.set('rn', String(++rn));
  u.searchParams.set('alr', 'yes');
  const tv = u.searchParams.get('c') === 'TVHTML5';
  const init = tv
    ? { method: 'GET', headers: typeof window !== 'undefined' && window.vtNative ? { 'X-VT-UA': YT.tvUserAgent() } : {} }
    : { method: 'POST', body: new Uint8Array([0x78, 0]).buffer };
  const r = await fetch(u.toString(), init);
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return r.arrayBuffer();
}

let decoder = null;
function decode(buf) {
  if (!decoder) {
    const Ctx = window.OfflineAudioContext || window.webkitOfflineAudioContext;
    if (!Ctx) throw new Error('sin decodificador de audio');
    decoder = new Ctx(1, 44100, 44100);
  }
  return new Promise((res, rej) => {
    const p = decoder.decodeAudioData(buf, res, rej);
    if (p && p.then) p.then(res, rej);
  });
}

/** true si algún punto del video está en silencio absoluto; null si no se pudo escuchar. */
async function hasSilence(id) {
  let src;
  // Solo 2 clientes: la revisión no debe gastar pedidos a YouTube como si fuera un video que ves
  try { src = await YT.playable(id, 0, 0, 2); } catch (e) {
    if (isAgeRestricted(e)) markUnplayable(id);
    if (/bot/i.test((e && e.message) || '')) { pausedUntil = Date.now() + 30 * 60e3; YT.debug.push('revisión de audio en pausa 30 min (YouTube pidió una pausa)'); }
    return null;
  }
  if (!src || src.live || src.progressive) return null;
  const a = audioFromMpd(src.src);
  if (!a) return null;
  const head = await gvRange(a.url, 0, a.index[1]);
  const segs = parseSidx(head.slice(a.index[0]), a.index[0]);
  if (!segs || !segs.length) return null;
  const init = head.slice(0, a.init[1] + 1);
  const total = segs[segs.length - 1].t0 + segs[segs.length - 1].dur;
  const cache = new Map();
  const peaks = [];
  for (const at of points(total)) {
    // El que está sonando no espera: si empieza a ver un video, la revisión se pausa
    while (!roomNow()) await wait(3000);
    const i = segs.findIndex((s) => at >= s.t0 && at < s.t0 + s.dur);
    if (i < 0) continue;
    let audio = cache.get(i);
    if (!audio) {
      const s = segs[i];
      const body = await gvRange(a.url, s.start, s.end);
      const joined = new Uint8Array(init.byteLength + body.byteLength);
      joined.set(new Uint8Array(init), 0);
      joined.set(new Uint8Array(body), init.byteLength);
      audio = await decode(joined.buffer);
      cache.clear();
      cache.set(i, audio);
    }
    // Si el punto queda muy cerca del final del pedazo, se escucha desde un poco antes
    const off = Math.min(at - segs[i].t0, Math.max(0, audio.duration - WINDOW));
    const peak = peakIn(audio, off);
    if (peak == null) continue;
    peaks.push(peak);
    if (peak < SILENT_PEAK) return true;
  }
  return peaks.length >= POINTS / 2 ? isMutedPattern(peaks) : null;
}

/** Para pruebas: revisa un video ya (sin cola) y dice qué encontró. */
export const checkNow = (id) => hasSilence(id);
