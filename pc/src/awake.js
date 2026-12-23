// Pantalla encendida mientras se ve un video o un Short (como en Android).
// - PC: Windows no apaga la pantalla ni suspende el equipo mientras el video avanza.
// - TV: el protector de pantalla del televisor no aparece mientras el video avanza.
// Se suelta en pausa, al terminar, si se queda cargando mucho rato y al cerrar el video.
const playing = new Set();
let on = false;

function apply() {
  const want = playing.size > 0;
  if (want === on) return;
  on = want;
  try {
    if (window.vtNative && window.vtNative.keepAwake) window.vtNative.keepAwake(on);
    else if (window.webapis && window.webapis.appcommon) {
      const S = window.webapis.appcommon.AppCommonScreenSaverState;
      window.webapis.appcommon.setScreenSaver(on ? S.SCREEN_SAVER_OFF : S.SCREEN_SAVER_ON, () => {}, () => {});
    }
  } catch (e) {}
}

/** Sigue a un <video>: mientras avanza, la pantalla queda encendida. Devuelve la función para soltarlo. */
export function keepAwakeWhilePlaying(video) {
  let stall = 0;
  const set = (v) => { if (v) playing.add(video); else playing.delete(video); apply(); };
  const update = () => {
    clearTimeout(stall);
    if (video.paused || video.ended) { set(false); return; }
    if (video.readyState < 3) {
      // Cargando: se mantiene un rato (es normal), pero no para siempre
      stall = setTimeout(() => set(false), 60000);
      return;
    }
    set(true);
  };
  const evs = ['play', 'playing', 'pause', 'ended', 'waiting', 'emptied', 'canplay'];
  evs.forEach((e) => video.addEventListener(e, update));
  update();
  return () => { clearTimeout(stall); evs.forEach((e) => video.removeEventListener(e, update)); set(false); };
}
