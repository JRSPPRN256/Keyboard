import test from 'node:test';
import assert from 'node:assert/strict';
import { SWIPE } from '../src/layouts.mjs';
import { ASPECT, Lexicon, clarity, geometry, nearest, sampleTraces, speed } from '../src/swipe.mjs';

const near = (a, b, e = 1e-6) => assert.ok(Math.abs(a - b) < e, `${a} != ${b}`);
const qwerty = geometry(SWIPE.qwerty.rows);
const words = (...list) => new Lexicon(list.map((w) => (typeof w === 'string' ? { trace: w, weight: 1 } : w)));

test('rows are centred like the IME: row 2 is shifted by 0.5 key and row 3 by 1.5', () => {
  const at = (c) => [qwerty.x[c.charCodeAt(0) - 97], qwerty.y[c.charCodeAt(0) - 97]];
  assert.deepEqual(at('q'), [0.5, 0.5 * ASPECT]);
  assert.deepEqual(at('a'), [1, 1.5 * ASPECT]);
  assert.deepEqual(at('z'), [2, 2.5 * ASPECT]);
});

test('time of a straight stroke is the CLC power law', () => {
  const { ms, path } = speed(words('qp'), qwerty);
  near(path, 9);
  near(ms, 68.8 * (9 * 6.22) ** 0.469);
});

test('time and path are averages over words by frequency', () => {
  const { path } = speed(words({ trace: 'qp', weight: 3 }, { trace: 'qw', weight: 1 }), qwerty);
  near(path, (3 * 9 + 1) / 4);
});

test('words that have the same letters are one entry', () => {
  const l = words({ trace: 'to', weight: 1 }, { trace: 'to', weight: 2 }, { trace: 'at', weight: 1 });
  assert.deepEqual([...l.traces], ['to', 'at']);
  near(l.weight[0], 0.75);
});

test('sample points are evenly spaced and end on the last key', () => {
  const p = sampleTraces(words('qep'), qwerty, 10);
  near(p[0], 0.5);
  near(p[2], 1.5, 1e-5);
  near(p[18], 9.5, 1e-5);
});

test('or and our have the same ideal trace on QWERTY, the example in the paper', () => {
  const l = words('our', 'or', 'zebra');
  const { distance, neighbour } = nearest(l, qwerty);
  const our = l.traces.indexOf('our');
  assert.equal(l.traces[neighbour[our]], 'or');
  near(distance[our], 0);
  near(distance[l.traces.indexOf('zebra')], qwerty.diagonal);
});

test('nearest neighbours match a plain search over all pairs', () => {
  const list = ['the', 'then', 'tie', 'toe', 'rhe', 'and', 'ans', 'snd', 'abd', 'this', 'thus', 'his', 'hus', 'was', 'saw', 'qas'];
  const l = words(...list);
  const n = 40;
  const pts = sampleTraces(l, qwerty, n);
  const key = (i, end) => l.keys[end ? l.start[i + 1] - 1 : l.start[i]];
  const close = (a, b) => Math.hypot(qwerty.x[a] - qwerty.x[b], qwerty.y[a] - qwerty.y[b]) <= qwerty.diagonal + 1e-9;
  const { distance } = nearest(l, qwerty);
  for (let i = 0; i < l.size; i++) {
    let best = qwerty.diagonal;
    for (let o = 0; o < l.size; o++) {
      if (o === i || !close(key(i, false), key(o, false)) || !close(key(i, true), key(o, true))) continue;
      let sum = 0;
      for (let p = 0; p < n; p++) sum += Math.hypot(pts[(i * n + p) * 2] - pts[(o * n + p) * 2], pts[(i * n + p) * 2 + 1] - pts[(o * n + p) * 2 + 1]);
      best = Math.min(best, sum / n);
    }
    near(distance[i], best, 1e-6);
  }
});

test('clarity is higher when confusable words are far apart', () => {
  const l = words('or', 'our');
  // The same rows with u and x swapped: u leaves the line between o and r.
  const apart = geometry(['qwertyxiop', 'asdfghjkl', 'zucvbnm']);
  assert.ok(clarity(l, apart) > clarity(l, qwerty));
});
