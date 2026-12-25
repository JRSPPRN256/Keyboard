// スワイプ配列の評価．IME と同じ辞書と認識の重みで，配列を探し，模擬したなぞりで比べる．
//   node layouts/run_swipe.mjs search --corpus <corpus_genre> --dictionary <dict-src>   よい配列を探す（約10分）
//   node layouts/run_swipe.mjs near   --corpus ... --dictionary ...                     Junさんの案から数か所だけ変えた配列を探す
//   node layouts/run_swipe.mjs rank   --corpus ... --dictionary ...                     見つけた配列を，探索用の文章で模擬して順位を付ける
// 途中の結果は --out（既定は layouts/results）の swipe_*.json に書く．

import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { loadCorpus } from './src/corpus.mjs';
import { loadDictionary } from './src/dictionary.mjs';
import { LETTERS, SWIPE } from './src/layouts.mjs';
import { Pool } from './src/pool.mjs';
import { RISK_MS, rivals } from './src/risk.mjs';
import { errors, prepare, total } from './src/setup.mjs';
import { Lexicon, geometry, speed } from './src/swipe.mjs';

/** Simulated aim (key widths) and corner cutting, close to the ones in the IME's own test. */
export const NOISE = { sigma: 0.25, rounding: 0.35 };

/** A layout and its mirror image have the same distances, so they count as one layout here. */
export function canonical(rows) {
  const mirrored = rows.map((r) => [...r].reverse().join(''));
  const [a, b] = [rows.join('/'), mirrored.join('/')];
  return a < b ? a : b;
}

/** Layouts that differ from [rows] by one swap of two letters. */
export function swaps(rows) {
  const out = [];
  for (let a = 0; a < 26; a++) {
    for (let b = a + 1; b < 26; b++) {
      const [p, q] = [LETTERS[a], LETTERS[b]];
      out.push(rows.map((r) => [...r].map((c) => (c === p ? q : c === q ? p : c)).join('')));
    }
  }
  return out;
}

/** Letters that are not where [from] has them. */
export const moved = (rows, from) => [...rows.join('')].filter((c, i) => c !== from.join('')[i]).length;

const stages = { search, near, rank };

async function search({ pool, save }) {
  // Different prices for misreading give quicker or safer layouts. The middle one is the assumed cost.
  const jobs = [];
  for (let seed = 1; seed <= 24; seed++) jobs.push({ price: RISK_MS, seed });
  for (let seed = 101; seed <= 106; seed++) jobs.push({ price: RISK_MS / 2.5, seed }, { price: RISK_MS * 2.5, seed });
  for (let seed = 201; seed <= 204; seed++) jobs.push({ price: 0, seed, steps: 30000 });
  const found = [];
  await Promise.all(jobs.map(async (job) => {
    const best = await pool.run({ kind: 'anneal', lexicon: 'search', risk: 'search', steps: 4000, ...job });
    found.push(...best.map((b) => ({ ...b, price: job.price, seed: job.seed })));
    const f = best[0];
    console.log(`${job.price.toFixed(0)}\t${job.seed}\t${f.rows.join(' / ')}\t${f.ms.toFixed(0)}\t${f.risk.toFixed(4)}\t${(f.ms + RISK_MS * f.risk).toFixed(0)}`);
    save('swipe_search', found);
  }));
}

/** Beam search from Jun's layout, one swap at a time. */
async function near({ pool, save, lexicon }) {
  const levels = [];
  let beam = [SWIPE.jun.rows];
  const seen = new Set([beam[0].join('/')]);
  for (let count = 1; count <= 5; count++) {
    const next = beam.flatMap(swaps).filter((r) => !seen.has(r.join('/')) && seen.add(r.join('/')));
    const all = await Promise.all(next.map(async (rows) => {
      const ms = speed(lexicon, geometry(rows)).ms;
      const risk = await pool.run({ kind: 'risk', risk: 'search', rows });
      return { rows, ms, risk, cost: ms + RISK_MS * risk };
    }));
    all.sort((a, b) => a.cost - b.cost);
    beam = all.slice(0, 6).map((l) => l.rows);
    levels.push({ count, best: all.slice(0, 8) });
    console.log(`${count}か所\t${all.slice(0, 3).map((l) => `${l.rows.join(' / ')} ${l.ms.toFixed(0)} ${l.risk.toFixed(4)} ${l.cost.toFixed(0)}`).join('\t')}`);
    save('swipe_near', levels);
  }
}

/** Simulates the most promising layouts on the text of the search. */
async function rank({ pool, save, load, lexicon, sample, limit }) {
  const list = new Map();
  const add = (rows, from) => { if (!list.has(canonical(rows))) list.set(canonical(rows), { rows, from }); };
  add(SWIPE.jun.rows, 'jun');
  add(SWIPE.qwerty.rows, 'qwerty');
  for (const l of load('swipe_near') ?? []) for (const b of l.best.slice(0, 4)) add(b.rows, `near ${l.count}`);
  const found = (load('swipe_search') ?? []).map((l) => ({ ...l, cost: l.ms + RISK_MS * l.risk })).sort((a, b) => a.cost - b.cost);
  for (const l of found) if (list.size < limit) add(l.rows, `search ${l.price.toFixed(0)}`);
  const out = [];
  for (const l of list.values()) {
    const ms = speed(lexicon, geometry(l.rows)).ms;
    const e = errors(sample.search, await pool.simulate({ trie: 'search', rows: l.rows, ...NOISE, seed: 1 }));
    out.push({ ...l, ms, ...e, total: total(ms, e) });
    console.log(`${l.from}\t${l.rows.join(' / ')}\t${ms.toFixed(0)}\t${(100 * e.first).toFixed(1)}\t${(100 * e.three).toFixed(1)}\t${total(ms, e).toFixed(0)}`);
    save('swipe_rank', [...out].sort((a, b) => a.total - b.total));
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const { values: args, positionals: [stage] } = parseArgs({
    allowPositionals: true,
    options: { corpus: { type: 'string' }, dictionary: { type: 'string' }, out: { type: 'string' }, limit: { type: 'string', default: '40' } },
  });
  if (!stages[stage] || !args.corpus || !args.dictionary) { console.error('使い方は，このファイルの先頭にあります．'); process.exit(2); }
  os.setPriority(os.constants.priority.PRIORITY_BELOW_NORMAL);
  const out = args.out ?? join(dirname(fileURLToPath(import.meta.url)), 'results');
  mkdirSync(out, { recursive: true });
  const { files, missing } = loadCorpus(args.corpus, 'swipe');
  if (missing.length) { console.error(`コーパスがない: ${missing.join('，')}`); process.exit(1); }
  const { words, trie, search: units, sample } = prepare({ files, dictionary: loadDictionary(args.dictionary) });
  const pool = new Pool({
    lexicons: { search: units.map(({ trace, weight }) => ({ trace, weight })) },
    risks: { search: rivals({ words, trie, targets: sample.search }) },
    tries: { search: { trie, tokens: sample.search } },
  });
  const path = (name) => join(out, `${name}.json`);
  await stages[stage]({
    pool, sample, lexicon: new Lexicon(units), limit: Number(args.limit),
    save: (name, data) => writeFileSync(path(name), `${JSON.stringify(data, null, 1)}\n`),
    load: (name) => (existsSync(path(name)) ? JSON.parse(readFileSync(path(name), 'utf8')) : null),
  });
  await pool.close();
}
