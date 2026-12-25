import test from 'node:test';
import assert from 'node:assert/strict';
import { normal, random } from '../src/decoder.mjs';
import { charPosition, syllable } from '../src/fingering.mjs';
import { KEYS30, PHYSICAL } from '../src/layouts.mjs';
import { FINGERINGS, MOVES, crosses, fit, frequencies, moveTable, prepareText, resample, typeText } from '../src/motor.mjs';
import { FINGERS, finger, placement } from '../src/physical.mjs';

const close = (a, b, e) => assert.ok(Math.abs(a - b) < e, `${a} is not within ${e} of ${b}`);
const equal = new Array(8).fill(1);
const at = (a) => charPosition(a);
const F = (n) => FINGERS.indexOf(n);

/** Pairs of a typist on QWERTY with standard fingers: consonant to vowel is quick, same finger slow, direction does nothing. */
function typist({ same = 0.5, cv = -0.6 } = {}) {
  const rnd = random(5);
  const out = [];
  for (let i = 0; i < 6000; i++) {
    const [a, b] = [0, 0].map(() => 'aiueokstnhmyrwgdbpcfjl'[Math.floor(rnd() * 22)]);
    const [p, q] = [at(a), at(b)];
    const [f, g] = [finger(p), finger(q)];
    const x = { group: `g${i % 80}`, lang: 'ja', a, b, p, q, f, g, rep: 1, place: 1, frequency: 0 };
    x.ms = Math.exp(5 + (syllable(a, b) === 'cv' ? cv : 0) + same * MOVES.same(x) + 0.2 * normal(rnd));
    out.push(x);
  }
  return out;
}

test('the fit tells moves from language: a direction that only looks quick gets no effect', () => {
  const coef = fit(typist());
  close(coef.same, 0.5, 0.04);
  close(coef.cv, -0.6, 0.04);
  close(coef.outward, 0, 0.04);
  close(coef.rightLittle, 0, 0.06);
});

test('drawing again keeps whole groups', () => {
  const pairs = typist().slice(0, 800);
  const again = resample(pairs, 1);
  const size = (l, g) => l.filter((x) => x.group === g).length;
  for (const g of new Set(again.map((x) => x.group))) assert.equal(size(again, g) % size(pairs, g), 0);
});

test('fingers of one hand do not cross, but may share a column', () => {
  assert.equal(crosses(at('d'), F('LI'), at('e'), F('LM')), false);
  assert.equal(crosses(at('f'), F('LM'), at('s'), F('LI')), true);
  assert.equal(crosses(at('u'), F('RM'), at('o'), F('RI')), true);
  assert.equal(crosses(at('k'), F('RI'), at('i'), F('RM')), false);
  assert.equal(crosses(at('f'), F('LM'), at('j'), F('RI')), false);
});

const coef = { ...fit(typist()), outward: 0 };
const moves = moveTable(coef);
const frequency = () => 0;
const text = (s) => prepareText([{ text: s, lang: 'ja', weight: 1 }], coef, frequency, KEYS30);

test('the cost of a text equals the best of all finger choices', () => {
  const place = placement(PHYSICAL.cuyz.rows);
  const allowed = FINGERINGS.free.allowed();
  const weights = [1.6, 1.25, 1.05, 1, 1, 1.05, 1.25, 1.6];
  const lines = text('sinkou');
  const [{ at: keys, ms }] = lines;
  let best = Infinity;
  const walk = (i, f, cost) => {
    if (i === keys.length) { best = Math.min(best, cost); return; }
    const q = place[keys[i]];
    for (const g of allowed[q]) walk(i + 1, g, cost + ms[i] * weights[g] * (i ? moves[(place[keys[i - 1]] * 8 + f) * 240 + q * 8 + g] : 1));
  };
  walk(0, 0, 0);
  close(typeText(lines, place, { moves, allowed, weights }).cost, best / 6, 1e-9);
});

test('with one finger per key the shares are those of the layout, and a space starts afresh', () => {
  const allowed = FINGERINGS.standard.allowed();
  const r = typeText(text('de de'), placement(PHYSICAL.qwerty.rows), { moves, allowed, weights: equal });
  assert.equal(r.kinds.same, 1);
  close(r.fingers[F('LM')], 1, 1e-9);
  assert.equal(r.cost, r.ms);
  const heavy = typeText(text('de de'), placement(PHYSICAL.qwerty.rows), { moves, allowed, weights: equal.map((w) => 2 * w) });
  close(heavy.cost, 2 * r.ms, 1e-9);
  close(heavy.ms, r.ms, 1e-9);
});

test('free fingers reach their own columns and the next ones', () => {
  const free = FINGERINGS.free.allowed();
  const names = (c) => free[at(c)].map((f) => FINGERS[f]).join(' ');
  assert.equal(names('o'), 'RM RR RP');
  assert.equal(names('y'), 'LI RI');
  assert.equal(names('a'), 'LP LR');
  for (let p = 0; p < 30; p++) assert.ok(free[p].includes(finger(p)));
});

test('frequencies count pairs inside words by language', () => {
  const f = frequencies([{ text: 'ka ka', lang: 'ja', weight: 1 }, { text: 'the', lang: 'en', weight: 1 }]);
  close(f('k', 'a', 'ja'), 3, 1e-3);
  close(f('t', 'h', 'en'), Math.log10(500), 1e-3);
  assert.ok(f('t', 'h', 'ja') < 0);
});
