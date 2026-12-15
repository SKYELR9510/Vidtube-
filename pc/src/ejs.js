// Descifrado de las direcciones de YouTube (firma y parámetro "n") con el solucionador de
// yt-dlp (ejs), el mismo que usa la app de Android. YouTube cambió su reproductor en
// diciembre de 2026 y el analizador de youtubei.js ya no lo entiende: sin "n" descifrado,
// YouTube responde 403 al primer segmento.
import LIB from './vendor/yt.solver.lib.txt';
import CORE from './vendor/yt.solver.core.txt';

const players = new Map(); // id del reproductor → { code, pre }

async function playerCode(id) {
  let p = players.get(id);
  if (p?.code) return p;
  const r = await fetch(`https://www.youtube.com/s/player/${id}/player_ias.vflset/en_US/base.js`);
  if (!r.ok) throw new Error('reproductor de YouTube: HTTP ' + r.status);
  p = { code: await r.text(), pre: null };
  players.set(id, p);
  return p;
}

/** Ejecuta el solucionador en la ventana aislada (PC) o aquí mismo (TV). */
async function run(input) {
  const body =
    LIB + '\n;Object.assign(globalThis, lib.lib ?? lib);\n' +
    "function require(n){var r=(lib.lib??lib)[n];if(!r)throw 'Missing library: '+n;return r;}\n" +
    "if(typeof structuredClone!=='function'){globalThis.structuredClone=function(x){return JSON.parse(JSON.stringify(x));};}\n" +
    CORE + '\n;' +
    'var __in=' + JSON.stringify(input) + ';' +
    'try{var f=typeof jsc==="function"?jsc:jsc.default;return JSON.stringify(f(__in));}' +
    'catch(e){return JSON.stringify({type:"error",error:String(e&&e.stack||e)});}';
  const out = typeof window !== 'undefined' && window.vtNative?.evalPlayer
    ? await window.vtNative.evalPlayer(body)
    : new Function(body)();
  return JSON.parse(out);
}

/**
 * Resuelve los desafíos de un reproductor. Devuelve { sig: {desafío: resultado}, n: {...} }.
 */
export async function solve(playerId, sigs, ns) {
  const p = await playerCode(playerId);
  const requests = [];
  if (sigs.length) requests.push({ type: 'sig', challenges: [...new Set(sigs)] });
  if (ns.length) requests.push({ type: 'n', challenges: [...new Set(ns)] });
  if (!requests.length) return { sig: {}, n: {} };
  const input = p.pre
    ? { type: 'preprocessed', preprocessed_player: p.pre, requests }
    : { type: 'player', player: p.code, requests, output_preprocessed: true };
  const out = await run(input);
  if (out.type === 'error') throw new Error('solucionador: ' + String(out.error).slice(0, 200));
  if (out.preprocessed_player) p.pre = out.preprocessed_player;
  const res = { sig: {}, n: {} };
  (out.responses || []).forEach((r, i) => {
    if (r.type !== 'result') return;
    const target = res[requests[i].type];
    for (const [k, v] of Object.entries(r.data || {})) if (v && v !== 'null') target[k] = v;
  });
  return res;
}

/** Separa una dirección de formato en URL base, firma cifrada y parámetro de firma. */
export function parts(rawUrl, cipher) {
  let url = rawUrl;
  let s = null;
  let sp = 'signature';
  if (!url && cipher) {
    const q = new URLSearchParams(cipher);
    url = q.get('url');
    s = q.get('s');
    sp = q.get('sp') || 'sig';
  }
  if (!url) return null;
  const n = new URL(url).searchParams.get('n');
  return { url, s, sp, n };
}

/** Arma la dirección final con la firma y el "n" ya resueltos. */
export function apply(pt, solved) {
  const u = new URL(pt.url);
  if (pt.s) {
    const sig = solved.sig[pt.s];
    if (!sig) throw new Error('firma sin resolver');
    u.searchParams.set(pt.sp, sig);
  }
  if (pt.n) {
    const n = solved.n[pt.n];
    if (!n) throw new Error('"n" sin resolver');
    u.searchParams.set('n', n);
  }
  return u.toString();
}

/**
 * Descifra muchas direcciones de una vez (una sola llamada al solucionador).
 * items: [{ url, cipher }] → [direcciones listas] en el mismo orden.
 */
export async function decipherAll(playerId, items) {
  const ps = items.map((it) => parts(it.url, it.cipher));
  const solved = await solve(
    playerId,
    ps.filter((p) => p?.s).map((p) => p.s),
    ps.filter((p) => p?.n).map((p) => p.n),
  );
  return ps.map((p) => (p ? apply(p, solved) : null));
}
