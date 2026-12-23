// Partes puras de la revisión de audio (sin red ni pantalla): se prueban con node --test.

/** Puntos que se escuchan, repartidos por todo el video. */
export const POINTS = 24;
/** Segundos que se escuchan en cada punto. */
export const WINDOW = 2;
/** Por debajo de esto es silencio digital (lo que deja YouTube al silenciar). */
export const SILENT_PEAK = 0.004;

/** Puntos a escuchar: repartidos entre el 3 % y el 97 % (se evita el silencio normal del arranque y del cierre). */
export function points(duration, n = POINTS) {
  return Array.from({ length: n }, (_, i) => duration * (0.03 + 0.94 * i / (n - 1)));
}

/** Decisión: un punto en silencio absoluto basta (la música en vivo nunca es silencio digital). */
export function isMutedPattern(peaks) {
  if (!peaks.length) return null;
  return peaks.some((p) => p < SILENT_PEAK);
}

/** Saca del manifiesto que arma yt.js la pista de audio MP4 más liviana. */
export function audioFromMpd(dataUrl) {
  const m = /^data:application\/dash\+xml;base64,(.*)$/.exec(dataUrl || '');
  if (!m) return null;
  const xml = decodeURIComponent(escape(atob(m[1])));
  const unxml = (s) => s.replace(/&quot;/g, '"').replace(/&gt;/g, '>').replace(/&lt;/g, '<').replace(/&amp;/g, '&');
  const sets = xml.split('<AdaptationSet').slice(1).filter((s) => /mimeType="audio\/mp4"/.test(s));
  const reps = [];
  for (const set of sets) {
    for (const r of set.split('<Representation').slice(1)) {
      const bw = +(/bandwidth="(\d+)"/.exec(r) || [])[1] || 0;
      const url = (/<BaseURL>([^<]+)<\/BaseURL>/.exec(r) || [])[1];
      const idx = /indexRange="(\d+)-(\d+)"/.exec(r);
      const ini = /<Initialization range="(\d+)-(\d+)"/.exec(r);
      if (url && idx && ini) reps.push({ bw, url: unxml(url), index: [+idx[1], +idx[2]], init: [+ini[1], +ini[2]] });
    }
  }
  reps.sort((a, b) => a.bw - b.bw);
  return reps[0] || null;
}

/** Lee el índice (caja sidx) de un MP4 por partes: dónde empieza cada pedazo y cuánto dura. */
export function parseSidx(buf, sidxOffset) {
  const dv = new DataView(buf);
  let p = 0;
  // Busca la caja sidx dentro de lo descargado
  while (p + 8 <= dv.byteLength) {
    const size = dv.getUint32(p);
    const type = String.fromCharCode(dv.getUint8(p + 4), dv.getUint8(p + 5), dv.getUint8(p + 6), dv.getUint8(p + 7));
    if (type === 'sidx') break;
    if (size < 8) return null;
    p += size;
  }
  if (p + 8 > dv.byteLength) return null;
  const boxStart = p;
  const boxSize = dv.getUint32(p);
  const version = dv.getUint8(p + 8);
  p += 12; // tamaño, tipo, versión y banderas
  p += 4; // reference_ID
  const timescale = dv.getUint32(p); p += 4;
  let earliest; let firstOffset;
  if (version === 0) { earliest = dv.getUint32(p); firstOffset = dv.getUint32(p + 4); p += 8; }
  else { earliest = dv.getUint32(p) * 2 ** 32 + dv.getUint32(p + 4); firstOffset = dv.getUint32(p + 8) * 2 ** 32 + dv.getUint32(p + 12); p += 16; }
  p += 2; // reservado
  const count = dv.getUint16(p); p += 2;
  let offset = sidxOffset + boxStart + boxSize + firstOffset;
  let t = earliest;
  const segs = [];
  for (let i = 0; i < count; i++) {
    const ref = dv.getUint32(p); const dur = dv.getUint32(p + 4); p += 12;
    const size = ref & 0x7fffffff;
    segs.push({ start: offset, end: offset + size - 1, t0: t / timescale, dur: dur / timescale });
    offset += size; t += dur;
  }
  return segs;
}

/** Pico de volumen (0..1) entre [from] y [from + WINDOW] segundos del audio decodificado. */
export function peakIn(audio, from) {
  let peak = 0;
  const a = Math.max(0, Math.floor(from * audio.sampleRate));
  const b = Math.min(audio.length, a + Math.floor(WINDOW * audio.sampleRate));
  if (b - a < audio.sampleRate * 0.5) return null;
  for (let c = 0; c < audio.numberOfChannels; c++) {
    const d = audio.getChannelData(c);
    for (let i = a; i < b; i++) { const v = d[i] < 0 ? -d[i] : d[i]; if (v > peak) peak = v; }
  }
  return peak;
}

