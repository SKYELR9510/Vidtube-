// Vidtube para PC (Electron): ventana principal y ajustes de red
const { app, BrowserWindow, session, shell, ipcMain, net, protocol, powerSaveBlocker } = require('electron');
const { fileURLToPath, pathToFileURL } = require('url');
const fs = require('fs');
const path = require('path');

// Quitamos "Electron" del user-agent: YouTube lo ve como un Chrome normal
app.userAgentFallback = app.userAgentFallback
  .replace(/ Electron\/\S+/, '')
  .replace(/ vidtube-pc\/\S+/i, '')
  .replace(/ Vidtube\/\S+/, '');

const UA = {
  ANDROID_VR: 'com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip',
  IOS: 'com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)',
  VISIONOS: 'com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; GB)',
  MWEB: 'Mozilla/5.0 (iPad; CPU OS 16_7_10 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1,gzip(gfe)',
};

/** Solo se abren en el navegador direcciones https de GitHub y YouTube. */
function isSafeExternal(url) {
  try {
    const u = new URL(url);
    return u.protocol === 'https:' && /(^|\.)(github\.com|githubusercontent\.com|youtube\.com|youtu\.be)$/.test(u.hostname);
  } catch { return false; }
}

// Una sola Vidtube abierta a la vez: si se abre otra, se muestra la que ya está.
// (Dos copias a la vez se pelean por los datos guardados y el Inicio falla con "indexedDB request error")
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    // Si por algo quedó abierta sin ventana, se vuelve a crear en vez de no hacer nada
    if (!mainWin || mainWin.isDestroyed()) {
      if (app.isReady()) createWindow();
      return;
    }
    if (mainWin.isMinimized()) mainWin.restore();
    mainWin.show();
    mainWin.focus();
  });
}

let mainWin = null;
/** Solo la ventana principal de la app (cargada desde sus propios archivos) puede usar el puente. */
const fromApp = (e) => !!mainWin && e.sender === mainWin.webContents && !!e.senderFrame && String(e.senderFrame.url).startsWith('file://');

function createWindow() {
  const win = new BrowserWindow({
    width: 1380,
    height: 880,
    minWidth: 400,
    minHeight: 620,
    backgroundColor: '#08090B',
    autoHideMenuBar: true,
    title: 'Vidtube',
    icon: path.join(__dirname, 'assets', 'icon.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      // Protecciones del navegador activadas: la red pasa por el proceso principal (ver net-fetch)
      webSecurity: true,
      allowRunningInsecureContent: false,
      contextIsolation: true,
      nodeIntegration: false,
      nodeIntegrationInWorker: false,
      nodeIntegrationInSubFrames: false,
      sandbox: true,
      webviewTag: false,
      spellcheck: false,
      backgroundThrottling: false,
    },
  });
  mainWin = win;
  win.on('closed', () => {
    if (mainWin === win) mainWin = null;
    // Al cerrar la ventana principal se cierra TODA la app, incluidas las ventanas invisibles
    // (token anti-bot y descifrador). Si quedaban abiertas, Vidtube seguía corriendo escondida
    // y al volver a abrirla no aparecía nada.
    app.quit();
  });
  win.removeMenu();
  win.loadFile(path.join(__dirname, 'index.html'), { query: { v: app.getVersion() } });
  // Links externos (descargar actualización, etc.): solo https de sitios conocidos, en el navegador
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (isSafeExternal(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  // La ventana nunca sale de la app (ni por un enlace ni por contenido inyectado)
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('file://')) e.preventDefault(); });
  win.webContents.on('will-attach-webview', (e) => e.preventDefault());
  // Solo para pruebas automáticas en GitHub: captura pantallas y cierra
  if (process.env.VIDTUBE_SHOTS) runShots(win);
  else if (process.env.VIDTUBE_VOICE_TEST) runVoiceTest(win);
  // F12 abre las herramientas de diagnóstico
  win.webContents.on('before-input-event', (_e, input) => {
    if (input.type === 'keyDown' && input.key === 'F12') win.webContents.toggleDevTools();
  });
}

async function runShots(win) {
  const fs = require('fs');
  const dir = process.env.VIDTUBE_SHOTS;
  fs.mkdirSync(dir, { recursive: true });
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  // Cada paso tiene un tiempo máximo: si la ventana no responde, queda anotado y se sigue
  const note = (m) => fs.appendFileSync(path.join(dir, 'console.txt'), `[paso ${new Date().toISOString().slice(11, 19)}] ${m}\n`);
  const limit = (p, ms, what) => { let t; return Promise.race([p, new Promise((r) => { t = setTimeout(() => { note('sin respuesta: ' + what); r(null); }, ms); })]).finally(() => clearTimeout(t)); };
  const shot = async (name) => { note('captura ' + name); try { const img = await limit(win.webContents.capturePage(), 20000, 'captura ' + name); const b = img && img.toPNG(); if (b && b.length) fs.writeFileSync(path.join(dir, name + '.png'), b); } catch (e) { note('captura falló ' + name + ': ' + e.message); } };
  win.webContents.on('console-message', (e, level, msg) => fs.appendFileSync(path.join(dir, 'console.txt'), `[${e.level ?? level}] ${e.message ?? msg}\n`));
  await wait(1200); await shot('0-splash');
  await wait(22000); await shot('1-home');
  const js = (code) => limit(win.webContents.executeJavaScript(code).catch((e) => note('JS ' + e)), 150000, 'JS ' + code.slice(0, 60));
  win.webContents.on('render-process-gone', (_e, d) => note('la ventana se cerró: ' + JSON.stringify(d)));
  win.webContents.on('unresponsive', () => note('la ventana no responde'));
  // «Para ti»: la tarjeta de la derecha pasa al centro (grande y a color)
  await js("document.querySelector('.py-wrap .next')?.click()"); await wait(1500); await shot('1b-para-ti');
  await js("document.querySelector('#view').scrollTop = 600"); await wait(1500); await shot('2-home-scroll');
  await js("document.querySelector('#view').scrollTop = 1300"); await wait(1500); await shot('2b-home-scroll');
  await js("document.querySelector('.shelf .card .kebab')?.click()"); await wait(600); await shot('3-menu');
  await js("document.querySelector('.menu-btn').click(); document.querySelector('#view').scrollTop = 0; document.querySelector('.avatar-btn').click()"); await wait(1200); await shot('4-collapsed-profile');
  await js("document.querySelector('.avatar-btn').click(); document.querySelector('.menu-btn').click()");
  await js("window.__vt.go('explore')"); await wait(2000); await shot('5-explore');
  await js("window.__vt.go('home', {cat: 'peliculas'})"); await wait(14000); await shot('5b-peliculas');
  await js("document.querySelector('#view').scrollTop = 700"); await wait(1500); await shot('5c-peliculas-lista');
  await js("window.__vt.go('home', {cat: 'deportes'})"); await wait(12000); await shot('5d-deportes');
  await js("window.__vt.go('search', {q: 'cumbia'})"); await wait(9000); await shot('6-search');
  await js("document.querySelector('.grid .card').click()"); await wait(25000); await shot('7-watch');
  // Prueba del reproductor flotante: salir del video mientras se reproduce
  await js("window.__vt.go('library')"); await wait(4000); await shot('8-mini-library');
  // Posición guardada de un video real del historial para ver "Continuar viendo"
  await js("window.__vt.history().filter((v) => v.seconds).slice(0, 3).forEach((v, i) => window.__vt.savePosition(v.id, Math.floor(v.seconds * (0.3 + i * 0.2)), v.seconds))");
  await js("window.__vt.go('home')"); await wait(15000); await shot('9-home-mini');
  await js("document.querySelector('.mini .m-open')?.click()"); await wait(4000); await shot('10-watch-again');
  await js("window.__vt.go('channel', {id: 'UCBR8-60-B28hp2BmDPdntcQ'})"); await wait(10000); await shot('11-channel');
  await js("window.__vt.go('settings')"); await wait(1500); await shot('12-settings');
  await js("window.__vt.go('subs')"); await wait(4000); await shot('13-subs');
  await js("window.__vt.go('shorts')"); await wait(14000); await shot('14-shorts');
  // Revisión de audio de un mix real (partes calladas por derechos): true, false o null
  const probe = await js("window.__vt.probeAudio('mix cumbia 2026 enganchados').then((r) => JSON.stringify(r))");
  fs.appendFileSync(path.join(dir, 'console.txt'), 'REVISION DE AUDIO: ' + probe + '\n');
  fs.writeFileSync(path.join(dir, 'audio-check.txt'), String(probe));
  fs.writeFileSync(path.join(dir, 'debug.txt'), String(await js('window.__vt.debug().join("\\n")')));
  await js("window.__vt.go('home')"); await wait(1000);
  win.setSize(430, 900); await wait(15000); await shot('15-movil');
  win.setSize(1380, 880);
  await js("localStorage.setItem('vt_settings', JSON.stringify({light:true})); location.reload()"); await wait(22000); await shot('16-light');
  await js("document.querySelector('#view').scrollTop = 600"); await wait(1500); await shot('17-light-scroll');
  app.quit();
}

// Prueba automática de la búsqueda por voz (GitHub): micrófono falso que dice una frase grabada.
// Toca el micrófono del buscador, espera el texto y deja capturas y el resultado en la carpeta.
async function runVoiceTest(win) {
  const dir = process.env.VIDTUBE_VOICE_TEST;
  fs.mkdirSync(dir, { recursive: true });
  process.env.VIDTUBE_VOICE_LOG = path.join(dir, 'voz-eventos.txt');
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const note = (m) => fs.appendFileSync(path.join(dir, 'voz-console.txt'), `[${new Date().toISOString().slice(11, 19)}] ${m}\n`);
  const shot = async (name) => { try { const img = await win.webContents.capturePage(); fs.writeFileSync(path.join(dir, name + '.png'), img.toPNG()); } catch (e) { note('captura falló ' + name + ': ' + e.message); } };
  win.webContents.on('console-message', (e) => note(`[${e.level}] ${e.message}`));
  let last = null;
  ipcMain.on('voz-event', (_e, ev) => { if (ev && ev.state !== 'listening') last = ev; });
  await wait(12000);
  const runOnce = async (tag) => {
    last = null;
    note('toca el micrófono (' + tag + ')');
    await win.webContents.executeJavaScript("document.querySelector('.searchbar .s-mic').click()").catch((e) => note('JS ' + e));
    const t0 = Date.now();
    let shotListen = false;
    while (Date.now() - t0 < 300000) {
      await wait(500);
      if (!shotListen && Date.now() - t0 > 2500) { shotListen = true; await shot(tag + '-1-escuchando'); }
      if (last && (last.state === 'text' || last.state === 'error')) break;
    }
    note('resultado ' + tag + ': ' + JSON.stringify(last) + ' en ' + Math.round((Date.now() - t0) / 1000) + ' s');
    await wait(9000);
    await shot(tag + '-2-resultado');
    return last;
  };
  const first = await runOnce('voz1');
  // Segunda vez: el modelo ya está guardado, mide lo que tarda de verdad
  const second = await runOnce('voz2');
  fs.writeFileSync(path.join(dir, 'voz-resultado.txt'), JSON.stringify({ first, second }, null, 1));
  app.quit();
}

// ---------- Token anti-bot en una ventana oculta "dentro" de youtube.com ----------
let bgWin = null;
let bgReady = null;
const BG_URL = 'https://www.youtube.com/vidtube_bg';
function ensureBgWindow() {
  if (bgReady && bgWin && !bgWin.isDestroyed()) return bgReady;
  const ses = session.fromPartition('persist:vidtube-bg');
  try { ses.protocol.unhandle('https'); } catch {}
  ses.protocol.handle('https', (req) => {
    if (req.url === BG_URL) {
      return new Response('<!doctype html><html><head><meta charset="utf-8"><title>bg</title></head><body></body></html>', { headers: { 'content-type': 'text/html' } });
    }
    return net.fetch(req, { bypassCustomProtocolHandlers: true });
  });
  bgWin = new BrowserWindow({ show: false, width: 400, height: 300, webPreferences: { session: ses, contextIsolation: true, nodeIntegration: false, sandbox: true, backgroundThrottling: false } });
  const code = fs.readFileSync(path.join(__dirname, 'dist', 'pot.js'), 'utf8');
  bgReady = bgWin.loadURL(BG_URL).then(() => bgWin.webContents.executeJavaScript(code + ';true'));
  bgReady.catch(() => { bgReady = null; });
  return bgReady;
}
ipcMain.handle('mint-pot', async (e, identifier) => {
  // Solo la ventana de la app puede pedirlo, y con un identificador de video válido
  if (!fromApp(e)) throw new Error('origen no permitido');
  identifier = String(identifier);
  // Va dentro de JSON.stringify (no puede inyectar código); aquí solo se limita tamaño y caracteres de control
  if (!identifier || identifier.length > 512 || /[\u0000-\u001f]/.test(identifier)) throw new Error('identificador inválido');
  await ensureBgWindow();
  return bgWin.webContents.executeJavaScript(`window.__vtMint(${JSON.stringify(String(identifier))})`);
});

// ---------- Red de la app (desde el proceso principal, solo a sitios permitidos) ----------
const ALLOWED_HOSTS = /(^|\.)(youtube\.com|youtu\.be|googlevideo\.com|googleapis\.com|google\.com|ytimg\.com|ggpht\.com|github\.com|githubusercontent\.com|inversionesilva\.com)$/i;
// TV abierta: solo los servidores de los canales que vienen de tu panel (también por http)
const iptvHosts = new Set();
ipcMain.on('iptv-allow', (e, hosts) => {
  if (!fromApp(e) || !Array.isArray(hosts)) return;
  hosts.slice(0, 1000).forEach((h) => { if (typeof h === 'string' && /^[a-z0-9.-]{1,253}$/i.test(h)) iptvHosts.add(h.toLowerCase()); });
});
const ALLOWED_METHODS = new Set(['GET', 'HEAD', 'POST', 'OPTIONS']);
const inflight = new Map();
ipcMain.handle('net-fetch', async (e, req) => {
  if (!fromApp(e)) return { error: 'origen no permitido' };
  const { id, url, method, headers, body } = req || {};
  let u;
  try { u = new URL(String(url)); } catch { return { error: 'dirección inválida' }; }
  const okYt = u.protocol === 'https:' && ALLOWED_HOSTS.test(u.hostname);
  const okIptv = (u.protocol === 'https:' || u.protocol === 'http:') && iptvHosts.has(u.hostname.toLowerCase());
  if (!okYt && !okIptv) return { error: 'destino no permitido' };
  const m = String(method || 'GET').toUpperCase();
  if (!ALLOWED_METHODS.has(m)) return { error: 'método no permitido' };
  const h = {};
  if (headers && typeof headers === 'object') {
    for (const [k, v] of Object.entries(headers)) if (typeof k === 'string' && typeof v === 'string' && !/[\r\n]/.test(k + v)) h[k] = v;
  }
  // TV abierta: identificación del navegador y página de origen que pide cada canal
  for (const [k, v] of Object.entries(h)) {
    const real = { 'x-vt-ua': 'User-Agent', 'x-vt-referer': 'Referer', 'x-vt-origin': 'Origin' }[k.toLowerCase()];
    if (!real) continue;
    delete h[k];
    if (okIptv) h[real] = v;
    // YouTube: solo el navegador (para pedir como Smart TV, igual que yt-dlp)
    else if (okYt && real === 'User-Agent') h[real] = v;
  }
  if (body != null && typeof body !== 'string' && !(body instanceof ArrayBuffer) && !ArrayBuffer.isView(body)) return { error: 'contenido inválido' };
  const ac = new AbortController();
  if (Number.isInteger(id)) inflight.set(id, ac);
  try {
    const r = await session.defaultSession.fetch(u.href, { method: m, headers: h, body: m === 'GET' || m === 'HEAD' ? undefined : body, signal: ac.signal, redirect: 'follow', bypassCustomProtocolHandlers: true });
    const buf = m === 'HEAD' ? null : await r.arrayBuffer();
    const hs = [];
    r.headers.forEach((v, k) => { if (k !== 'content-encoding' && k !== 'content-length') hs.push([k, v]); });
    return { status: r.status, statusText: r.statusText, headers: hs, url: r.url, body: buf };
  } catch (err) {
    return { error: String((err && err.message) || err).slice(0, 200) };
  } finally {
    inflight.delete(id);
  }
});
ipcMain.on('net-abort', (e, id) => { if (fromApp(e)) inflight.get(id)?.abort(); });

// ---------- Pantalla encendida mientras se ve un video ----------
// Mientras un video avanza, Windows no apaga la pantalla ni suspende el equipo (como el celular,
// que no se bloquea). Se suelta en pausa, al terminar o al cerrar el video.
let awakeId = null;
ipcMain.on('keep-awake', (e, on) => {
  if (!fromApp(e)) return;
  if (on && awakeId == null) awakeId = powerSaveBlocker.start('prevent-display-sleep');
  else if (!on && awakeId != null) { if (powerSaveBlocker.isStarted(awakeId)) powerSaveBlocker.stop(awakeId); awakeId = null; }
});

// ---------- Código del reproductor de YouTube: en una ventana aislada, sin red ni acceso a la app ----------
let evalWin = null;
let evalReady = null;
function ensureEvalWindow() {
  if (evalReady && evalWin && !evalWin.isDestroyed()) return evalReady;
  const ses = session.fromPartition('vidtube-eval');
  ses.webRequest.onBeforeRequest((d, cb) => cb({ cancel: !d.url.startsWith('about:') }));
  ses.setPermissionRequestHandler((_wc, _p, cb) => cb(false));
  evalWin = new BrowserWindow({ show: false, width: 200, height: 200, webPreferences: { session: ses, sandbox: true, contextIsolation: true, nodeIntegration: false } });
  evalReady = evalWin.loadURL('about:blank');
  evalReady.catch(() => { evalReady = null; });
  return evalReady;
}
ipcMain.handle('eval-player', async (e, code) => {
  if (!fromApp(e)) throw new Error('origen no permitido');
  if (typeof code !== 'string' || code.length > 8 * 1024 * 1024) throw new Error('código inválido');
  await ensureEvalWindow();
  return evalWin.webContents.executeJavaScript('(function(){' + code + '\n})()');
});

// ---------- Búsqueda por voz: ventana oculta con micrófono y modelo de voz (Whisper) ----------
// La ventana de la app sigue sin micrófono. Solo esta ventana, que carga sus propios archivos,
// puede usar el micrófono (solo audio) y bajar el modelo de huggingface.co la primera vez.
protocol.registerSchemesAsPrivileged([{ scheme: 'vtvoz', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true } }]);
let voiceWin = null;
let voiceReady = null;
let voiceIdle = 0;
const VOICE_FILES = /^\/(voice\.html|dist\/voz\/[\w.\/-]+)$/;
function ensureVoiceWindow() {
  if (voiceReady && voiceWin && !voiceWin.isDestroyed()) return voiceReady;
  const ses = session.fromPartition('persist:vidtube-voz');
  const root = path.resolve(__dirname);
  try { ses.protocol.unhandle('vtvoz'); } catch {}
  ses.protocol.handle('vtvoz', async (req) => {
    const u = new URL(req.url);
    if (u.host !== 'app' || !VOICE_FILES.test(u.pathname) || u.pathname.includes('..')) return new Response('No permitido', { status: 403 });
    const file = path.join(root, ...u.pathname.slice(1).split('/'));
    const r = await net.fetch(pathToFileURL(file).href, { bypassCustomProtocolHandlers: true });
    const type = file.endsWith('.html') ? 'text/html' : file.endsWith('.wasm') ? 'application/wasm' : 'text/javascript';
    // Aislada (COOP/COEP): así el cálculo de la voz puede usar varios núcleos
    return new Response(r.body, { status: r.status, headers: { 'content-type': type, 'cross-origin-opener-policy': 'same-origin', 'cross-origin-embedder-policy': 'require-corp', 'cross-origin-resource-policy': 'same-origin' } });
  });
  const isVoice = (wc, origin) => !!voiceWin && wc === voiceWin.webContents && String(origin || '').startsWith('vtvoz://app');
  ses.setPermissionRequestHandler((wc, perm, cb, d) => cb(perm === 'media' && isVoice(wc, d && d.requestingUrl) && !(d.mediaTypes || []).includes('video')));
  ses.setPermissionCheckHandler((wc, perm, origin) => perm === 'media' && isVoice(wc, origin));
  voiceWin = new BrowserWindow({ show: false, width: 300, height: 200, webPreferences: { session: ses, preload: path.join(__dirname, 'voice-preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false, backgroundThrottling: false } });
  voiceWin.webContents.on('will-navigate', (e) => e.preventDefault());
  voiceWin.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  voiceWin.on('closed', () => { voiceWin = null; voiceReady = null; });
  if (process.env.VIDTUBE_VOICE_LOG) voiceWin.webContents.on('console-message', (e) => fs.appendFileSync(process.env.VIDTUBE_VOICE_LOG, `[ventana de voz ${e.level}] ${e.message}\n`));
  voiceReady = voiceWin.loadURL('vtvoz://app/voice.html');
  voiceReady.catch(() => { voiceReady = null; });
  return voiceReady;
}
function sendVoice(cmd) {
  clearTimeout(voiceIdle);
  // Sin usar la voz por 10 minutos, se cierra la ventana para liberar memoria (el modelo queda guardado)
  voiceIdle = setTimeout(() => { if (voiceWin && !voiceWin.isDestroyed()) voiceWin.close(); }, 10 * 60 * 1000);
  return ensureVoiceWindow().then(() => voiceWin.webContents.send('voz-cmd', cmd));
}
ipcMain.on('voz', (e, cmd) => {
  if (!fromApp(e) || !['start', 'stop', 'cancel', 'prepare'].includes(cmd)) return;
  if (cmd !== 'start' && cmd !== 'prepare' && !voiceWin) return;
  sendVoice(cmd).catch((err) => mainWin?.webContents.send('voz-event', { state: 'error', code: 'model', detail: String(err && err.message || err).slice(0, 200) }));
});
ipcMain.on('voz-event', (e, ev) => {
  if (!voiceWin || e.sender !== voiceWin.webContents || !ev || typeof ev !== 'object') return;
  const clean = {
    state: String(ev.state || '').slice(0, 20),
    code: ev.code ? String(ev.code).slice(0, 20) : undefined,
    text: typeof ev.text === 'string' ? ev.text.slice(0, 200) : undefined,
    pct: Number.isFinite(ev.pct) ? ev.pct : undefined,
    level: Number.isFinite(ev.level) ? ev.level : undefined,
    speech: !!ev.speech,
    detail: typeof ev.detail === 'string' ? ev.detail.slice(0, 300) : undefined,
  };
  if (process.env.VIDTUBE_VOICE_LOG && clean.state !== 'listening') fs.appendFileSync(process.env.VIDTUBE_VOICE_LOG, JSON.stringify({ ...ev, t: new Date().toISOString().slice(11, 19) }) + '\n');
  if (mainWin && !mainWin.isDestroyed()) mainWin.webContents.send('voz-event', clean);
});

// Pruebas automáticas de la voz: micrófono falso con un audio de prueba
if (process.env.VIDTUBE_FAKE_MIC) {
  app.commandLine.appendSwitch('use-fake-device-for-media-stream');
  app.commandLine.appendSwitch('use-fake-ui-for-media-stream');
  app.commandLine.appendSwitch('use-file-for-fake-audio-capture', process.env.VIDTUBE_FAKE_MIC);
}

// En las pruebas automáticas (sin tarjeta de video) se dibuja por software para poder tomar capturas
if (process.env.VIDTUBE_SHOTS) app.disableHardwareAcceleration();

app.whenReady().then(() => {
  // Archivos locales: la app solo puede leer su propia carpeta
  const appRoot = path.resolve(__dirname);
  protocol.handle('file', (req) => {
    let p;
    try { p = path.resolve(fileURLToPath(req.url)); } catch { return new Response('No permitido', { status: 403 }); }
    if (p !== appRoot && !p.startsWith(appRoot + path.sep)) return new Response('No permitido', { status: 403 });
    return net.fetch(pathToFileURL(p).href, { bypassCustomProtocolHandlers: true });
  });
  // Permisos: solo pantalla completa y copiar enlaces; todo lo demás (cámara, micrófono, ubicación…) se niega
  const ALLOWED_PERMS = new Set(['fullscreen', 'clipboard-sanitized-write']);
  session.defaultSession.setPermissionRequestHandler((_wc, perm, cb) => cb(ALLOWED_PERMS.has(perm)));
  session.defaultSession.setPermissionCheckHandler((_wc, perm) => ALLOWED_PERMS.has(perm));
  const filter = { urls: ['*://*.googlevideo.com/*', '*://*.youtube.com/*', '*://*.google.com/*', '*://*.ytimg.com/*', '*://youtubei.googleapis.com/*'] };
  session.defaultSession.webRequest.onBeforeSendHeaders(filter, (details, callback) => {
    const h = details.requestHeaders;
    // Cliente visionOS (como la app de Android): sin Origin/Referer y con su propio user-agent
    if (details.url.includes('youtubei.googleapis.com') || /[?&]c=VISIONOS/.test(details.url)) {
      delete h['Origin']; delete h['Referer'];
      h['User-Agent'] = UA.VISIONOS;
      return callback({ requestHeaders: h });
    }
    h['Origin'] = 'https://www.youtube.com';
    h['Referer'] = 'https://www.youtube.com/';
    // Los videos pedidos con el cliente de Android/iOS esperan su propio user-agent
    if (details.url.includes('googlevideo.com')) {
      if (/[?&]c=ANDROID_VR/.test(details.url)) h['User-Agent'] = UA.ANDROID_VR;
      else if (/[?&]c=IOS/.test(details.url)) h['User-Agent'] = UA.IOS;
      else if (/[?&]c=MWEB/.test(details.url)) h['User-Agent'] = UA.MWEB;
    }
    callback({ requestHeaders: h });
  });
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});

app.on('web-contents-created', (_e, wc) => {
  wc.setWindowOpenHandler(({ url }) => { if (isSafeExternal(url)) shell.openExternal(url); return { action: 'deny' }; });
  wc.on('will-attach-webview', (ev) => ev.preventDefault());
});

app.on('window-all-closed', () => app.quit());
