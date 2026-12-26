// Botón de micrófono del buscador de la PC y su ventana de «Escuchando…».
// La voz se reconoce en la ventana oculta de voz (ver voice-page.js); aquí solo se muestra el estado.
import { icon } from './icons.js';

const MSG = {
  'no-speech': 'No te escuché. Toca el micrófono e inténtalo otra vez.',
  'no-mic': 'No encontré un micrófono. Conecta uno y vuelve a intentarlo.',
  'mic-denied': 'Windows no deja usar el micrófono. Revisa en Configuración > Privacidad > Micrófono que las apps de escritorio puedan usarlo.',
  model: 'No se pudo preparar la búsqueda por voz. Revisa tu conexión e inténtalo otra vez.',
};

/**
 * Agrega el micrófono al buscador. onText(q) recibe lo que dijiste.
 * Devuelve el botón (o null si la app no tiene el puente de voz, por ejemplo en el navegador).
 */
export function setupVoiceSearch(form, onText) {
  const nat = window.vtNative;
  if (!nat || !nat.voice || !nat.onVoice) return null;
  const btn = document.createElement('button');
  btn.type = 'button';
  btn.className = 's-mic';
  btn.title = 'Buscar por voz';
  btn.setAttribute('aria-label', 'Buscar por voz');
  btn.innerHTML = icon('mic', 22);
  form.insertBefore(btn, form.querySelector('.s-go'));

  const box = document.createElement('div');
  box.className = 'voz hidden';
  box.setAttribute('role', 'dialog');
  box.setAttribute('aria-label', 'Búsqueda por voz');
  box.innerHTML = `
    <div class="voz-card">
      <button type="button" class="voz-x" aria-label="Cerrar">${icon('close', 22)}</button>
      <div class="voz-ring"><span class="voz-pulse"></span><span class="voz-mic">${icon('mic', 44)}</span></div>
      <b class="voz-t">Escuchando…</b>
      <span class="voz-s">Di lo que quieres ver</span>
      <div class="voz-bar hidden"><i></i></div>
      <button type="button" class="voz-again hidden">${icon('mic', 18)}<span>Intentar otra vez</span></button>
    </div>`;
  document.body.appendChild(box);
  const $ = (s) => box.querySelector(s);
  let open = false;

  const show = (title, sub, { pct = null, again = false, live = false } = {}) => {
    $('.voz-t').textContent = title;
    $('.voz-s').textContent = sub;
    $('.voz-bar').classList.toggle('hidden', pct == null);
    if (pct != null) $('.voz-bar i').style.width = Math.max(3, pct) + '%';
    $('.voz-again').classList.toggle('hidden', !again);
    box.classList.toggle('live', live);
    box.classList.toggle('err', again);
  };
  const start = () => {
    open = true;
    box.classList.remove('hidden');
    show('Un momento…', 'Preparando el micrófono');
    nat.voice('start');
  };
  const close = (cancel = true) => {
    if (!open) return;
    open = false;
    box.classList.add('hidden');
    box.style.removeProperty('--lvl');
    if (cancel) nat.voice('cancel');
  };
  btn.onclick = (e) => { e.preventDefault(); start(); };
  $('.voz-x').onclick = () => close();
  $('.voz-again').onclick = () => start();
  // Clic en el círculo mientras escucha: «ya terminé de hablar»
  $('.voz-ring').onclick = () => { if (open && box.classList.contains('live')) nat.voice('stop'); };
  box.addEventListener('mousedown', (e) => { if (e.target === box) close(); });
  document.addEventListener('keydown', (e) => { if (open && e.key === 'Escape') { e.stopPropagation(); close(); } }, true);

  nat.onVoice((ev) => {
    if (!open || !ev) return;
    if (ev.state === 'preparing') show('Preparando la búsqueda por voz', 'Solo la primera vez: se baja el reconocedor de voz y queda guardado en tu PC.', { pct: ev.pct || 0 });
    else if (ev.state === 'listening') {
      show('Escuchando…', ev.speech ? 'Te escucho. Cuando termines, haz una pausa.' : 'Di lo que quieres ver', { live: true });
      box.style.setProperty('--lvl', String(ev.level || 0));
    } else if (ev.state === 'thinking') show('Entendiendo…', 'Un momento');
    else if (ev.state === 'text' && ev.text) {
      close(false);
      onText(ev.text);
    } else if (ev.state === 'error') {
      if (ev.detail) console.warn('[voz]', ev.code, ev.detail);
      show(ev.code === 'no-speech' ? 'No te escuché' : 'No se pudo usar la voz', MSG[ev.code] || MSG.model, { again: true });
    }
  });
  return btn;
}
