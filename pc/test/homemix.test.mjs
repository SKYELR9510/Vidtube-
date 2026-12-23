// Pruebas de las reglas del nuevo Inicio (node --test)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as M from '../src/homemix.js';

const v = (id, extra = {}) => ({ id, title: 'Video ' + id, seconds: 300, ...extra });

test('listeningOrder: 3 del último, 2 del penúltimo, 1 de los demás, sin repetir ni lo visto', () => {
  const batches = [
    { from: 'Canción nueva', list: ['a1', 'a2', 'a3', 'a4', 'x'].map((i) => v(i)) },
    { from: 'Otra', list: ['b1', 'b2', 'b3', 'x'].map((i) => v(i)) },
    { from: null, list: ['c1', 'c2'].map((i) => v(i)) },
  ];
  const out = M.listeningOrder(batches, new Set(['a2']));
  assert.deepEqual(out.map((p) => p.video.id), ['a1', 'a3', 'a4', 'b1', 'b2', 'c1', 'x', 'b3', 'c2']);
  assert.equal(out[0].reason, 'Porque escuchaste «Canción nueva»');
  assert.equal(out.find((p) => p.video.id === 'c1').reason, 'Según lo que escuchas');
});

test('listeningOrder deja fuera Shorts y directos', () => {
  const out = M.listeningOrder([{ from: 'x', list: [v('s', { short: true }), v('l', { live: true }), v('ok')] }], new Set());
  assert.deepEqual(out.map((p) => p.video.id), ['ok']);
});

test('insertAfter mete lo nuevo después de la tarjeta del centro sin repetir', () => {
  const list = ['a', 'b', 'c'].map((id) => ({ video: v(id) }));
  const out = M.insertAfter(list, 0, ['b', 'n1', 'n2'].map((id) => ({ video: v(id) })));
  assert.deepEqual(out.map((p) => p.video.id), ['a', 'n1', 'n2', 'b', 'c']);
});

test('interleave toma 2 de la primera por 1 de la segunda', () => {
  assert.deepEqual(M.interleave([1, 2, 3, 4, 5], ['a', 'b'], 2), [1, 2, 'a', 3, 4, 'b', 5]);
});

test('viewsNumber entiende los textos de YouTube', () => {
  assert.equal(M.viewsNumber('1,2 M de vistas'), 1200000);
  assert.equal(M.viewsNumber('340 K vistas'), 340000);
  assert.equal(M.viewsNumber('1.234.567 visualizaciones'), 1234567);
  assert.equal(M.viewsNumber('45 mil vistas'), 45000);
  assert.equal(M.viewsNumber('2.3M views'), 2300000);
  assert.equal(M.viewsNumber('1,5 mil millones de vistas'), 1500000000);
  assert.equal(M.viewsNumber(''), 0);
});

test('ageDays entiende «hace…» y «… ago»', () => {
  assert.equal(M.ageDays('hace 3 días'), 3);
  assert.equal(M.ageDays('hace 2 semanas'), 14);
  assert.equal(M.ageDays('Emitido hace 5 horas'), 0);
  assert.equal(M.ageDays('hace 1 mes'), 30);
  assert.equal(M.ageDays('3 days ago'), 3);
  assert.equal(M.ageDays('hace 2 años'), 730);
  assert.equal(M.ageDays(''), null);
});

test('popularOrder: lo más visto del mes, sin Shorts ni lo de Tendencias', () => {
  const pool = [
    v('a', { views: '10 K vistas', published: 'hace 3 días' }),
    v('b', { views: '2 M de vistas', published: 'hace 2 semanas' }),
    v('c', { views: '5 M de vistas', published: 'hace 2 meses' }),
    v('d', { views: '900 K vistas', published: 'hace 1 día', short: true }),
    v('e', { views: '3 M de vistas', published: '' }),
    v('t', { views: '9 M de vistas', published: 'hace 1 día' }),
  ];
  assert.deepEqual(M.popularOrder(pool, new Set(['t'])).map((x) => x.id), ['e', 'b', 'a']);
});

test('newestOrder: últimos 14 días, lo más nuevo primero', () => {
  const pool = [
    v('a', { published: 'hace 10 días', views: '1 K vistas' }),
    v('b', { published: 'hace 2 horas', views: '5 K vistas' }),
    v('c', { published: 'hace 3 semanas' }),
    v('d', { published: 'hace 2 días' }),
  ];
  assert.deepEqual(M.newestOrder(pool).map((x) => x.id), ['b', 'd', 'a']);
});

test('isMix: mixes y conciertos de 10 min o más', () => {
  assert.equal(M.isMix(v('a', { title: 'Mix cumbia 2026', seconds: 3600 })), true);
  assert.equal(M.isMix(v('b', { title: 'Concierto completo en vivo', seconds: 5400 })), true);
  assert.equal(M.isMix(v('c', { title: 'Mix cumbia 2026', seconds: 200 })), false);
  assert.equal(M.isMix(v('d', { title: 'Cómo hacer pan casero', seconds: 900 })), false);
  assert.equal(M.isMix(v('e', { title: 'Grandes éxitos de los 80', seconds: 2400 })), true);
  assert.equal(M.isMix(v('f', { title: 'Mixer de cocina reseña', seconds: 900 })), false);
  assert.equal(M.isMix(v('g', { title: 'Mix', seconds: 900, live: true })), false);
});

test('short recorta títulos largos', () => {
  assert.equal(M.short('Un título bastante largo para la tarjeta del carrusel', 20), 'Un título bastante…');
});
