// Reads the genre corpora described in SPEC_FOR_MUSE.md and turns them into what the evaluations need:
// key streams for the physical keyboard, and swiped units with their frequencies for the phone.

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { HEPBURN, hiragana, merge, traced, typed } from './romaji.mjs';

/** Share of each genre in percent, per language. The mixed file counts once. */
export const GENRES = {
  chat: { label: '日常会話', physical: 10, swipe: 16 },
  meme: { label: 'ミーム', physical: 5, swipe: 11 },
  sports: { label: 'スポーツ', physical: 6, swipe: 7 },
  formal: { label: 'フォーマル', physical: 12, swipe: 5 },
  tech: { label: '技術と調べもの', physical: 12, swipe: 6 },
};
export const MIXED = { label: '日英混在', physical: 10, swipe: 10 };

/** All corpus files with their language, genre and share for [use] ('physical' or 'swipe'). Shares add up to 1. */
export function sources(use) {
  const list = [];
  for (const [genre, g] of Object.entries(GENRES)) {
    list.push({ name: `ja_${genre}`, file: `ja_${genre}.tsv`, lang: 'ja', genre, share: g[use] / 100 });
    list.push({ name: `en_${genre}`, file: `en_${genre}.txt`, lang: 'en', genre, share: g[use] / 100 });
  }
  list.push({ name: 'mixed', file: 'mixed.tsv', lang: 'mixed', genre: 'mixed', share: MIXED[use] / 100 });
  return list;
}

const KANA = /^[ぁ-ゖー]+$/;
const PIECES = /[a-z]+|[ぁ-ゖー]+|[^a-zぁ-ゖー]/g;
const PUNCT = { '、': ',', '。': '.', '，': ',', '．': '.', ',': ',', '.': '.', '/': '/', '・': '/', ';': ';' };
/** A key outside the 30 compared keys. It ends a sequence, because it is the same on every layout. */
export const BREAK = ' ';

/** Splits one line into units: { kind: 'kana' | 'latin' | 'other', text }, with 'space' between tokens. */
export function pieces(line, lang) {
  const text = lang === 'en' ? line : line.includes('\t') ? line.slice(line.lastIndexOf('\t') + 1) : line;
  const out = [];
  for (const token of hiragana(text).toLowerCase().trim().split(/\s+/)) {
    if (token === '') continue;
    if (out.length) out.push({ kind: 'space', text: ' ' });
    for (const p of token.match(PIECES)) {
      out.push({ kind: KANA.test(p) ? 'kana' : /^[a-z]+$/.test(p) ? 'latin' : 'other', text: p });
    }
  }
  return out;
}

/** The keys pressed for one line. A space is pressed only between two words in Latin letters. */
export function keyStream(line, lang, style = HEPBURN) {
  const p = pieces(line, lang);
  let out = '';
  p.forEach((u, i) => {
    if (u.kind === 'latin') out += u.text;
    else if (u.kind === 'kana') out += typed(u.text, style).replace(/-/g, BREAK);
    else if (u.kind === 'space') {
      const kinds = [p[i - 1]?.kind, p[i + 1]?.kind];
      if (lang === 'en' || kinds.every((k) => k === 'latin')) out += BREAK;
    } else out += PUNCT[u.text] ?? BREAK;
  });
  return out;
}

/**
 * The units swiped for one line: [{ lang, text, trace, before }]. [before] is the language of the word before,
 * or null at the start of the line. One-letter traces are taps and are left out.
 */
export function swipes(line, lang, style = HEPBURN) {
  // An apostrophe is added by the keyboard: "don't" is traced as dont.
  const text = line.replace(/(\p{L})['’](\p{L})/gu, '$1$2');
  const out = [];
  let before = null;
  for (const u of pieces(text, lang)) {
    if (u.kind !== 'kana' && u.kind !== 'latin') continue;
    const trace = u.kind === 'kana' ? traced(u.text, style) : merge(u.text);
    const unit = { lang: u.kind === 'kana' ? 'ja' : 'en', text: u.text, trace, before };
    before = unit.lang;
    if (trace.length >= 2) out.push(unit);
  }
  return out;
}

/**
 * All swiped units of the corpus: [{ file, lang, trace, context, weight }]. Weights add up to 1, and every file has
 * its genre's share. [half] 0 takes the lines with even numbers and 1 the others, so that a layout can be tested on
 * text that the search has not seen.
 */
export function tokens(files, { half = null, style = HEPBURN } = {}) {
  const out = [];
  const total = files.reduce((a, f) => a + f.share, 0);
  for (const f of files) {
    const units = f.lines.filter((_, i) => half === null || i % 2 === half).flatMap((l) => swipes(l, f.lang, style));
    for (const u of units) {
      out.push({ file: f.name, lang: u.lang, trace: u.trace, context: u.before === null ? 0 : u.before === 'ja' ? 1 : 2, weight: f.share / total / units.length });
    }
  }
  return out;
}

/** Up to [count] tokens of every file, evenly spaced, with the weight of the file spread over them. */
export function sampleTokens(list, count) {
  const files = new Map();
  for (const t of list) {
    if (!files.has(t.file)) files.set(t.file, []);
    files.get(t.file).push(t);
  }
  return [...files.values()].flatMap((units) => {
    if (units.length <= count) return units;
    return Array.from({ length: count }, (_, i) => {
      const t = units[Math.floor(((i + 0.5) * units.length) / count)];
      return { ...t, weight: (t.weight * units.length) / count };
    });
  });
}

export function readLines(dir, file) {
  const path = join(dir, file);
  if (!existsSync(path)) return null;
  return readFileSync(path, 'utf8').replace(/^\uFEFF/, '').split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !l.startsWith('#'));
}

/** Loads every file that exists. [missing] lists the ones that do not. */
export function loadCorpus(dir, use) {
  const files = [];
  const missing = [];
  for (const s of sources(use)) {
    const lines = readLines(dir, s.file);
    if (lines === null) missing.push(s.file);
    else files.push({ ...s, lines });
  }
  return { files, missing };
}
