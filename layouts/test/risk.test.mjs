import test from 'node:test';
import assert from 'node:assert/strict';
import { buildTrie, random } from '../src/decoder.mjs';
import { SWIPE } from '../src/layouts.mjs';
import { RISK, Risk, rivals } from '../src/risk.mjs';
import { Lexicon, geometry, sampleTraces } from '../src/swipe.mjs';

const qwerty = geometry(SWIPE.qwerty.rows);
const riskOf = (words, targets, geo = qwerty) => new Risk(rivals({ words, trie: buildTrie(words), targets })).measure(geo);

test('the risk equals the sum over all rivals', () => {
  const rnd = random(3);
  const syllables = ['ka', 'ta', 'na', 'ha', 'ku', 'tu', 'ki', 'si', 'to', 'no', 'de', 'su', 'the', 'ing', 'er'];
  const traces = new Set();
  while (traces.size < 400) traces.add(Array.from({ length: 1 + Math.floor(rnd() * 3) }, () => syllables[Math.floor(rnd() * syllables.length)]).join('').replace(/(.)\1+/g, '$1'));
  const words = [...traces].map((trace, i) => (i % 3 ? { trace, ja: 2000 + 10 * i } : { trace, en: 2000 + 10 * i }));
  const targets = Array.from({ length: 60 }, (_, i) => ({ word: i * 5, context: i % 3, weight: 1 + (i % 4) }));
  for (const rows of Object.values(SWIPE).map((l) => l.rows)) {
    const geo = geometry(rows);
    const { prior } = buildTrie(words);
    // One word each, so that the lexicon does not change the order.
    const points = words.map((w) => sampleTraces(new Lexicon([{ trace: w.trace, weight: 1 }]), geo, RISK.samples));
    const length = (t) => { let s = 0; for (let j = 1; j < t.length; j++) s += Math.hypot(...['x', 'y'].map((c) => geo[c][t.charCodeAt(j) - 97] - geo[c][t.charCodeAt(j - 1) - 97])); return s; };
    const close = (a, b) => Math.hypot(geo.x[a.charCodeAt(0) - 97] - geo.x[b.charCodeAt(0) - 97], geo.y[a.charCodeAt(0) - 97] - geo.y[b.charCodeAt(0) - 97]) <= geo.diagonal + 1e-9;
    let [sum, all] = [0, 0];
    for (const t of targets) {
      const own = words[t.word].trace;
      let r = 0;
      words.forEach((w, o) => {
        if (o === t.word || !close(own[0], w.trace[0]) || !close(own.at(-1), w.trace.at(-1))) return;
        let d = 0;
        for (let p = 0; p < RISK.samples; p++) d += Math.min(RISK.cap, (points[o][p * 2] - points[t.word][p * 2]) ** 2 + (points[o][p * 2 + 1] - points[t.word][p * 2 + 1]) ** 2);
        const margin = (RISK.scale * (length(own) + 1) / RISK.samples) * d + prior[t.context][o] - prior[t.context][t.word];
        if (margin < RISK.limit) r += Math.exp(-RISK.sharpness * margin);
      });
      sum += t.weight * Math.min(1, r);
      all += t.weight;
    }
    const found = riskOf(words, targets, geo);
    assert.ok(sum > 0 && Math.abs(found / (sum / all) - 1) < 0.005, `${found} ${sum / all}`);
  }
});

test('a word with a close rival is riskier when the rival is common, and safe when it is alone', () => {
  // On QWERTY "to" and "ro" are neighbours.
  const target = [{ word: 0, context: 2, weight: 1 }];
  const common = riskOf([{ trace: 'to', en: 3000 }, { trace: 'ro', en: 3000 }], target);
  const rare = riskOf([{ trace: 'to', en: 3000 }, { trace: 'ro', en: 5000 }], target);
  assert.ok(common > rare && rare > 0, `${common} ${rare}`);
  assert.equal(riskOf([{ trace: 'to', en: 3000 }, { trace: 'za', en: 3000 }], target), 0);
});
