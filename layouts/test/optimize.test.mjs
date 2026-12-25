import test from 'node:test';
import assert from 'node:assert/strict';
import { LETTERS, SWIPE, checkLayout } from '../src/layouts.mjs';
import { annealPairs, annealSwipe } from '../src/optimize.mjs';
import { Lexicon, geometry, speed } from '../src/swipe.mjs';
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

const list = ['the', 'and', 'you', 'that', 'was', 'for', 'are', 'with', 'his', 'they', 'kyou', 'desu', 'masu', 'kore', 'sore', 'watasi'];
const lexicon = new Lexicon(list.map((trace, i) => ({ trace, weight: list.length - i })));
const time = (rows) => speed(lexicon, geometry(rows)).ms;

test('the swipe search returns valid layouts that beat QWERTY on its own words, best first', () => {
  const found = annealSwipe({ lexicon, price: 0, steps: 3000 });
  for (const f of found) {
    checkLayout(f.rows, LETTERS, [10, 9, 7]);
    assert.ok(Math.abs(f.ms - time(f.rows)) < 1e-9);
  }
  assert.ok(found[0].ms < time(SWIPE.qwerty.rows) * 0.75, `${found[0].ms}`);
  assert.deepEqual(found.map((f) => f.cost), found.map((f) => f.cost).sort((a, b) => a - b));
});

test('the search weighs risk by its price', () => {
  // A stand-in for the risk of misreading: the common letters h and t are safe only at the two ends of the top row.
  const h = 7;
  const t = 19;
  const risk = { measure: (geo) => (Math.hypot(geo.x[h] - 0.5, geo.y[h] - 0.7) + Math.hypot(geo.x[t] - 9.5, geo.y[t] - 0.7)) / 20 };
  const cheap = annealSwipe({ lexicon, risk, price: 0, steps: 3000 })[0];
  const dear = annealSwipe({ lexicon, risk, price: 20000, steps: 3000 })[0];
  assert.ok(risk.measure(geometry(cheap.rows)) > 0.1);
  assert.equal(dear.rows[0][0] + dear.rows[0][9], 'ht');
  assert.ok(Math.abs(dear.cost - dear.ms) < 1e-9 && dear.ms > cheap.ms);
  const start = ['qwertyuiop', 'asdfghjkl', 'zxcvbnm'];
  const near = annealSwipe({ lexicon, risk, price: 1, start, steps: 50, hot: 0.001, cold: 0.001 })[0];
  assert.ok(near.cost < time(start) + risk.measure(geometry(start)));
});
