// Prueba un solucionador de yt-dlp (ejs) contra el reproductor ACTUAL de YouTube y mide cuánto tarda.
// Uso: node ejs-check.mjs <lib.min.js> <core.min.js>
// Salida: 0 = funciona, 1 = no funciona, 2 = no se pudo descargar el reproductor (no se puede probar).
import fs from 'node:fs';

const [libF, coreF] = process.argv.slice(2);
const summary = (line) => {
  console.log(line);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, line + '\n');
};

let player, hash;
try {
  const iframe = await (await fetch('https://www.youtube.com/iframe_api')).text();
  hash = /player\\?\/([a-z0-9]{8})\\?\//.exec(iframe)?.[1];
  if (!hash) throw new Error('sin versión del reproductor');
  const r = await fetch(`https://www.youtube.com/s/player/${hash}/tv-player-ias.vflset/tv-player-ias.js`);
  if (!r.ok) throw new Error('HTTP ' + r.status);
  player = await r.text();
} catch (e) {
  summary(`⚠️ No se pudo descargar el reproductor de YouTube (${e.message}); no se puede probar.`);
  process.exit(2);
}

const src = fs.readFileSync(libF, 'utf8') +
  '\n;var __L=(lib.lib??lib);function require(n){var r=__L[n];if(!r)throw "Missing library: "+n;return r;}\n' +
  fs.readFileSync(coreF, 'utf8') + '\n;return (typeof jsc==="function"?jsc:jsc.default);';
const solver = new Function(src)();
const jsc = (input) => { try { return solver(input); } catch (e) { return { type: 'error', error: String(e) }; } };
const requests = [{ type: 'n', challenges: ['vidtubeprueba0123', 'ZxYwVuTs-RqPoNm'] }];

let t = performance.now();
const first = jsc({ type: 'player', player, requests, output_preprocessed: true });
const fromScratch = Math.round(performance.now() - t);
const ok = (o) => o?.type === 'result' && o.responses?.[0]?.type === 'result' &&
  Object.values(o.responses[0].data || {}).every((v) => typeof v === 'string' && v.length > 5 && !v.startsWith('vidtube'));
if (!ok(first)) {
  summary(`❌ Reproductor ${hash} (tv): el solucionador NO funciona. ${JSON.stringify(first).slice(0, 400)}`);
  process.exit(1);
}
t = performance.now();
const again = jsc({ type: 'preprocessed', preprocessed_player: first.preprocessed_player, requests });
const prepared = Math.round(performance.now() - t);
if (!ok(again)) {
  summary(`❌ Reproductor ${hash} (tv): falla con el reproductor preparado.`);
  process.exit(1);
}
summary(`✅ Reproductor ${hash} (tv, ${(player.length / 1e6).toFixed(1)} MB): desde cero ${fromScratch} ms, ya preparado ${prepared} ms (en una PC de GitHub; un celular tarda varias veces más).`);
