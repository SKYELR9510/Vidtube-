// Fila especial del Inicio según la fecha en Lima (lo mismo que seasonFor() de Android).
export function seasonFor(month, day) {
  if (month === 12 && day <= 25) return { title: 'Especial de Navidad', sub: 'Villancicos, películas y más para estas fiestas', q: 'especial de navidad' };
  if ((month === 12 && day >= 26) || (month === 1 && day <= 6)) return { title: 'Especial de Año Nuevo', sub: 'Música y fiesta para recibir el año', q: 'mix año nuevo fiesta' };
  if (month === 2 && day >= 7 && day <= 14) return { title: 'Especial de San Valentín', sub: 'Canciones de amor para este día', q: 'canciones de amor san valentín' };
  if (month === 5 && day <= 14) return { title: 'Especial del Día de la Madre', sub: 'Canciones y homenajes para mamá', q: 'canciones para el día de la madre' };
  if (month === 7 && day >= 15 && day <= 29) return { title: 'Especial de Fiestas Patrias', sub: 'Música criolla y lo mejor del Perú', q: 'fiestas patrias perú música criolla' };
  if (month === 10 && day >= 20) return { title: 'Especial de Halloween', sub: 'Terror y misterio para estos días', q: 'halloween terror' };
  return null;
}

/** Fecha de hoy en Lima (UTC-5, sin horario de verano). */
export function seasonNow(now = Date.now()) {
  const d = new Date(now - 5 * 3600 * 1000);
  return seasonFor(d.getUTCMonth() + 1, d.getUTCDate());
}

const MUSIC = /official (music )?video|video oficial|videoclip|lyric|letra|audio oficial|official audio|\bmix\b|remix|vevo|- topic|cumbia|salsa|reggaet|bachata|balada|rock|huayno|criolla|karaoke|ac[uú]stic/i;
/** ¿Parece música? (para «Escuchar de nuevo»). */
export const looksLikeMusic = (v, isMix) => !!v && !v.short && !v.live && ((isMix && isMix(v)) || MUSIC.test(v.title || '') || MUSIC.test(v.channel || ''));
