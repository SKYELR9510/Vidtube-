import { build } from 'esbuild';
await build({
  entryPoints: ['src/app.js'],
  bundle: true,
  loader: { '.txt': 'text' },
  // Panel de canales (TV abierta): dirección y clave incluidas al compilar, como en Android
  define: {
    __PANEL_URL__: JSON.stringify(process.env.VIDTUBE_PANEL_URL || 'https://vidtube.inversionesilva.com/'),
    __PANEL_KEY__: JSON.stringify(process.env.VIDTUBE_PANEL_KEY || ''),
  },
  format: 'iife',
  platform: 'browser',
  target: ['chrome120'],
  outfile: 'dist/app.js',
  minify: true,
  sourcemap: false,
  logLevel: 'info',
});
await build({
  entryPoints: ['src/pot.js'],
  bundle: true,
  format: 'iife',
  platform: 'browser',
  target: ['chrome120'],
  outfile: 'dist/pot.js',
  minify: true,
  logLevel: 'info',
});
import { copyFileSync, mkdirSync } from 'fs';
// Búsqueda por voz (ventana oculta): Whisper con transformers.js y su motor de cálculo incluido
await build({
  entryPoints: ['src/voice-page.js'],
  bundle: true,
  format: 'esm',
  platform: 'browser',
  target: ['chrome120'],
  outfile: 'dist/voz/voice.js',
  minify: true,
  logLevel: 'info',
});
mkdirSync('dist/voz/ort', { recursive: true });
for (const f of ['ort-wasm-simd-threaded.asyncify.mjs', 'ort-wasm-simd-threaded.asyncify.wasm']) {
  copyFileSync(`node_modules/onnxruntime-web/dist/${f}`, `dist/voz/ort/${f}`);
}
await build({ entryPoints: ['src/netbridge.js'], bundle: false, format: 'iife', target: ['chrome120'], outfile: 'dist/netbridge.js', minify: true, logLevel: 'info' });
mkdirSync('dist', { recursive: true });
copyFileSync('src/style.css', 'dist/style.css');
