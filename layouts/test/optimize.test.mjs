import test from 'node:test';
import assert from 'node:assert/strict';
import { LETTERS, SWIPE, checkLayout } from '../src/layouts.mjs';
import { addToFront, annealPairs, annealSwipe } from '../src/optimize.mjs';
import { Lexicon, clarity, geometry, speed } from '../src/swipe.mjs';
import { random } from '../src/decoder.mjs';

test('annealing finds the best of all placements of six keys', () => {
  const n = 6;
  const rnd = random(5);
  const flow = Float64Array.from({ length: n * n }, () => rnd());
  const cost = Float64Array.from({ length: n * n }, () => rnd());
  const value = (at) => { let s = 0; for (let a = 0; a < n; a++) for (let b = 0; b < n; b++) s += flow[a * n + b] * cost[at[a] * n + at[b]]; return s; };
  let best = Infinity;
  const all = (rest, at) => { if (rest.length === 0) best = Math.min(best, value(at)); rest.forEach((p, i) => all([...rest.slice(0, i), ...rest.slice(i + 1)], [...at, p])); };
  all([0, 1, 2, 3, 4, 5], []);
  const found = annealPairs({ n, flow, cost, start: [0, 1, 2, 3, 4, 5], steps: 20000 });
  assert.ok(Math.abs(found.cost - best) < 1e-9, `${found.cost} ${best}`);
  assert.ok(Math.abs(value(found.at) - found.cost) < 1e-9);
});

test('fixed keys do not move', () => {
  const n = 6;
  const flow = new Float64Array(36).fill(1);
  const cost = Float64Array.from({ length: 36 }, (_, i) => i % 7);
  const { at } = annealPairs({ n, flow, cost, start: [0, 1, 2, 3, 4, 5], fixed: [1, 4], steps: 5000 });
  assert.equal(at[1], 1);
  assert.equal(at[4], 4);
  assert.deepEqual([...at].sort(), [0, 1, 2, 3, 4, 5]);
});

test('a front keeps only layouts that no other beats', () => {
  const front = [];
  addToFront(front, { ms: 10, clarity: 1 });
  addToFront(front, { ms: 12, clarity: 2 });
  assert.equal(addToFront(front, { ms: 13, clarity: 1.5 }), false);
  addToFront(front, { ms: 9, clarity: 1.5 });
  assert.deepEqual(front.map((f) => f.ms).sort(), [12, 9]);
});

test('the swipe search returns valid layouts that beat QWERTY on its own words', () => {
  const list = ['the', 'and', 'you', 'that', 'was', 'for', 'are', 'with', 'his', 'they', 'kyou', 'desu', 'masu', 'kore', 'sore', 'watasi'];
  const lexicon = new Lexicon(list.map((trace, i) => ({ trace, weight: list.length - i })));
  const qwerty = geometry(SWIPE.qwerty.rows);
  const reference = { ms: speed(lexicon, qwerty).ms, clarity: clarity(lexicon, qwerty) };
  const front = annealSwipe({ lexicon, reference, balance: 0.3, steps: 1500 });
  for (const f of front) checkLayout(f.rows, LETTERS, [10, 9, 7]);
  assert.ok(front.some((f) => f.ms < reference.ms * 0.8));
});
