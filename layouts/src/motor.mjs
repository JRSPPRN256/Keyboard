// How long one key press takes after another, learned from the person's own typing, and what a layout costs with it.
//
// The time of a pair is modelled as log(ms) = language part + move part.
// - The language part belongs to the letters and goes with them to a new layout: consonant to vowel is quick because
//   the two are one kana or one syllable, and frequent pairs are quick because they are practised.
// - The move part belongs to the keys and fingers: same finger, same hand, direction, row, sideways reach.
// Without the language part the moves look wrong: on QWERTY most outward rolls of the right hand are consonant to
// vowel (ni, ho, ko), so a plain mean calls outward rolls twice as fast as inward ones.

import { HAND, RANK, charPosition, classify, syllable } from './fingering.mjs';
import { random } from './decoder.mjs';
import { finger, homeOf } from './physical.mjs';

const SHIFT = [0, 0.25, 0.75];
/** Horizontal place of a key in key widths. The rows of a common keyboard are shifted. */
export const place = (p) => (p % 10) + SHIFT[Math.floor(p / 10)];
const row = (p) => Math.floor(p / 10);

export const LANGUAGE = {
  japanese: (x) => +(x.lang !== 'en'),
  cv: (x) => +(syllable(x.a, x.b) === 'cv'),
  cc: (x) => +(syllable(x.a, x.b) === 'cc'),
  vv: (x) => +(syllable(x.a, x.b) === 'vv'),
  frequency: (x) => x.frequency,
};
const rolls = (x) => { const k = classify(x.p, x.f, x.q, x.g); return k === 'outward' ? 1 : k === 'inward' ? -1 : 0; };
export const MOVES = {
  repeat: (x) => +(x.p === x.q),
  same: (x) => +(x.p !== x.q && x.f === x.g),
  roll: (x) => Math.abs(rolls(x)),
  /** Half of the difference between outward and inward. */
  outward: (x) => rolls(x) / 2,
  rollRows: (x) => Math.abs(rolls(x) * (row(x.p) - row(x.q))),
  top: (x) => +(row(x.q) === 0),
  bottom: (x) => +(row(x.q) === 2),
  inner: (x) => +(x.q % 10 === 4 || x.q % 10 === 5),
};
/** Things about the test that a layout has no part in. */
const TEST = {
  sentence: (x) => +(x.rep === 3), firstTry: (x) => +(x.rep === 0), start: (x) => +(x.place === 0), slip: (x) => +Boolean(x.slip),
};
/** Presses with the little and ring fingers, which say how much slower those fingers are. */
const FINGER = { ring: (x) => +(RANK(x.g) === 1), leftLittle: (x) => +(x.g === 0), rightLittle: (x) => +(x.g === 7) };
const ALL = { one: () => 1, ...LANGUAGE, ...MOVES, ...TEST, ...FINGER };
export const NAMES = Object.keys(ALL);

/** Least squares on log(ms), with a slight pull of every effect towards none. */
export function fit(pairs, { ridge = 1 } = {}) {
  const k = NAMES.length;
  const m = Array.from({ length: k }, () => new Float64Array(k + 1));
  for (const x of pairs) {
    const v = NAMES.map((n) => ALL[n](x));
    const y = Math.log(x.ms);
    for (let i = 0; i < k; i++) {
      if (v[i] === 0) continue;
      for (let j = 0; j < k; j++) m[i][j] += v[i] * v[j];
      m[i][k] += v[i] * y;
    }
  }
  for (let i = 1; i < k; i++) m[i][i] += ridge;
  for (let i = 0; i < k; i++) {
    let best = i;
    for (let r = i + 1; r < k; r++) if (Math.abs(m[r][i]) > Math.abs(m[best][i])) best = r;
    [m[i], m[best]] = [m[best], m[i]];
    for (let r = 0; r < k; r++) {
      if (r === i || m[r][i] === 0) continue;
      const u = m[r][i] / m[i][i];
      for (let j = i; j <= k; j++) m[r][j] -= u * m[i][j];
    }
  }
  return Object.fromEntries(NAMES.map((n, i) => [n, m[i][k] / m[i][i]]));
}

/** The pairs with whole words and stretches of text drawn again at random, to see how sure an estimate is. */
export function resample(pairs, seed) {
  const groups = new Map();
  for (const x of pairs) { if (!groups.has(x.group)) groups.set(x.group, []); groups.get(x.group).push(x); }
  const list = [...groups.values()];
  const rnd = random(seed);
  return Array.from({ length: list.length }, () => list[Math.floor(rnd() * list.length)]).flat();
}

/** log10 of how often a pair of letters occurs per 1,000 pairs, by language. */
export function frequencies(streams) {
  const counts = { ja: new Map(), en: new Map() };
  const sums = { ja: 0, en: 0 };
  for (const { text, lang, weight } of streams) {
    const l = lang === 'en' ? 'en' : 'ja';
    for (let i = 1; i < text.length; i++) {
      if (charPosition(text[i - 1]) < 0 || charPosition(text[i]) < 0) continue;
      const pair = text[i - 1] + text[i];
      counts[l].set(pair, (counts[l].get(pair) ?? 0) + weight);
      sums[l] += weight;
    }
  }
  return (a, b, lang) => {
    const l = lang === 'en' ? 'en' : 'ja';
    return Math.log10((1000 * (counts[l].get(a + b) ?? 0)) / sums[l] + 0.05);
  };
}

/**
 * Fingers that may press each key.
 * - standard: the touch typing finger only
 * - habit: the fingers that the person uses for that key position now, at least [share] of the time
 * - free: every finger that reaches the key, as someone would settle on after getting used to a layout
 */
export const FINGERINGS = {
  standard: { label: '標準の指', allowed: () => Array.from({ length: 30 }, (_, p) => [finger(p)]) },
  habit: { label: '今の運指（位置ごと）', allowed: (table, share = 0.15) => table.map((c) => [...c.keys()].filter((f) => c[f] >= share)) },
  free: { label: '自由に選ぶ', allowed: () => Array.from({ length: 30 }, (_, p) => [...Array(8).keys()].filter((f) => reaches(f, p))) },
};
function reaches(f, p) {
  const away = (p % 10) - (homeOf(f) % 10);
  const inwards = f < 4 ? away : -away;
  return RANK(f) === 3 ? inwards >= -1 && inwards <= 2 : Math.abs(away) <= 1;
}

/** Two fingers of one hand cannot swap sides: the one nearer the little finger stays on the outside. */
export function crosses(p, f, q, g) {
  if (f === g || HAND(f) !== HAND(g)) return false;
  const [a, b] = f < g ? [p, q] : [q, p];
  return place(a) > place(b) + 0.5;
}

/**
 * Move part for every key and finger before and after, as a factor on the time. Crossed fingers are possible only by
 * lifting the hand, which counts like using one finger twice.
 */
export function moveTable(coef) {
  const out = new Float64Array(240 * 240);
  for (let p = 0; p < 30; p++) for (let f = 0; f < 8; f++) for (let q = 0; q < 30; q++) for (let g = 0; g < 8; g++) {
    let s = 0;
    for (const n of Object.keys(MOVES)) s += coef[n] * MOVES[n]({ p, f, q, g });
    out[(p * 8 + f) * 240 + q * 8 + g] = Math.exp(crosses(p, f, q, g) ? Math.max(s, coef.same) : s);
  }
  return out;
}

/** Text as numbers: which of the 30 keys, and the time that the language part gives each pair (ms). */
export function prepareText(streams, coef, frequency, keys) {
  const base = new Map();
  return streams.map(({ text, lang, weight }) => {
    const at = Int8Array.from(text, (c) => keys.indexOf(c));
    const ms = new Float64Array(text.length);
    for (let i = 0; i < text.length; i++) {
      if (at[i] < 0) continue;
      const a = i > 0 && at[i - 1] >= 0 ? text[i - 1] : null;
      const id = `${lang}${a ?? '^'}${text[i]}`;
      if (!base.has(id)) {
        let s = coef.one + (lang === 'en' ? 0 : coef.japanese);
        if (a) for (const n of ['cv', 'cc', 'vv', 'frequency']) s += coef[n] * LANGUAGE[n]({ a, b: text[i], lang, frequency: frequency(a, text[i], lang) });
        base.set(id, Math.exp(s));
      }
      ms[i] = base.get(id);
    }
    return { at, ms, weight };
  });
}

/**
 * Types the text on a layout ([at]: key number to position) with the cheapest fingers allowed.
 * [weights] multiply the time of each finger's presses. Returns means per key press: cost with and ms without the
 * weights, and the share of each finger and kind of move.
 */
export function typeText(lines, at, { moves, allowed, weights }) {
  const sum = { cost: 0, ms: 0, keys: 0, fingers: new Float64Array(8), kinds: { repeat: 0, same: 0, alternate: 0, inward: 0, outward: 0 }, pairs: 0 };
  let cost = new Float64Array(8);
  let next = new Float64Array(8);
  for (const { at: keys, ms, weight } of lines) {
    const from = new Int8Array(keys.length * 8);
    let start = -1;
    const finish = (end) => {
      if (start < 0) return;
      let q = at[keys[end]];
      let g = allowed[q].reduce((x, y) => (cost[y] < cost[x] ? y : x));
      sum.cost += weight * cost[g];
      for (let i = end; i >= start; i--) {
        sum.fingers[g] += weight;
        sum.keys += weight;
        if (i === start) { sum.ms += weight * ms[i]; break; }
        const p = at[keys[i - 1]];
        const f = from[i * 8 + g];
        sum.ms += weight * ms[i] * moves[(p * 8 + f) * 240 + q * 8 + g];
        sum.kinds[classify(p, f, q, g)] += weight;
        sum.pairs += weight;
        [q, g] = [p, f];
      }
      start = -1;
    };
    for (let i = 0; i < keys.length; i++) {
      if (keys[i] < 0) { finish(i - 1); continue; }
      const q = at[keys[i]];
      if (start < 0) {
        start = i;
        for (const g of allowed[q]) cost[g] = ms[i] * weights[g];
        continue;
      }
      const p = at[keys[i - 1]];
      for (const g of allowed[q]) {
        let best = Infinity;
        let who = allowed[p][0];
        for (const f of allowed[p]) {
          const c = cost[f] + ms[i] * weights[g] * moves[(p * 8 + f) * 240 + q * 8 + g];
          if (c < best) { best = c; who = f; }
        }
        next[g] = best;
        from[i * 8 + g] = who;
      }
      [cost, next] = [next, cost];
    }
    finish(keys.length - 1);
  }
  const share = (o) => Object.fromEntries(Object.entries(o).map(([n, x]) => [n, x / sum.pairs]));
  return { cost: sum.cost / sum.keys, ms: sum.ms / sum.keys, fingers: sum.fingers.map((x) => x / sum.keys), kinds: share(sum.kinds) };
}
