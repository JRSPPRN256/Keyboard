import test from 'node:test';
import assert from 'node:assert/strict';
import { SWIPE } from '../src/layouts.mjs';
import { Trie, WEIGHTS, buildTrie, noisyTrace, random, resample, simulate } from '../src/decoder.mjs';
import { geometry } from '../src/swipe.mjs';

const near = (a, b, e = 1e-9) => assert.ok(Math.abs(a - b) < e, `${a} != ${b}`);
const qwerty = geometry(SWIPE.qwerty.rows);
/** A trie over Japanese words. All have the same cost unless given as [trace, cost]. */
const trieOf = (...list) => new Trie(buildTrie(list.map((w) => (typeof w === 'string' ? { trace: w, ja: 1000 } : { trace: w[0], ja: w[1] }))));
const code = (w) => Uint8Array.from(w, (c) => c.charCodeAt(0) - 97);

test('a trace without noise is read as its own word', () => {
  const list = ['the', 'kyouha', 'kensaku', 'sports', 'desu', 'suketo', 'gogle', 'was', 'training'];
  const trie = trieOf(...list);
  for (const w of list) {
    const found = trie.decode(noisyTrace(code(w), qwerty, random(1), 0), qwerty);
    assert.equal(list[found[0].word], w);
  }
});

test('the shape cost equals the best assignment of letters to points', () => {
  const w = WEIGHTS;
  const word = 'tes';
  const keys = [...code(word)];
  const trace = noisyTrace(keys, qwerty, random(7), 0.4);
  const n = trace.x.length;
  const hit = (k, t) => {
    const s = t === 0 || t === n - 1 ? w.endSigma : w.keySigma;
    return ((trace.x[t] - qwerty.x[k]) ** 2 + (trace.y[t] - qwerty.y[k]) ** 2) / (2 * s * s);
  };
  const off = (a, b, t) => {
    const vx = qwerty.x[b] - qwerty.x[a];
    const vy = qwerty.y[b] - qwerty.y[a];
    const u = Math.min(1, Math.max(0, ((trace.x[t] - qwerty.x[a]) * vx + (trace.y[t] - qwerty.y[a]) * vy) / (vx * vx + vy * vy)));
    const d2 = (trace.x[t] - qwerty.x[a] - u * vx) ** 2 + (trace.y[t] - qwerty.y[a] - u * vy) ** 2;
    return w.lineWeight * Math.min(d2 / (2 * w.lineSigma ** 2), w.lineCap);
  };
  const between = (a, b, from, to) => { let c = 0; for (let t = from + 1; t < to; t++) c += off(a, b, t); return c; };
  let best = Infinity;
  for (let mid = 0; mid < n; mid++) {
    best = Math.min(best, hit(keys[0], 0) + between(keys[0], keys[1], 0, mid) + hit(keys[1], mid)
      + between(keys[1], keys[2], mid, n - 1) + hit(keys[2], n - 1));
  }
  const path = Math.hypot(qwerty.x[keys[0]] - qwerty.x[keys[1]], qwerty.y[keys[0]] - qwerty.y[keys[1]])
    + Math.hypot(qwerty.x[keys[1]] - qwerty.x[keys[2]], qwerty.y[keys[1]] - qwerty.y[keys[2]]);
  const length = ((trace.length - path) / (w.lengthSigma + w.lengthSlack * path)) ** 2 / 2;
  const [found] = trieOf(word).decode(trace, qwerty);
  near(found.shape, best + length);
});

test('dropping branches early does not change the best three words', () => {
  const rnd = random(11);
  const syllables = ['ka', 'ta', 'na', 'ha', 'ku', 'tu', 'ki', 'si', 'to', 'no', 'de', 'su', 'the', 'ing', 'er'];
  const list = new Set();
  while (list.size < 150) list.add(Array.from({ length: 1 + Math.floor(rnd() * 3) }, () => syllables[Math.floor(rnd() * syllables.length)]).join('').replace(/(.)\1+/g, '$1'));
  const words = [...list].map((trace, i) => [trace, 500 * Math.log(i + 1)]);
  const all = trieOf(...words);
  const alone = words.map((w) => trieOf(w));
  for (let n = 0; n < 40; n++) {
    const [target] = words[Math.floor(rnd() * words.length)];
    const trace = noisyTrace(code(target), qwerty, random(n), 0.35);
    const plain = alone.flatMap((t, j) => t.decode(trace, qwerty, { count: 1 }).map((f) => ({ word: j, score: f.score }))).sort((a, b) => a.score - b.score).slice(0, 3);
    const found = all.decode(trace, qwerty);
    assert.deepEqual(found.map((f) => f.score.toFixed(9)), plain.map((f) => f.score.toFixed(9)));
  }
});

test('between two words with the same trace the frequent one wins', () => {
  const [found] = trieOf(['or', 4000], ['our', 2000]).decode(noisyTrace(code('or'), qwerty, random(1), 0), qwerty);
  assert.equal(found.word, 1);
});

test('the language of the word before decides between Japanese and English', () => {
  // On QWERTY "to" and "ro" are next to each other, and a trace from between t and r fits both.
  const trie = new Trie(buildTrie([{ trace: 'to', en: 3000 }, { trace: 'ro', ja: 3000 }]));
  const xs = [4, 8.5];
  const ys = [qwerty.y[19], qwerty.y[14]];
  const first = (context) => trie.decode(resample(xs, ys), qwerty, { context })[0].word;
  assert.deepEqual([first(1), first(2)], [1, 0]);
});

test('resampled points are 0.3 key widths apart or closer, at most 96', () => {
  const r = resample([0, 3], [0, 4]);
  assert.equal(r.x.length, 18);
  assert.equal(resample([0, 100], [0, 0]).x.length, 96);
});

test('noise lowers accuracy, and the same seed gives the same result', () => {
  const list = ['the', 'then', 'tie', 'toe', 'and', 'ans', 'this', 'thus', 'his', 'was', 'saw', 'wad', 'sad', 'dad', 'far', 'fat'];
  const trie = trieOf(...list);
  const tokens = Array.from({ length: 800 }, (_, n) => ({ trace: list[n % 16], word: n % 16, context: 0 }));
  const rate = (sigma) => simulate(trie, qwerty, tokens, { sigma }).first.reduce((a, b) => a + b, 0) / tokens.length;
  assert.equal(rate(0.3), rate(0.3));
  assert.ok(rate(0) > rate(0.3) && rate(0.3) > rate(0.6), `${rate(0)} ${rate(0.3)} ${rate(0.6)}`);
});
