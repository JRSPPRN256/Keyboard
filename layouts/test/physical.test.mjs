import test from 'node:test';
import assert from 'node:assert/strict';
import { PHYSICAL } from '../src/layouts.mjs';
import { CODES, Counts, FINGERS, describe, finger, homeOf, placement, positionOf, toRows } from '../src/physical.mjs';

const near = (a, b, e = 1e-9) => assert.ok(Math.abs(a - b) < e, `${a} != ${b}`);
const qwerty = placement(PHYSICAL.qwerty.rows);
const counts = (...streams) => new Counts().addStreams(streams, 1);

test('positions, key codes and fingers follow touch typing', () => {
  assert.equal(CODES.length, 30);
  assert.equal(positionOf.get('KeyF'), 13);
  assert.equal(positionOf.get('Semicolon'), 19);
  assert.equal(positionOf.get('Slash'), 29);
  const by = (codes) => codes.map((c) => FINGERS[finger(positionOf.get(c))]).join(' ');
  assert.equal(by(['KeyA', 'KeyS', 'KeyD', 'KeyF', 'KeyG', 'KeyH', 'KeyJ', 'KeyK', 'KeyL', 'Semicolon']), 'LP LR LM LI LI RI RI RM RR RP');
  assert.deepEqual(FINGERS.map((_, f) => CODES[homeOf(f)]), ['KeyA', 'KeyS', 'KeyD', 'KeyF', 'KeyJ', 'KeyK', 'KeyL', 'Semicolon']);
});

test('placement and rows are inverse', () => {
  for (const l of Object.values(PHYSICAL)) assert.deepEqual(toRows(placement(l.rows)), l.rows);
});

test('counts skip over keys outside the 30, and pairs do not cross them', () => {
  const c = counts('ab c');
  const pairs = c.bi.reduce((a, b) => a + b, 0);
  near(c.uni.reduce((a, b) => a + b, 0), 1);
  near(pairs, 1 / 3);
  near(c.tri.reduce((a, b) => a + b, 0), 0);
});

test('same-finger pairs, scissors, sideways reaches and alternation on QWERTY', () => {
  const only = (s) => describe(qwerty, counts(s));
  assert.equal(only('de').sameFinger, 1);
  assert.equal(only('dd').sameFinger, 0);
  assert.equal(only('ce').sameFinger, 1);
  assert.equal(only('ex').scissors, 1);
  assert.equal(only('es').scissors, 0);
  assert.equal(only('dg').lateral, 1);
  assert.equal(only('df').lateral, 0);
  assert.equal(only('dk').alternate, 1);
});

test('rolls and redirects', () => {
  const only = (s) => describe(qwerty, counts(s));
  assert.equal(only('asj').rollIn, 1);
  assert.equal(only('saj').rollOut, 1);
  assert.equal(only('jsa').rollOut, 1);
  assert.equal(only('sad').redirect, 1);
  assert.equal(only('asd').redirect, 0);
});

test('finger shares add up to one', () => {
  near(describe(qwerty, counts('the quick brown fox jumps over the lazy dog.')).fingers.reduce((a, b) => a + b, 0), 1);
});
