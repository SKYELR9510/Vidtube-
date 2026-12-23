// Reglas del nuevo Inicio (iguales a las de Android, HomeMix.kt), sin nada de pantalla:
// en qué orden sale lo que escuchas en «Para ti» y cómo se arman Populares y Nuevos lanzamientos.
// Se usan en la PC y en el TV, y tienen pruebas propias (pc/test).

/** Título corto para la razón de la tarjeta. */
export function short(title, max = 32) {
  const t = String(title || '').trim().replace(/\s+/g, ' ');
  return t.length <= max ? t : t.slice(0, max - 1).trimEnd() + '…';
}

/** Sirve para «Para ti»: videos normales (sin Shorts, directos ni lo ya visto). */
export const fitsForYou = (v, watched) => !!v && !v.short && !v.live && !watched.has(v.id);

/**
 * Lo que escuchaste, en orden: lo más reciente pesa más. En cada vuelta salen 3 videos del
 * último grupo, 2 del penúltimo y 1 de cada grupo anterior.
 * batches: [{ from: título del video escuchado | null, list: [videos] }], del más nuevo al más viejo.
 */
export function listeningOrder(batches, watched, max = 60) {
  const queues = batches.map(({ from, list }) => {
    const reason = from ? `Porque escuchaste «${short(from)}»` : 'Según lo que escuchas';
    return (list || []).filter((v) => fitsForYou(v, watched)).map((video) => ({ video, reason }));
  });
  const out = new Map();
  while (queues.some((q) => q.length) && out.size < max) {
    queues.forEach((q, i) => {
      const take = i === 0 ? 3 : i === 1 ? 2 : 1;
      for (let k = 0; k < take; k++) {
        const p = q.shift();
        if (p && !out.has(p.video.id)) out.set(p.video.id, p);
      }
    });
  }
  return [...out.values()].slice(0, max);
}

/** Mete [add] justo después de la posición [index] (sin repetir lo que ya está). */
export function insertAfter(list, index, add, key = (x) => x.video.id) {
  if (!add.length) return list;
  const have = new Set(list.map(key));
  const fresh = add.filter((x) => { const k = key(x); if (have.has(k)) return false; have.add(k); return true; });
  if (!fresh.length) return list;
  const at = Math.max(0, Math.min(index + 1, list.length));
  return [...list.slice(0, at), ...fresh, ...list.slice(at)];
}

/** Intercala dos listas: [everyA] de la primera por cada una de la segunda. */
export function interleave(a, b, everyA = 1) {
  const out = [];
  let i = 0; let j = 0;
  while (i < a.length || j < b.length) {
    for (let k = 0; k < everyA; k++) if (i < a.length) out.push(a[i++]);
    if (j < b.length) out.push(b[j++]);
  }
  return out;
}

/**
 * Vistas como número, a partir del texto de YouTube: «1,2 M de vistas», «340 K vistas»,
 * «1.234.567 visualizaciones», «45 mil vistas», «2.3M views». 0 si no se entiende.
 */
export function viewsNumber(text) {
  const s = String(text || '').toLowerCase().replace(/\u00a0/g, ' ').trim();
  if (!s) return 0;
  const m = /([\d][\d.,\s]*)\s*(mil millones|millones|millón|mill\.?|mil|k|m|b|mm)?\b/.exec(s);
  if (!m) return 0;
  let num = m[1].trim().replace(/\s/g, '');
  const unit = (m[2] || '').replace(/\.$/, '');
  if (!unit) {
    // Sin unidad: los puntos y comas son separadores de miles (1.234.567 o 1,234,567)
    return parseInt(num.replace(/[.,]/g, ''), 10) || 0;
  }
  // Con unidad: la coma o el punto es decimal (1,2 M · 2.3M)
  num = num.replace(',', '.');
  const n = parseFloat(num);
  if (!isFinite(n)) return 0;
  const mult = { k: 1e3, mil: 1e3, m: 1e6, 'millón': 1e6, millones: 1e6, mill: 1e6, mm: 1e6, b: 1e9, 'mil millones': 1e9 }[unit] || 1;
  return Math.round(n * mult);
}

/**
 * Días desde que se publicó, a partir del texto de YouTube: «hace 3 días», «hace 2 semanas»,
 * «Emitido hace 5 horas», «3 days ago». null si no trae fecha.
 */
export function ageDays(text) {
  const s = String(text || '').toLowerCase();
  const m = /(\d+)\s*(segundo|minuto|hora|d[ií]a|semana|mes|a[nñ]o|second|minute|hour|day|week|month|year)/.exec(s);
  if (!m) return null;
  const n = +m[1];
  const u = m[2];
  if (/^(segundo|minuto|hora|second|minute|hour)/.test(u)) return 0;
  if (/^(d[ií]a|day)/.test(u)) return n;
  if (/^(semana|week)/.test(u)) return n * 7;
  if (/^(mes|month)/.test(u)) return n * 30;
  return n * 365;
}

/**
 * Populares: lo más visto de los últimos [maxAgeDays] días (lo que no tiene fecha cuenta),
 * sin Shorts ni directos y sin lo que ya sale en Tendencias.
 */
export function popularOrder(pool, exclude = new Set(), maxAgeDays = 30) {
  const seen = new Set();
  return pool
    .filter((v) => v && !v.short && !v.live && !exclude.has(v.id) && (ageDays(v.published) ?? 0) <= maxAgeDays && viewsNumber(v.views) > 0)
    .filter((v) => !seen.has(v.id) && seen.add(v.id))
    .sort((a, b) => viewsNumber(b.views) - viewsNumber(a.views));
}

/** Nuevos lanzamientos: de los últimos [maxAgeDays] días, lo más nuevo primero (sin fecha, al final). */
export function newestOrder(pool, exclude = new Set(), maxAgeDays = 14) {
  const seen = new Set();
  const age = (v) => { const a = ageDays(v.published); return a == null ? Infinity : a; };
  return pool
    .filter((v) => v && !v.short && !v.live && !exclude.has(v.id) && (ageDays(v.published) ?? 0) <= maxAgeDays)
    .filter((v) => !seen.has(v.id) && seen.add(v.id))
    .sort((a, b) => age(a) - age(b) || viewsNumber(b.views) - viewsNumber(a.views));
}

/** Mezcla varias listas tomando uno de cada una por turno (sin repetir). */
export function roundRobin(lists) {
  const out = []; const seen = new Set(); const q = lists.map((l) => [...(l || [])]);
  while (q.some((l) => l.length)) q.forEach((l) => { const v = l.shift(); if (v && !seen.has(v.id)) { seen.add(v.id); out.push(v); } });
  return out;
}

// ---------- Mixes y conciertos largos (los que pueden tener partes calladas por derechos) ----------
const MIX_WORDS = new RegExp(
  '(^|[^\\p{L}\\d])(mix|mixes|megamix|remix(es)? (en )?vivo|enganchados?|concierto|concert|en vivo|live|show completo|' +
    'full (show|concert|album|set)|álbum completo|album completo|set|sesi[oó]n|dj set|non ?stop|grandes [eé]xitos|' +
    'playlist|lo mejor de|[eé]xitos|hits|top \\d+|dj|cumbia|cumbias|salsa|bachata|merengue|reggaet[oó]n|perreo|' +
    'huaynos?|chicha|tropical|vallenato|baladas|rock|boleros?|rancheras?|cl[aá]sicos|canciones|m[uú]sica|music|karaoke|' +
    'orquesta|agrupaci[oó]n|grupo|banda)(?=$|[^\\p{L}\\d])',
  'iu',
);
/** ¿Es un mix o concierto largo (10 min o más) que conviene revisar y mostrar como pila? */
export const isMix = (v) => !!v && !v.live && !v.short && (v.seconds || 0) >= 600 && MIX_WORDS.test(v.title || '');
