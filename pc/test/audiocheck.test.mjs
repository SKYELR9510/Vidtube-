// Pruebas de la revisión de audio (node --test). El audio real se prueba en el navegador.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as A from '../src/audioparse.js';

test('points reparte 24 puntos entre el 3 % y el 97 %', () => {
  const p = A.points(1000);
  assert.equal(p.length, 24);
  assert.equal(Math.round(p[0]), 30);
  assert.equal(Math.round(p[23]), 970);
});

test('isMutedPattern: un punto en silencio basta', () => {
  assert.equal(A.isMutedPattern([0.3, 0.2, 0.001]), true);
  assert.equal(A.isMutedPattern([0.3, 0.2, 0.05]), false);
  assert.equal(A.isMutedPattern([]), null);
});

test('audioFromMpd elige la pista MP4 más liviana', () => {
  const mpd = '<?xml version="1.0"?><MPD><Period>' +
    '<AdaptationSet mimeType="video/mp4"><Representation id="1" bandwidth="1"><BaseURL>https://v/x</BaseURL><SegmentBase indexRange="1-2"><Initialization range="0-1"/></SegmentBase></Representation></AdaptationSet>' +
    '<AdaptationSet mimeType="audio/mp4"><Representation id="140a" bandwidth="130000"><BaseURL>https://a/140?x=1&amp;c=TVHTML5</BaseURL><SegmentBase indexRange="632-1200"><Initialization range="0-631"/></SegmentBase></Representation>' +
    '<Representation id="139a" bandwidth="48000"><BaseURL>https://a/139?x=1&amp;c=WEB</BaseURL><SegmentBase indexRange="600-900"><Initialization range="0-599"/></SegmentBase></Representation></AdaptationSet>' +
    '<AdaptationSet mimeType="audio/webm"><Representation id="249a" bandwidth="10"><BaseURL>https://w</BaseURL><SegmentBase indexRange="1-2"><Initialization range="0-1"/></SegmentBase></Representation></AdaptationSet>' +
    '</Period></MPD>';
  const url = 'data:application/dash+xml;base64,' + Buffer.from(mpd).toString('base64');
  const a = A.audioFromMpd(url);
  assert.equal(a.url, 'https://a/139?x=1&c=WEB');
  assert.deepEqual(a.init, [0, 599]);
  assert.deepEqual(a.index, [600, 900]);
});

test('parseSidx lee los pedazos y sus tiempos', () => {
  // sidx v0: 2 referencias de 10 s (timescale 44100)
  const b = Buffer.alloc(32 + 24);
  let o = 0;
  b.writeUInt32BE(56, o); o += 4; b.write('sidx', o); o += 4; b.writeUInt32BE(0, o); o += 4;
  b.writeUInt32BE(1, o); o += 4; b.writeUInt32BE(44100, o); o += 4;
  b.writeUInt32BE(0, o); o += 4; b.writeUInt32BE(0, o); o += 4; // earliest, first_offset
  b.writeUInt16BE(0, o); o += 2; b.writeUInt16BE(2, o); o += 2;
  b.writeUInt32BE(1000, o); o += 4; b.writeUInt32BE(441000, o); o += 4; b.writeUInt32BE(0x90000000, o); o += 4;
  b.writeUInt32BE(2000, o); o += 4; b.writeUInt32BE(441000, o); o += 4; b.writeUInt32BE(0x90000000, o); o += 4;
  const ab = b.buffer.slice(b.byteOffset, b.byteOffset + b.length);
  const segs = A.parseSidx(ab, 700);
  assert.deepEqual(segs, [
    { start: 756, end: 1755, t0: 0, dur: 10 },
    { start: 1756, end: 3755, t0: 10, dur: 10 },
  ]);
});

test('peakIn mide el pico en una ventana de 2 s', () => {
  const rate = 1000;
  const data = new Float32Array(5000).fill(0);
  data[3500] = 0.5;
  const audio = { sampleRate: rate, length: data.length, numberOfChannels: 1, getChannelData: () => data };
  assert.equal(A.peakIn(audio, 0), 0);
  assert.equal(A.peakIn(audio, 2), 0.5);
  assert.equal(A.peakIn(audio, 4.8), null);
});
