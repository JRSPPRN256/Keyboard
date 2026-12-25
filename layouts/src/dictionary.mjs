// What a swipe can be confused with: the words the IME knows, with the IME's own costs.
// The files are the ones that android-ime/tools/fetch_sources.py downloads to android-ime/dict-src:
//   en_wordlist.combined.gz                                          AOSP LatinIME (Apache License 2.0)
//   dictionary00.txt ... 09.txt, connection_single_column.txt, id.def   Mozc (3-clause BSD, with IPAdic)
// Costs are in Mozc's units: 500 per nat, and lower is more frequent.

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { gunzipSync } from 'node:zlib';
import { HEPBURN, merge, traced } from './romaji.mjs';

export const NAT = 500;
/** The list gives log frequencies from 0 to 255. One step is 45 units, as in the IME. */
const ENGLISH_STEP = 45;
const MAX_COST = 7000;
const MAX_KANA = 12;
const KANA = /^[ぁ-ゔー]+$/;
/** Particles and endings after one word, and how many different runs of them are kept per part of speech. */
const CHAIN = 5;
const ENDINGS = 400;
/** Runs of endings that cost this much more than the cheapest one are left out. */
const ENDING_RANGE = 4000;

export const hasDictionary = (dir) => ['en_wordlist.combined.gz', 'dictionary00.txt', 'connection_single_column.txt', 'id.def'].every((f) => existsSync(join(dir, f)));

/** Every English word that can be swiped: [{ trace, cost }]. Words with the same trace are one entry. */
export function englishWords(text) {
  const best = new Map();
  for (const line of text.split('\n')) {
    if (!line.startsWith(' word=')) continue;
    const fields = Object.fromEntries(line.trim().split(',').map((f) => f.split('=', 2)));
    const f = Number(fields.f);
    if (f === 0 || fields.not_a_word === 'true' || fields.possibly_offensive === 'true' || /[^a-zA-Z']/.test(fields.word)) continue;
    const trace = merge(fields.word.toLowerCase().replaceAll("'", ''));
    if (trace.length < 2) continue;
    const cost = (255 - f) * ENGLISH_STEP;
    if (cost < (best.get(trace) ?? Infinity)) best.set(trace, cost);
  }
  return [...best].map(([trace, cost]) => ({ trace, cost }));
}

/** Parts of speech. [follows] marks particles, auxiliary verbs and suffixes: they are swiped with the word before. */
export function partsOfSpeech(text) {
  const rows = text.split('\n').filter((l) => l.trim()).map((l) => l.trim().slice(l.indexOf(' ') + 1).split(','));
  const follows = Uint8Array.from(rows, ([a, b]) => (a === '助詞' || a === '助動詞' || b === '接尾' || b === '非自立' ? 1 : 0));
  const english = rows.findIndex(([a, b]) => a === '名詞' && b === 'サ変接続');
  return { size: rows.length, follows, english };
}

/** Costs of one part of speech after another: entry left * size + right. */
export function connections(buffer, size) {
  const out = new Uint16Array(size * size);
  let at = buffer.indexOf(10) + 1;
  for (let i = 0; i < out.length; i++) {
    let v = 0;
    for (; at < buffer.length && buffer[at] !== 10; at++) if (buffer[at] >= 48 && buffer[at] <= 57) v = v * 10 + buffer[at] - 48;
    at++;
    out[i] = v;
  }
  return out;
}

/** Dictionary lines as [reading, left id, right id, cost], the cheapest for each reading and pair of ids. */
function readings(texts, keep) {
  const best = new Map();
  for (const text of texts) {
    for (const line of text.split('\n')) {
      const p = line.split('\t');
      // A sixth column marks misspellings that Mozc offers with a note.
      if (p.length !== 5 || Number(p[3]) > MAX_COST || p[0].length > MAX_KANA || !KANA.test(p[0])) continue;
      const id = `${p[0]}\t${p[1]}\t${p[2]}`;
      const cost = Number(p[3]);
      if (keep(Number(p[1])) && cost < (best.get(id) ?? Infinity)) best.set(id, cost);
    }
  }
  return [...best].map(([id, cost]) => { const [kana, lid, rid] = id.split('\t'); return { kana, lid: Number(lid), rid: Number(rid), cost }; });
}

/** Pops the entry with the lowest cost. An entry is [cost, ...]. */
class Heap {
  constructor() { this.list = []; }
  push(entry) {
    const h = this.list;
    let i = h.push(entry) - 1;
    while (i > 0) {
      const up = (i - 1) >> 1;
      if (h[up][0] <= entry[0]) break;
      h[i] = h[up]; i = up;
    }
    h[i] = entry;
  }
  pop() {
    const h = this.list;
    const top = h[0];
    const last = h.pop();
    if (h.length === 0) return top;
    let i = 0;
    for (;;) {
      let down = 2 * i + 1;
      if (down >= h.length) break;
      if (down + 1 < h.length && h[down + 1][0] < h[down][0]) down++;
      if (h[down][0] >= last[0]) break;
      h[i] = h[down]; i = down;
    }
    h[i] = last;
    return top;
  }
}

/**
 * For every part of speech in [wanted]: the runs of particles and endings that can follow it, as
 * [{ kana, cost }], cheapest first. The cost includes the end of the clause.
 */
function endings(functional, parts, connection, wanted) {
  const { size } = parts;
  const end = (r) => connection[r * size];
  let after = new Map(functional.map((f) => [f.rid, [{ kana: '', cost: end(f.rid) }]]));
  const extend = (r) => {
    // Each functional word opens a list that is already sorted, so the cheapest runs come out of a heap in order.
    const limit = end(r) + ENDING_RANGE;
    const heap = new Heap();
    heap.push([end(r), '', null, 0, 0]);
    for (const f of functional) {
      const base = connection[r * size + f.lid] + f.cost;
      const list = after.get(f.rid);
      if (base + list[0].cost <= limit) heap.push([base + list[0].cost, f.kana, list, 0, base]);
    }
    const out = new Map();
    while (heap.list.length && out.size < ENDINGS) {
      const [cost, kana, list, i, base] = heap.pop();
      const whole = list ? kana + list[i].kana : '';
      if (!out.has(whole)) out.set(whole, cost);
      if (list && i + 1 < list.length && base + list[i + 1].cost <= limit) heap.push([base + list[i + 1].cost, kana, list, i + 1, base]);
    }
    return [...out].map(([kana, cost]) => ({ kana, cost }));
  };
  for (let n = 1; n < CHAIN; n++) after = new Map([...after.keys()].map((r) => [r, extend(r)]));
  return new Map(wanted.map((r) => [r, extend(r)]));
}

/**
 * The [count] most frequent Japanese clauses, a word with its particles and endings: [{ trace, cost }].
 * Clauses with the same trace are one entry.
 */
export function japaneseClauses({ dictionary, parts, connection, count, style = HEPBURN }) {
  const { size, follows } = parts;
  const content = readings(dictionary, (lid) => !follows[lid]);
  const functional = readings(dictionary, (lid) => follows[lid]);
  const after = endings(functional, parts, connection, [...new Set(content.map((w) => w.rid))]);
  const start = (w) => connection[w.lid] + w.cost;
  // The cost that keeps about [count] clauses, from a histogram.
  const bins = new Float64Array(4000);
  for (const w of content) for (const e of after.get(w.rid)) bins[Math.min(3999, (start(w) + e.cost) >> 3)]++;
  let limit = 0;
  for (let sum = 0; limit < bins.length && sum < count * 1.4; limit++) sum += bins[limit];
  const best = new Map();
  for (const w of content) {
    for (const e of after.get(w.rid)) {
      const cost = start(w) + e.cost;
      if (cost >= limit << 3) break;
      const trace = traced(w.kana + e.kana, style);
      if (trace.length >= 2 && cost < (best.get(trace) ?? Infinity)) best.set(trace, cost);
    }
  }
  return [...best].map(([trace, cost]) => ({ trace, cost })).sort((a, b) => a.cost - b.cost).slice(0, count);
}

/** Reads the dictionary folder: { ja, en }, each [{ trace, cost }] with costs that can be compared with each other. */
export function loadDictionary(dir, { clauses = 100000, words = 60000, style = HEPBURN } = {}) {
  const read = (name) => readFileSync(join(dir, name));
  const parts = partsOfSpeech(read('id.def').toString('utf8'));
  const connection = connections(read('connection_single_column.txt'), parts.size);
  const dictionary = Array.from({ length: 10 }, (_, n) => read(`dictionary0${n}.txt`).toString('utf8'));
  const ja = japaneseClauses({ dictionary, parts, connection, count: clauses, style });
  // An English word stands where a noun could, so it has the cost of a noun at both ends too.
  const ends = connection[parts.english] + connection[parts.english * parts.size];
  const en = englishWords(gunzipSync(read('en_wordlist.combined.gz')).toString('utf8'))
    .map((w) => ({ trace: w.trace, cost: w.cost + ends })).sort((a, b) => a.cost - b.cost).slice(0, words);
  return { ja, en };
}
