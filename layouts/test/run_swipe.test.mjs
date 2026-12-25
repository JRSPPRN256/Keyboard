import test from 'node:test';
import assert from 'node:assert/strict';
import { canonical, finalists, moved, promising, swaps } from '../run_swipe.mjs';
import { LETTERS, SWIPE, checkLayout } from '../src/layouts.mjs';

const jun = SWIPE.jun.rows;

test('a layout and its mirror image are one layout', () => {
  assert.equal(canonical(jun), canonical(jun.map((r) => [...r].reverse().join(''))));
  assert.notEqual(canonical(jun), canonical(SWIPE.qwerty.rows));
});

test('swaps give every layout that differs in two letters', () => {
  const all = swaps(jun);
  assert.equal(new Set(all.map((r) => r.join())).size, 325);
  for (const r of all) { checkLayout(r, LETTERS, [10, 9, 7]); assert.equal(moved(r, jun), 2); }
});

test('the finalists are the references, the best few, and the best for each number of swaps', () => {
  const ranked = ['search 1', 'near 4', 'search 1', 'search 2', 'near 4', 'near 1', 'jun', 'near 1', 'qwerty'].map((from, n) => ({ from, n }));
  assert.deepEqual(finalists(ranked, 3).map((l) => l.n), [6, 8, 0, 1, 2, 5]);
});

test('promising layouts come from different runs, and need an estimate of misreadings', () => {
  const l = (price, seed, ms, risk) => ({ price, seed, ms, risk });
  const found = [l(0, 1, 1000, 0), l(2000, 1, 1400, 0.04), l(2000, 1, 1401, 0.04), l(2000, 1, 1402, 0.04), l(2000, 2, 1300, 0.2), l(800, 1, 1390, 0.05)];
  assert.deepEqual(promising(found).map((x) => x.ms), [1400, 1401, 1390, 1300]);
});
