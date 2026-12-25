import test from 'node:test';
import assert from 'node:assert/strict';
import { seasonFor, seasonNow, looksLikeMusic } from '../src/season.js';

test('temporadas por fecha', () => {
  assert.equal(seasonFor(12, 24).title, 'Especial de Navidad');
  assert.equal(seasonFor(12, 25).title, 'Especial de Navidad');
  assert.equal(seasonFor(12, 26).title, 'Especial de Año Nuevo');
  assert.equal(seasonFor(1, 6).title, 'Especial de Año Nuevo');
  assert.equal(seasonFor(1, 7), null);
  assert.equal(seasonFor(7, 28).title, 'Especial de Fiestas Patrias');
  assert.equal(seasonFor(3, 3), null);
});
test('la fecha es la de Lima', () => {
  // 26 dic 03:00 UTC = 25 dic 22:00 en Lima: sigue siendo Navidad
  assert.equal(seasonNow(Date.UTC(2026, 11, 26, 3)).title, 'Especial de Navidad');
  assert.equal(seasonNow(Date.UTC(2026, 11, 26, 6)).title, 'Especial de Año Nuevo');
});
test('música para escuchar de nuevo', () => {
  assert.ok(looksLikeMusic({ title: 'Cazzu - Por Este Amor (Official Video)' }));
  assert.ok(looksLikeMusic({ title: 'MIX ROCK EN ESPAÑOL' }));
  assert.ok(!looksLikeMusic({ title: 'Cómo arreglar un auto' }));
  assert.ok(!looksLikeMusic({ title: 'Cumbia', short: true }));
});
