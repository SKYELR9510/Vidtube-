// Tu panel de enlaces (el mismo de la app de Android): canales de TV abierta.
// La dirección y la clave vienen incluidas al compilar, así nadie tiene que configurarlas.
/* global __PANEL_URL__, __PANEL_KEY__ */
const PANEL_URL = (typeof __PANEL_URL__ !== 'undefined' && __PANEL_URL__) || 'https://vidtube.inversionesilva.com/';
const PANEL_KEY = (typeof __PANEL_KEY__ !== 'undefined' && __PANEL_KEY__) || '';
const CACHE = 'vt_panel1';

export const hasPanel = () => PANEL_KEY.length >= 24;

/** «url|User-Agent=…&Referer=…» → { url, headers } */
export function splitHeaders(raw) {
  const s = String(raw || '').trim();
  const i = s.indexOf('|');
  if (i < 0) return { url: s, headers: {} };
  const headers = {};
  s.slice(i + 1).split('&').forEach((kv) => {
    const j = kv.indexOf('=');
    if (j <= 0) return;
    const k = kv.slice(0, j).trim();
    const v = decodeURIComponent(kv.slice(j + 1).trim());
    if (/^(user-agent|referer|origin)$/i.test(k)) headers[k] = v;
  });
  return { url: s.slice(0, i).trim(), headers };
}

const hostOf = (u) => { try { return new URL(u).hostname; } catch { return null; } };

/** El proceso principal solo deja pasar los servidores de los canales de tu panel. */
function allowHosts(channels) {
  const hosts = new Set();
  channels.forEach((c) => [c.url, ...(c.backups || []), c.logo, c.cover].forEach((u) => {
    const h = u && hostOf(splitHeaders(u).url);
    if (h) hosts.add(h);
  }));
  try { window.vtNative?.allowIptv?.([...hosts]); } catch {}
}

function normalize(list) {
  return (list || []).filter((c) => c && c.name && (c.url || c.youtube)).map((c) => ({
    name: String(c.name),
    url: c.url || '',
    backups: Array.isArray(c.backups) ? c.backups.filter(Boolean) : [],
    youtube: c.youtube || '',
    logo: c.logo || '',
    category: c.category || 'General',
    national: !!c.national,
    cover: c.cover || '',
  }));
}

/** Canales guardados (al instante) para mostrar mientras llega la versión nueva. */
export function cachedChannels() {
  try {
    const c = JSON.parse(localStorage.getItem(CACHE) || 'null');
    if (c?.channels) { const list = normalize(c.channels); allowHosts(list); return list; }
  } catch {}
  return null;
}

export async function channels() {
  if (!hasPanel()) throw new Error('Esta versión no tiene configurado el panel de canales.');
  let etag = null;
  try { etag = JSON.parse(localStorage.getItem(CACHE) || 'null')?.etag || null; } catch {}
  const url = new URL('api.php', PANEL_URL);
  url.searchParams.set('key', PANEL_KEY);
  const r = await fetch(url.toString(), { headers: etag ? { 'If-None-Match': etag } : {} });
  if (r.status === 304) { const c = cachedChannels(); if (c) return c; }
  if (r.status === 401) throw new Error('El panel rechazó la clave de la app.');
  if (!r.ok) throw new Error('El panel respondió ' + r.status);
  const j = await r.json();
  const list = normalize(j.channels);
  try { localStorage.setItem(CACHE, JSON.stringify({ etag: r.headers.get('etag'), channels: j.channels })); } catch {}
  allowHosts(list);
  return list;
}

/** ¿El canal está transmitiendo? (la lista de la señal responde y trae contenido) */
export async function isUp(raw, ms = 8000) {
  const { url, headers } = splitHeaders(raw);
  if (!url) return false;
  const ac = new AbortController();
  const t = setTimeout(() => ac.abort(), ms);
  try {
    const r = await fetch(url, { headers: { ...headers, Range: 'bytes=0-4095' }, signal: ac.signal });
    if (!r.ok && r.status !== 206) return false;
    const text = await r.text().catch(() => '');
    if (/\.m3u8|mpegurl/i.test(url + (r.headers.get('content-type') || ''))) return /#EXT(M3U|INF|-X-STREAM-INF)/.test(text);
    return true;
  } catch { return false; } finally { clearTimeout(t); }
}
