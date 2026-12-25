// Puts the corpus and the IME's dictionary together for the swipe evaluation.

import { sampleTokens, tokens } from './corpus.mjs';
import { buildTrie } from './decoder.mjs';
import { HEPBURN } from './romaji.mjs';
import { drawMs } from './swipe.mjs';

/** A corpus word that the dictionary does not have costs as much as the rarest word plus this. */
const UNKNOWN = 500;

/**
 * The words that a trace is compared with: the dictionary, and every unit of the corpus.
 * Returns { words: [{ trace, ja, en }], index: trace -> number }.
 */
export function vocabulary(dictionary, units) {
  const index = new Map();
  const words = [];
  const add = (trace, lang, cost) => {
    if (!index.has(trace)) { index.set(trace, words.length); words.push({ trace }); }
    const w = words[index.get(trace)];
    if (w[lang] === undefined || cost < w[lang]) w[lang] = cost;
  };
  for (const lang of ['ja', 'en']) for (const w of dictionary[lang]) add(w.trace, lang, w.cost);
  const rarest = { ja: dictionary.ja.at(-1).cost + UNKNOWN, en: dictionary.en.at(-1).cost + UNKNOWN };
  for (const u of units) if (words[index.get(u.trace)]?.[u.lang] === undefined) add(u.trace, u.lang, rarest[u.lang]);
  return { words, index };
}

/**
 * Everything one evaluation needs. The search sees one half of the corpus lines, and the test uses the other half.
 * - trie: the vocabulary, for recognition
 * - search, test: all swiped units of each half, with weights
 * - sample: at most [perFile] units of each file from each half, with their numbers in the trie
 */
export function prepare({ files, dictionary, perFile = 200, style = HEPBURN }) {
  const halves = [0, 1].map((half) => tokens(files, { half, style }));
  const { words, index } = vocabulary(dictionary, halves.flat());
  const numbered = (list) => list.map((t) => ({ ...t, word: index.get(t.trace) }));
  const [search, test] = halves;
  return {
    words, trie: buildTrie(words), search, test,
    sample: { search: numbered(sampleTokens(search, perFile)), test: numbered(sampleTokens(test, perFile)) },
  };
}

/** Weighted shares of traces that were not first, and not among the first three. */
export function errors(tokenList, { first, three }) {
  let [one, all, weight] = [0, 0, 0];
  tokenList.forEach((t, n) => { weight += t.weight; if (!first[n]) one += t.weight; if (!three[n]) all += t.weight; });
  return { first: one / weight, three: all / weight };
}

/** Assumed cost of a wrong first word: picking it from the candidates, or drawing it again when it is not there. */
export const PICK_MS = 1000;
export const REDO_MS = 2500;
/** Mean time per swiped unit, with its share of the corrections. */
export const total = (ms, error, pick = PICK_MS, redo = REDO_MS) => ms + pick * (error.first - error.three) + redo * error.three;

/** The time of every token on one layout, drawing and correcting. */
export const tokenTimes = (tokenList, geo, { first, three }, pick = PICK_MS, redo = REDO_MS) => tokenList.map((t, n) => (
  drawMs(t.trace, geo) + (first[n] ? 0 : three[n] ? pick : redo)));

/** Weighted mean of a list of differences, with a 95% interval. */
export function difference(tokenList, values) {
  const weight = tokenList.reduce((a, t) => a + t.weight, 0);
  const mean = tokenList.reduce((a, t, n) => a + t.weight * values[n], 0) / weight;
  const error = Math.sqrt(tokenList.reduce((a, t, n) => a + (t.weight * (values[n] - mean)) ** 2, 0)) / weight;
  return { mean, low: mean - 1.96 * error, high: mean + 1.96 * error };
}
