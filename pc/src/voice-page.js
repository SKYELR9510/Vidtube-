// Búsqueda por voz de la PC: corre en una ventana oculta propia (no en la de la app).
// Escucha el micrófono, detecta cuándo terminas de hablar y pasa la voz a texto con Whisper,
// dentro de la misma PC. El modelo se baja una sola vez y queda guardado.
import { pipeline, env } from '@huggingface/transformers';

const MODEL = 'onnx-community/whisper-base';
const SR = 16000;

env.allowLocalModels = false;
env.useBrowserCache = true;
// Motor de cálculo incluido en la app (no se baja de internet)
env.backends.onnx.wasm.wasmPaths = {
  mjs: new URL('dist/voz/ort/ort-wasm-simd-threaded.asyncify.mjs', location.href).href,
  wasm: new URL('dist/voz/ort/ort-wasm-simd-threaded.asyncify.wasm', location.href).href,
};
env.backends.onnx.wasm.numThreads = self.crossOriginIsolated ? Math.max(1, Math.min(4, (navigator.hardwareConcurrency || 2) - 1)) : 1;

const emit = (ev) => window.vtVoz.emit(ev);

let asr = null;
let asrLoading = null;
function loadModel() {
  if (asr) return Promise.resolve(asr);
  if (asrLoading) return asrLoading;
  const files = new Map();
  let lastPct = -1;
  asrLoading = pipeline('automatic-speech-recognition', MODEL, {
    device: 'wasm',
    dtype: 'q8',
    progress_callback: (p) => {
      if (p.status === 'progress' && p.total) {
        files.set(p.file, [p.loaded, p.total]);
        let a = 0, b = 0;
        files.forEach(([l, t]) => { a += l; b += t; });
        const pct = Math.floor((a / b) * 100);
        if (pct !== lastPct) { lastPct = pct; emit({ state: 'preparing', pct }); }
      }
    },
  }).then((p) => { asr = p; return p; }, (e) => { asrLoading = null; throw e; });
  return asrLoading;
}

// ---------- Micrófono ----------
let session = null; // { stop(reason) }

function resampleTo16k(chunks, rate) {
  let n = 0;
  chunks.forEach((c) => { n += c.length; });
  const all = new Float32Array(n);
  let o = 0;
  chunks.forEach((c) => { all.set(c, o); o += c.length; });
  if (rate === SR) return all;
  const ratio = rate / SR;
  const out = new Float32Array(Math.floor(all.length / ratio));
  for (let i = 0; i < out.length; i++) {
    // Promedio del tramo (filtro simple contra el ruido de bajar la frecuencia)
    const a = Math.floor(i * ratio), b = Math.min(all.length, Math.floor((i + 1) * ratio));
    let s = 0;
    for (let j = a; j < b; j++) s += all[j];
    out[i] = b > a ? s / (b - a) : all[a] || 0;
  }
  return out;
}

async function listen() {
  if (session) session.stop('restart');
  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
  } catch (e) {
    emit({ state: 'error', code: e && e.name === 'NotAllowedError' ? 'mic-denied' : 'no-mic', detail: String(e && e.message || e) });
    return;
  }
  const ctx = new AudioContext();
  const src = ctx.createMediaStreamSource(stream);
  const proc = ctx.createScriptProcessor(4096, 1, 1);
  const mute = ctx.createGain();
  mute.gain.value = 0;
  src.connect(proc); proc.connect(mute); mute.connect(ctx.destination);
  const rate = ctx.sampleRate;
  const blockSec = 4096 / rate;
  const chunks = [];
  let t = 0, floor = 0, floorN = 0, loud = 0, quiet = 0, speech = false, speechStart = 0, done = false;
  // Lo de antes de empezar a hablar se guarda solo un poco (para no cortar la primera sílaba)
  const PRE = Math.ceil(0.5 / blockSec);
  const finish = (reason) => {
    if (done) return;
    done = true;
    proc.disconnect(); src.disconnect();
    stream.getTracks().forEach((tr) => tr.stop());
    ctx.close().catch(() => {});
    session = null;
    if (reason === 'cancel' || reason === 'restart') return;
    if (!speech) { emit({ state: 'error', code: 'no-speech' }); return; }
    transcribe(resampleTo16k(chunks, rate));
  };
  session = { stop: finish };
  emit({ state: 'listening', level: 0 });
  proc.onaudioprocess = (ev) => {
    if (done) return;
    const d = new Float32Array(ev.inputBuffer.getChannelData(0));
    let sum = 0;
    for (let i = 0; i < d.length; i++) sum += d[i] * d[i];
    const rms = Math.sqrt(sum / d.length);
    t += blockSec;
    chunks.push(d);
    if (!speech && chunks.length > PRE) chunks.shift();
    // Primeros 0,3 s: ruido del ambiente
    if (t < 0.3) { floor += rms; floorN++; }
    const base = floorN ? floor / floorN : 0;
    const thr = Math.max(0.012, base * 2.8);
    if (rms > thr) { loud++; quiet = 0; } else { quiet++; loud = 0; }
    if (!speech && loud >= 2) { speech = true; speechStart = t; }
    emit({ state: 'listening', level: Math.min(1, rms / 0.12), speech });
    if (speech && quiet * blockSec >= 1.2 && t - speechStart > 0.4) finish('end');
    else if (!speech && t > 7) finish('end');
    else if (t > 12) finish('end');
  };
}

// Frases que Whisper inventa cuando casi no hay voz
const BOGUS = /amara\.org|subt[ií]tulos (realizados|por)|suscr[ií]bete|gracias por ver|^\W*$/i;

async function transcribe(audio) {
  emit({ state: 'thinking' });
  try {
    const p = await loadModel();
    const out = await p(audio, { language: 'spanish', task: 'transcribe', max_new_tokens: 48 });
    let text = String((out && out.text) || '').trim()
      .replace(/^[¡¿"'«\s]+|[.!?¡¿"'»…,\s]+$/g, '')
      .replace(/\s+/g, ' ');
    if (!text || BOGUS.test(text)) { emit({ state: 'error', code: 'no-speech' }); return; }
    emit({ state: 'text', text });
  } catch (e) {
    emit({ state: 'error', code: 'model', detail: String(e && e.message || e).slice(0, 300) });
  }
}

window.vtVoz.onCommand(async (cmd) => {
  if (cmd === 'start') {
    // La primera vez se baja el modelo antes de escuchar (queda guardado para las siguientes)
    if (!asr) {
      emit({ state: 'preparing', pct: 0 });
      try { await loadModel(); } catch (e) { emit({ state: 'error', code: 'model', detail: String(e && e.message || e).slice(0, 300) }); return; }
    }
    listen();
  } else if (cmd === 'stop') {
    session?.stop('end');
  } else if (cmd === 'cancel') {
    session?.stop('cancel');
  } else if (cmd === 'prepare') {
    loadModel().then(() => emit({ state: 'ready' }), (e) => emit({ state: 'error', code: 'model', detail: String(e && e.message || e).slice(0, 300) }));
  } else if (cmd && cmd.cmd === 'test') {
    // Solo para las pruebas automáticas: transcribe un audio de prueba incluido en el pedido
    transcribe(new Float32Array(cmd.samples));
  }
});
emit({ state: 'loaded', isolated: self.crossOriginIsolated, threads: env.backends.onnx.wasm.numThreads });
