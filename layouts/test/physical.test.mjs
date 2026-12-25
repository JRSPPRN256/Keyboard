import test from 'node:test';
import assert from 'node:assert/strict';
import { PHYSICAL } from '../src/layouts.mjs';
import { CODES, Counts, FINGERS, HANDS, N, describe, finger, homeOf, load, pace, placement, positionOf, toRows } from '../src/physical.mjs';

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

test('finger shares add up to one and give the weighted load', () => {
  const c = counts('the quick brown fox jumps over the lazy dog.');
  const d = describe(qwerty, c);
  near(d.fingers.reduce((a, b) => a + b, 0), 1);
  near(load(qwerty, c, new Array(8).fill(1)), 1);
  const weights = [1.6, 1.25, 1.05, 1, 1, 1.05, 1.25, 1.6];
  near(load(qwerty, c, weights), d.fingers.reduce((a, x, f) => a + x * weights[f], 0));
});

test('pace is the average transition time', () => {
  const times = new Float64Array(N * N).fill(100);
  times[positionOf.get('KeyA') * N + positionOf.get('KeyB')] = 200;
  near(pace(qwerty, counts('ab', 'cd'), times), 150);
});

test('with the right hand one key to the left, H is on the home key of the index finger', () => {
  const only = (s, hands) => describe(qwerty, counts(s), hands);
  assert.equal(only('hh', HANDS.standard).inner, 1);
  assert.equal(only('hh', HANDS.shifted).inner, 0);
  assert.equal(only('jh', HANDS.standard).sameFinger, 1);
  assert.equal(only('jh', HANDS.shifted).sameFinger, 0);
  // L and ; are both the little finger's now, and they are two keys.
  assert.equal(only('l;', HANDS.shifted).sameFinger, 1);
  assert.equal(load(qwerty, counts('l'), [1, 1, 1, 1, 1, 1, 1.25, 1.6], HANDS.shifted), 1.6);
});
