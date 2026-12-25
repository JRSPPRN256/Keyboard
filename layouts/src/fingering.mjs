// Reads the record of the fingering tool: which finger the person used for each letter of a word, the key presses of
// those words, and the key presses of real sentences. Times are only compared inside one word or sentence.

import { readFileSync } from 'node:fs';
import { FINGERS, FINGER_LABELS, column, finger, positionOf, row } from './physical.mjs';
import { median } from './typing.mjs';

export const HAND = (f) => (f < 4 ? 0 : 1);
/** 0 for the little finger up to 3 for the index finger. */
export const RANK = (f) => (f < 4 ? f : 7 - f);
const VOWEL = new Set('aiueo');

const position = (code) => positionOf.get(code) ?? -1;
const langOf = (genre) => genre.split('_')[0];

/**
 * - words: { id, lang, keys, fingers, sure, reps }, where fingers are numbers in FINGERS (-1 when not known) and
 *   reps holds the presses of each repetition
 * - trials: { id, lang, genre, speed, correction, presses }
 * Presses are { ms, at, char, target, pos }: at is the key position 0-29, or -1 for any other key.
 */
export function loadFingering(path) {
  return toRecord(JSON.parse(readFileSync(path, 'utf8').replace(/^\uFEFF/, '')));
}
export function toRecord(data) {
  const downs = new Map();
  for (const e of [...data.stage1.events, ...data.typing.events]) {
    if (e.type !== 'down' || e.repeat || e.key.length !== 1) continue;
    const id = `${e.stage}/${e.trial_id}`;
    if (!downs.has(id)) downs.set(id, []);
    downs.get(id).push({ ms: e.t_ms, at: position(e.code), char: e.key.toLowerCase(), target: e.target_char, pos: e.pos, rep: e.rep });
  }
  const words = data.stage1.word_results.filter((w) => w.valid && !w.is_redeclare).map((w) => {
    const presses = downs.get(`stage1/${w.trial_id}`) ?? [];
    return {
      id: w.word_id, lang: langOf(w.genre), keys: w.keys, fingers: w.fingers.map((f) => FINGERS.indexOf(f)),
      sure: w.certainties.map((c) => c === 'high'), reps: [1, 2, 3].map((r) => presses.filter((p) => p.rep === r)),
    };
  });
  const trials = data.typing.trials.filter((t) => t.valid).map((t) => ({
    id: t.trial_id, lang: langOf(t.genre), genre: t.genre, speed: t.speed, correction: t.correction,
    presses: downs.get(`stage2/${t.trial_id}`) ?? [],
  }));
  return { words, trials };
}

/** Share of each finger for every key position, with the standard finger counting as [prior] observations. */
export function habits(words, prior = 1) {
  const table = Array.from({ length: 30 }, (_, p) => { const c = new Float64Array(8); c[finger(p)] = prior; return c; });
  for (const w of words) {
    [...w.keys].forEach((c, i) => {
      const p = charPosition(c);
      if (p >= 0 && w.fingers[i] >= 0) table[p][w.fingers[i]]++;
    });
  }
  return table.map((c) => { const n = c.reduce((a, b) => a + b, 0); return c.map((x) => x / n); });
}
const QWERTY = 'qwertyuiopasdfghjkl;zxcvbnm,./';
export const charPosition = (c) => QWERTY.indexOf(c);

/** What kind of move two presses are, from the fingers and keys used. */
export function classify(p, f, q, g) {
  if (p === q) return 'repeat';
  if (f === g) return 'same';
  if (HAND(f) !== HAND(g)) return 'alternate';
  return RANK(g) > RANK(f) ? 'inward' : 'outward';
}
export const KINDS = { repeat: '同じキー', same: '同じ指', alternate: '左右交互', inward: '内向き', outward: '外向き' };

/** consonant then vowel (cv), and so on. In Japanese cv is inside one kana, and most others are between two kana. */
export const syllable = (a, b) => (VOWEL.has(a) ? 'v' : 'c') + (VOWEL.has(b) ? 'v' : 'c');

/**
 * Pairs of correct, neighbouring presses of the words whose fingers are known.
 * [group] names what belongs together when resampling.
 */
export function wordPairs(words, { longest = 1000 } = {}) {
  const out = [];
  for (const w of words) {
    w.reps.forEach((presses, r) => {
      for (let i = 1; i < presses.length; i++) {
        const [a, b] = [presses[i - 1], presses[i]];
        if (a.char !== a.target || b.char !== b.target || b.pos !== a.pos + 1 || a.at < 0 || b.at < 0) continue;
        const [f, g] = [w.fingers[a.pos], w.fingers[b.pos]];
        const ms = b.ms - a.ms;
        if (f < 0 || g < 0 || !(ms > 0) || ms > longest) continue;
        out.push({ group: w.id, lang: w.lang, a: a.char, b: b.char, p: a.at, q: b.at, f, g, ms, rep: r, place: a.pos, sure: w.sure[a.pos] && w.sure[b.pos] });
      }
    });
  }
  return out;
}
export { FINGERS, FINGER_LABELS, column, median, row };

/**
 * Pairs from the typing of sentences. Nobody noted the fingers there, so each letter gets the finger that the person
 * used most for it after the same letter, or else for the letter itself. Letters without a clear finger are left out.
 */
export function sentencePairs(trials, words, { longest = 1000, clear = 0.6 } = {}) {
  const seen = new Map();
  const note = (key, f) => { if (!seen.has(key)) seen.set(key, new Float64Array(8)); seen.get(key)[f]++; };
  for (const w of words) [...w.keys].forEach((c, i) => { if (w.fingers[i] >= 0) { note(c, w.fingers[i]); note((w.keys[i - 1] ?? '^') + c, w.fingers[i]); } });
  const best = (key, least) => {
    const c = seen.get(key);
    if (!c) return -1;
    const n = c.reduce((a, b) => a + b, 0);
    const f = c.indexOf(Math.max(...c));
    return n >= least && c[f] / n >= clear ? f : -1;
  };
  const guess = (before, c) => { const f = best(before + c, 2); return f >= 0 ? f : best(c, 3); };
  const out = [];
  for (const t of trials) {
    const list = t.presses;
    for (let i = 1; i < list.length; i++) {
      const [z, a, b] = [list[i - 2], list[i - 1], list[i]];
      if (a.char !== a.target || b.char !== b.target || b.pos !== a.pos + 1 || a.at < 0 || b.at < 0) continue;
      const f = guess(z && z.char !== ' ' ? z.char : '^', a.char);
      const g = guess(a.char, b.char);
      const ms = b.ms - a.ms;
      if (f < 0 || g < 0 || !(ms > 0) || ms > longest) continue;
      out.push({ group: `t${t.id}/${Math.floor(b.pos / 40)}`, lang: t.lang, genre: t.genre, a: a.char, b: b.char, p: a.at, q: b.at, f, g, ms, rep: 3, place: 1, sure: false, trial: t.id, slip: Boolean(z) && z.char !== z.target });
    }
  }
  return out;
}
