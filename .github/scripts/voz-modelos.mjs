// Comparación temporal de modelos de voz (Whisper) con frases en español generadas por TTS.
import { pipeline } from '@huggingface/transformers';
import fs from 'fs';
const [,, dir, ...models] = process.argv;
const files = fs.readdirSync(dir).filter((f) => f.endsWith('.f32')).sort();
for (const m of models) {
  const [name, dtype] = m.split(':');
  const t0 = Date.now();
  const asr = await pipeline('automatic-speech-recognition', name, { dtype, device: 'cpu' });
  console.log(`\n== ${name} ${dtype} (carga ${((Date.now() - t0) / 1000).toFixed(1)} s)`);
  let ok = 0;
  for (const f of files) {
    const buf = fs.readFileSync(dir + '/' + f);
    const a = new Float32Array(buf.buffer, buf.byteOffset, buf.byteLength / 4);
    const t = Date.now();
    const out = await asr(a, { language: 'spanish', task: 'transcribe', max_new_tokens: 40 });
    console.log(`${f.padEnd(34)} ${((Date.now() - t) / 1000).toFixed(1)}s  ${out.text.trim()}`);
  }
}
