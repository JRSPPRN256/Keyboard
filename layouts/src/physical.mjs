// Physical keyboard: which finger presses what, n-gram counts of the corpora, and layout measures.
// Positions are 0-29, row by row (top, home, bottom), 10 columns each.

import { KEYS30 } from './layouts.mjs';
import { keyStream } from './corpus.mjs';

export const FINGERS = ['LP', 'LR', 'LM', 'LI', 'RI', 'RM', 'RR', 'RP'];
export const FINGER_LABELS = {
  LP: '左小指', LR: '左薬指', LM: '左中指', LI: '左人差し指', RI: '右人差し指', RM: '右中指', RR: '右薬指', RP: '右小指',
};
const COLUMN_FINGER = [0, 1, 2, 3, 3, 4, 4, 5, 6, 7];

export const N = 30;
export const row = (p) => Math.floor(p / 10);
export const column = (p) => p % 10;
export const finger = (p) => COLUMN_FINGER[p % 10];
export const hand = (p) => (p % 10 < 5 ? 0 : 1);
/** The key each finger rests on. */
export const homeOf = (f) => 10 + (f < 4 ? f : f + 2);
/** The two columns between the index fingers, which need a sideways reach. */
export const isInner = (p) => p % 10 === 4 || p % 10 === 5;

/** KeyboardEvent.code for each position. */
export const CODES = [
  ...[...'QWERTYUIOP', ...'ASDFGHJKL'].map((c) => `Key${c}`), 'Semicolon',
  ...[...'ZXCVBNM'].map((c) => `Key${c}`), 'Comma', 'Period', 'Slash',
];
export const positionOf = new Map(CODES.map((c, i) => [c, i]));

/** Position of every key of KEYS30 on a layout given as three rows of 10. */
export function placement(rows) {
  const all = rows.join('');
  return Int32Array.from(KEYS30, (k) => all.indexOf(k));
}
/** The inverse of [placement]: three rows from positions. */
export function toRows(at) {
  const keys = new Array(N);
  at.forEach((p, k) => { keys[p] = KEYS30[k]; });
  return [0, 10, 20].map((i) => keys.slice(i, i + 10).join(''));
}

/** Weighted counts of single keys, neighbours, keys two apart, and triples. */
export class Counts {
  constructor() {
    this.uni = new Float64Array(N);
    this.bi = new Float64Array(N * N);
    this.skip = new Float64Array(N * N);
    this.tri = new Float64Array(N * N * N);
  }

  /** Adds key streams. Together they get [share], whatever their length. */
  addStreams(streams, share) {
    const index = (c) => KEYS30.indexOf(c);
    let total = 0;
    for (const s of streams) for (const c of s) if (index(c) >= 0) total++;
    if (total === 0) return this;
    const w = share / total;
    for (const s of streams) {
      let a = -1;
      let b = -1;
      for (const c of s) {
        const k = index(c);
        if (k >= 0) {
          this.uni[k] += w;
          if (b >= 0) this.bi[b * N + k] += w;
          if (b >= 0 && a >= 0) {
            this.skip[a * N + k] += w;
            this.tri[(a * N + b) * N + k] += w;
          }
        }
        a = k < 0 ? -1 : b;
        b = k;
      }
    }
    return this;
  }
}

/** Counts over corpus files as returned by loadCorpus(dir, 'physical'). */
export function count(files, style) {
  const total = files.reduce((a, f) => a + f.share, 0);
  const counts = new Counts();
  for (const f of files) counts.addStreams(f.lines.map((l) => keyStream(l, f.lang, style)), f.share / total);
  return counts;
}

const sum = (a) => a.reduce((x, y) => x + y, 0);

/**
 * Where the hands rest. Every key position is seen as the position that the same reach has on the home keys.
 * - standard: the index fingers rest on the keys of F and J
 * - shifted: the right hand rests one key further left, with the index finger on the key of H. The last column is
 *   then a sideways reach of the little finger, which nothing in the typing test measures; it counts as the
 *   little finger's own column here, and [reachOut] marks it.
 */
export const HANDS = {
  standard: { label: '通常', seen: Int32Array.from({ length: N }, (_, p) => p) },
  shifted: { label: '右手を1キー左', seen: Int32Array.from({ length: N }, (_, p) => (p % 10 < 5 || p % 10 === 9 ? p : p + 1)) },
};
export const reachOut = (p, hands) => hands === HANDS.shifted && p % 10 === 9;

/** Shares (0-1) that describe a layout. Pairs and triples are shares of all pairs and triples. */
export function describe(place, counts, hands = HANDS.standard) {
  const { uni, bi, skip, tri } = counts;
  const at = place.map((p) => hands.seen[p]);
  const fingers = new Float64Array(8);
  const rows = new Float64Array(3);
  let inner = 0;
  const keys = sum(uni);
  for (let k = 0; k < N; k++) {
    fingers[finger(at[k])] += uni[k] / keys;
    rows[row(at[k])] += uni[k] / keys;
    if (isInner(at[k])) inner += uni[k] / keys;
  }
  const pairs = sum(bi);
  const skips = sum(skip) || 1;
  const sameFingerBy = new Float64Array(8);
  let sameFinger = 0;
  let sameFingerSkip = 0;
  let lateral = 0;
  let scissors = 0;
  let alternate = 0;
  for (let a = 0; a < N; a++) {
    for (let b = 0; b < N; b++) {
      const p = at[a];
      const q = at[b];
      const w = bi[a * N + b] / pairs;
      if (place[a] !== place[b] && finger(p) === finger(q)) {
        sameFinger += w;
        sameFingerBy[finger(p)] += w;
        sameFingerSkip += skip[a * N + b] / skips;
      }
      if (hand(p) !== hand(q)) { alternate += w; continue; }
      const gap = Math.abs(finger(p) - finger(q));
      if (gap === 1 && Math.abs(row(p) - row(q)) === 2) scissors += w;
      // An index finger in the inner column together with the middle finger of the same hand.
      if (gap === 1 && ((isInner(p) && [2, 5].includes(finger(q))) || (isInner(q) && [2, 5].includes(finger(p))))) lateral += w;
    }
  }
  const triples = sum(tri) || 1;
  let rollIn = 0;
  let rollOut = 0;
  let redirect = 0;
  // Distance from the index finger: moving to a smaller number rolls inwards.
  const depth = (p) => (hand(p) === 0 ? 3 - finger(p) : finger(p) - 4);
  for (let a = 0; a < N; a++) {
    for (let b = 0; b < N; b++) {
      for (let c = 0; c < N; c++) {
        const w = tri[(a * N + b) * N + c];
        if (w === 0) continue;
        const [p, q, r] = [at[a], at[b], at[c]];
        const [ha, hb, hc] = [hand(p), hand(q), hand(r)];
        if (ha === hb && hb === hc) {
          const [x, y, z] = [depth(p), depth(q), depth(r)];
          if ((x - y) * (y - z) < 0) redirect += w / triples;
        } else if (ha !== hc) {
          // Two keys with one hand and one with the other: a roll.
          const [x, y] = ha === hb ? [depth(p), depth(q)] : [depth(q), depth(r)];
          if (y < x) rollIn += w / triples;
          if (y > x) rollOut += w / triples;
        }
      }
    }
  }
  return {
    fingers: [...fingers], rows: [...rows], inner, sameFinger, sameFingerBy: [...sameFingerBy], sameFingerSkip,
    lateral, scissors, alternate, rollIn, rollOut, redirect,
  };
}

/** Mean finger weight per key press: how much of the work falls on weak fingers. */
export function load(at, counts, weights, hands = HANDS.standard) {
  let total = 0;
  for (let k = 0; k < N; k++) total += counts.uni[k] * weights[finger(hands.seen[at[k]])];
  return total / sum(counts.uni);
}

/** Mean time from one key press to the next, for a 30 x 30 table of transition times between positions. */
export function pace(at, counts, times) {
  let total = 0;
  for (let a = 0; a < N; a++) for (let b = 0; b < N; b++) total += counts.bi[a * N + b] * times[at[a] * N + at[b]];
  return total / sum(counts.bi);
}
