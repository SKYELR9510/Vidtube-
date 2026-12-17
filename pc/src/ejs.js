// Descifrado de las direcciones de YouTube (firma y parámetro "n") con el solucionador de
// yt-dlp (ejs), el mismo que usa la app de Android. YouTube cambió su reproductor en
// diciembre de 2026 y el analizador de youtubei.js ya no lo entiende: sin "n" descifrado,
// YouTube responde 403 al primer segmento.
import LIB from './vendor/yt.solver.lib.txt';
import CORE from './vendor/yt.solver.core.txt';

const BUNDLED = '0.9.0';
const REMOTE = 'https://raw.githubusercontent.com/SKYELR9510/Vidtube-/main/remote/';
const PATHS = { tv: 'tv-player-ias.vflset/tv-player-ias.js', main: 'player_ias.vflset/en_US/base.js' };

// ---- Guardado en el equipo (IndexedDB). Si falla, todo sigue funcionando en memoria. ----
let dbp = null;
function db() {
  if (!dbp) {
    dbp = new Promise((res) => {
      try {
        const r = indexedDB.open('vt-ejs', 1);
        r.onupgradeneeded = () => r.result.createObjectStore('kv');
        r.onsuccess = () => res(r.result);
        r.onerror = () => res(null);
        r.onblocked = () => res(null);
        setTimeout(() => res(null), 3000);
      } catch (e) { res(null); }
    });
  }
  return dbp;
}
async function idb(mode, fn) {
  const d = await db();
  if (!d) return undefined;
  return new Promise((res) => {
    try {
      const tx = d.transaction('kv', mode);
      const req = fn(tx.objectStore('kv'));
      tx.oncomplete = () => res(req && req.result);
      tx.onerror = tx.onabort = () => res(undefined);
    } catch (e) { res(undefined); }
  });
}
const kvGet = (k) => idb('readonly', (s) => s.get(k));
const kvSet = (k, v) => idb('readwrite', (s) => s.put(v, k));
const kvKeys = () => idb('readonly', (s) => s.getAllKeys());
const kvDel = (k) => idb('readwrite', (s) => s.delete(k));

// ---- Ajustes remotos (GitHub): solucionador nuevo sin actualizar la app ----
let cfg = { playerVariants: ['tv', 'main'], ejs: { version: BUNDLED } };
try { const c = JSON.parse(localStorage.getItem('vt_remote1') || 'null'); if (c?.cfg) cfg = c.cfg; } catch (e) { /* sin guardado */ }
let lastCheck = 0;
try { lastCheck = JSON.parse(localStorage.getItem('vt_remote1') || '{}').at || 0; } catch (e) { /* nada */ }
let solver = null; // { ver, lib, core }

async function sha256(text) {
  if (!globalThis.crypto?.subtle) return null;
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

/** Consulta GitHub como mucho cada 6 horas (o cada 10 minutos si algo falló). */
export async function refreshRemote(force = false) {
  const every = force ? 10 * 60e3 : 6 * 3600e3;
  if (Date.now() - lastCheck < every) return false;
  lastCheck = Date.now();
  try {
    const r = await fetch(REMOTE + 'config.json', { cache: 'no-store' });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const c = await r.json();
    if (!Array.isArray(c.playerVariants) || !c.ejs?.version) throw new Error('config no válido');
    c.playerVariants = c.playerVariants.filter((v) => PATHS[v]);
    if (!c.playerVariants.length) c.playerVariants = ['tv', 'main'];
    const changed = c.ejs.version !== cfg.ejs.version;
    cfg = c;
    localStorage.setItem('vt_remote1', JSON.stringify({ at: lastCheck, cfg }));
    if (changed) solver = null;
    return changed;
  } catch (e) {
    try { localStorage.setItem('vt_remote1', JSON.stringify({ at: lastCheck, cfg })); } catch (_) { /* nada */ }
    return false;
  }
}

const safePath = (p) => /^[A-Za-z0-9._/-]{1,80}$/.test(p) && !p.includes('..');

/** Solucionador a usar: el descargado (verificado) o el que viene en la app. */
async function currentSolver() {
  const want = cfg.ejs?.version || BUNDLED;
  if (solver?.ver === want) return solver;
  if (want !== BUNDLED && cfg.ejs.libSha256 && cfg.ejs.coreSha256 && safePath(cfg.ejs.lib) && safePath(cfg.ejs.core)) {
    try {
      let saved = await kvGet('solver-' + want);
      if (!saved) {
        const [lib, core] = await Promise.all([cfg.ejs.lib, cfg.ejs.core].map(async (p) => {
          const r = await fetch(REMOTE + p);
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.text();
        }));
        if ((await sha256(lib)) !== cfg.ejs.libSha256 || (await sha256(core)) !== cfg.ejs.coreSha256) {
          throw new Error('solucionador dañado o sin verificación');
        }
        saved = { lib, core };
        await kvSet('solver-' + want, saved);
      }
      solver = { ver: want, lib: saved.lib, core: saved.core };
      return solver;
    } catch (e) {
      console.warn('[vidtube] solucionador remoto no disponible:', e.message);
    }
  }
  solver = { ver: BUNDLED, lib: LIB, core: CORE };
  return solver;
}

// ---- Reproductor de YouTube preparado: una vez por versión, guardado en el equipo ----
const players = new Map(); // clave → { code, pre }

async function prepared(id, variant, ver) {
  const key = `pre-${id}-${variant}-${ver}`;
  let p = players.get(key);
  if (p) return p;
  const pre = await kvGet(key);
  if (pre) {
    p = { key, code: null, pre };
  } else {
    const r = await fetch(`https://www.youtube.com/s/player/${id}/${PATHS[variant] || PATHS.main}`);
    if (!r.ok) throw new Error('reproductor de YouTube: HTTP ' + r.status);
    p = { key, code: await r.text(), pre: null };
  }
  players.set(key, p);
  return p;
}

/** Ajustes remotos vigentes (versión del cliente de TV, etc.). */
export const remoteConfig = () => cfg;

/** "signatureTimestamp" del reproductor (lo pide el cliente de TV). Se guarda por versión. */
export async function signatureTimestamp(playerId) {
  const key = 'sts-' + playerId;
  const saved = await kvGet(key);
  if (saved) return saved;
  const r = await fetch(`https://www.youtube.com/s/player/${playerId}/${PATHS.tv}`);
  if (!r.ok) return null;
  const code = await r.text();
  const m = /signatureTimestamp[=:](\d+)/.exec(code);
  if (!m) return null;
  await kvSet(key, +m[1]);
  // El mismo código sirve para descifrar: así no se descarga dos veces
  try {
    const sv = await currentSolver();
    const k = `pre-${playerId}-tv-${sv.ver}`;
    if (!players.has(k) && !(await kvGet(k))) players.set(k, { key: k, code, pre: null });
  } catch (e) { /* nada */ }
  return +m[1];
}

async function savePre(id, p, pre) {
  p.pre = pre;
  p.code = null;
  await kvSet(p.key, pre);
  // Borra lo de versiones anteriores de YouTube
  const keys = (await kvKeys()) || [];
  for (const k of keys) if (/^(pre|sts)-/.test(String(k)) && !String(k).includes(id)) await kvDel(k);
}

/** Ejecuta el solucionador en la ventana aislada (PC) o aquí mismo (TV). */
async function run(sv, input) {
  const body =
    sv.lib + '\n;Object.assign(globalThis, lib.lib ?? lib);\n' +
    "function require(n){var r=(lib.lib??lib)[n];if(!r)throw 'Missing library: '+n;return r;}\n" +
    "if(typeof structuredClone!=='function'){globalThis.structuredClone=function(x){return JSON.parse(JSON.stringify(x));};}\n" +
    sv.core + '\n;' +
    'var __in=' + JSON.stringify(input) + ';' +
    'try{var f=typeof jsc==="function"?jsc:jsc.default;return JSON.stringify(f(__in));}' +
    'catch(e){return JSON.stringify({type:"error",error:String(e&&e.stack||e)});}';
  const out = typeof window !== 'undefined' && window.vtNative?.evalPlayer
    ? await window.vtNative.evalPlayer(body)
    : new Function(body)();
  return JSON.parse(out);
}

async function solveWith(playerId, variant, sv, requests) {
  const p = await prepared(playerId, variant, sv.ver);
  const input = p.pre
    ? { type: 'preprocessed', preprocessed_player: p.pre, requests }
    : { type: 'player', player: p.code, requests, output_preprocessed: true };
  const t = Date.now();
  const out = await run(sv, input);
  console.log(`[vidtube] solucionador ${sv.ver} (${variant}, ${p.pre ? 'preparado' : 'desde cero'}): ${Date.now() - t} ms`);
  if (out.type === 'error') throw new Error('solucionador: ' + String(out.error).slice(0, 200));
  if (out.preprocessed_player) await savePre(playerId, p, out.preprocessed_player);
  const res = { sig: {}, n: {} };
  let any = false;
  (out.responses || []).forEach((r, i) => {
    if (r.type !== 'result') return;
    const target = res[requests[i].type];
    for (const [k, v] of Object.entries(r.data || {})) if (v && v !== 'null') { target[k] = v; any = true; }
  });
  if (!any) throw new Error('el solucionador no resolvió nada (' + variant + ')');
  return res;
}

/**
 * Resuelve los desafíos de un reproductor. Devuelve { sig: {desafío: resultado}, n: {...} }.
 * Prueba la variante de TV del reproductor (la más liviana) y luego la principal; si el
 * solucionador descargado falla, vuelve al que viene en la app.
 */
export async function solve(playerId, sigs, ns) {
  const requests = [];
  if (sigs.length) requests.push({ type: 'sig', challenges: [...new Set(sigs)] });
  if (ns.length) requests.push({ type: 'n', challenges: [...new Set(ns)] });
  if (!requests.length) return { sig: {}, n: {} };
  refreshRemote().catch(() => {});
  let last;
  for (const variant of cfg.playerVariants || ['tv', 'main']) {
    const sv = await currentSolver();
    try {
      return await solveWith(playerId, variant, sv, requests);
    } catch (e) {
      last = e;
      if (sv.ver !== BUNDLED) {
        try { return await solveWith(playerId, variant, { ver: BUNDLED, lib: LIB, core: CORE }, requests); } catch (e2) { last = e2; }
      }
    }
  }
  // ¿Hay un solucionador más nuevo en GitHub? Se reintenta una vez
  if (await refreshRemote(true)) {
    const sv = await currentSolver();
    return solveWith(playerId, (cfg.playerVariants || ['tv'])[0], sv, requests);
  }
  throw last || new Error('solucionador sin resultado');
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
