// 物理配列の評価．実際の運指とタイプの記録から，キーの移り方ごとの時間を求め，配列を比べて，よりよい配列を探す．
//   node layouts/run_physical.mjs --corpus <corpus_genre> --record <運指ツールの JSON> --taps <課題Aの記録のフォルダ> [--out <出力先>]
// 結果は <出力先>/physical.json に書く．既定の出力先は layouts/results．約2分かかる．

import { mkdirSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { GENRES, keyStream, loadCorpus } from './src/corpus.mjs';
import { habits, loadFingering, sentencePairs, wordPairs } from './src/fingering.mjs';
import { KEYS30, PHYSICAL } from './src/layouts.mjs';
import { FINGERINGS, MOVES, fit, frequencies, moveTable, prepareText, resample, typeText } from './src/motor.mjs';
import { annealPairs } from './src/optimize.mjs';
import { N, count, describe, finger, placement, toRows } from './src/physical.mjs';
import { JUN } from './src/romaji.mjs';
import { loadSession, tapping } from './src/typing.mjs';

/**
 * Finger weights that stand for how much a press with that finger is worth avoiding.
 * chosen: tapping makes the little finger 1.1 times as slow as the index finger, and in real typing the right one is
 * about 1.3 times as slow. Jun also finds it weak, so both little fingers get 1.3, well below the first guess of 1.6.
 */
const symmetric = (index, middle, ring, little) => [little, ring, middle, index, index, middle, ring, little];
export const CHOSEN = symmetric(1, 1.05, 1.1, 1.3);
const FIRST = symmetric(1, 1.05, 1.25, 1.6);
const EQUAL = symmetric(1, 1, 1, 1);

/** Lines as key streams. Every file keeps its genre's share, whichever lines are taken. */
export function streams(files, keep) {
  const total = files.reduce((a, f) => a + f.share, 0);
  return files.flatMap((f) => {
    const texts = f.lines.filter((_, i) => keep(i)).map((l) => keyStream(l, f.lang, JUN));
    const keys = texts.reduce((a, t) => a + t.replace(/ /g, '').length, 0);
    return texts.map((text) => ({ text, lang: f.lang, genre: f.genre, weight: f.share / total / keys }));
  });
}
/** Finger weights from the fit itself: how much longer a press takes in real typing when the ring or little finger does it. */
const whileTyping = (c) => [c.leftLittle, c.ring, 0, 0, 0, 0, c.ring, c.rightLittle].map(Math.exp);
const quantile = (list, u) => { const s = [...list].sort((a, b) => a - b); return s[Math.round(u * (s.length - 1))]; };
const range = (list) => [quantile(list, 0.05), quantile(list, 0.95)];

/** Best layouts for the mean of the standard fingers and today's fingers. [fixed] keys stay where Jun's layout has them. */
function search(lines, { moves, allowed, weights, fixed }) {
  const flow = new Float64Array(N * N);
  const starts = new Float64Array(N);
  for (const { at, ms, weight } of lines) {
    at.forEach((k, i) => {
      if (k < 0) return;
      if (i > 0 && at[i - 1] >= 0) flow[at[i - 1] * N + k] += weight * ms[i]; else starts[k] += weight * ms[i];
    });
  }
  const cost = Float64Array.from({ length: N * N }, (_, i) => {
    const [p, q] = [Math.floor(i / N), i % N];
    return moves[(p * 8 + finger(p)) * 240 + q * 8 + finger(q)] * weights[finger(q)];
  });
  const single = Float64Array.from({ length: N * N }, (_, i) => starts[Math.floor(i / N)] * weights[finger(i % N)]);
  const start = placement(PHYSICAL.jun.rows);
  const keep = [...fixed].map((c) => KEYS30.indexOf(c));
  const found = new Map();
  for (let seed = 1; seed <= 10; seed++) {
    const r = annealPairs({ n: N, flow, cost, single, start, fixed: keep, seed, steps: 300000 });
    found.set([...r.at].join(), r);
  }
  const both = (at) => ['standard', 'habit'].reduce((a, f) => a + typeText(lines, at, { moves, allowed: allowed[f], weights }).cost / 2, 0);
  const free = [...start.keys()].filter((k) => !keep.includes(k));
  let best = { cost: Infinity };
  for (const { at } of [...found.values()].sort((a, b) => a.cost - b.cost).slice(0, 3)) {
    let now = both(at);
    for (let better = true; better;) {
      better = false;
      for (let i = 0; i < free.length; i++) {
        for (let j = i + 1; j < free.length; j++) {
          const [a, b] = [free[i], free[j]];
          [at[a], at[b]] = [at[b], at[a]];
          const next = both(at);
          if (next < now - 1e-9) { now = next; better = true; } else [at[a], at[b]] = [at[b], at[a]];
        }
      }
    }
    if (now < best.cost) best = { cost: now, rows: toRows(at) };
  }
  return best.rows;
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const { values: args } = parseArgs({ options: { corpus: { type: 'string' }, record: { type: 'string' }, taps: { type: 'string' }, out: { type: 'string' }, draws: { type: 'string', default: '100' } } });
  if (!args.corpus || !args.record || !args.taps) { console.error('--corpus と --record と --taps を指定してください．'); process.exit(2); }
  os.setPriority(os.constants.priority.PRIORITY_BELOW_NORMAL);
  const { files, missing } = loadCorpus(args.corpus, 'physical');
  if (missing.length) { console.error(`コーパスがない: ${missing.join('，')}`); process.exit(1); }
  const record = loadFingering(args.record);
  const frequency = frequencies(streams(files, () => true));
  const withFrequency = (list) => list.map((x) => ({ ...x, frequency: frequency(x.a, x.b, x.lang) }));
  const pairs = withFrequency([...wordPairs(record.words), ...sentencePairs(record.trials, record.words)]);
  const table = habits(record.words);
  const allowed = Object.fromEntries(Object.entries(FINGERINGS).map(([k, f]) => [k, f.allowed(table)]));
  const measured = tapping([loadSession(args.taps)]);

  const coef = fit(pairs);
  const moves = moveTable(coef);
  const text = (keep, c = coef) => prepareText(streams(files, keep), c, frequency, KEYS30);
  const [learn, unseen] = [text((i) => i % 24 === 0), text((i) => i % 2 === 1)];

  // One layout is searched for each finger weight, on lines that are not used for the comparison.
  const layouts = { ...PHYSICAL };
  layouts.found = { label: '探索した案', rows: search(learn, { moves, allowed, weights: CHOSEN, fixed: '' }) };
  layouts.letters = { label: '探索した案（記号は動かさない）', rows: search(learn, { moves, allowed, weights: CHOSEN, fixed: ';,./' }) };
  const ids = Object.keys(layouts);
  const at = Object.fromEntries(ids.map((l) => [l, placement(layouts[l].rows)]));

  const weightSets = {
    equal: { label: '小指も同じ扱い', weights: EQUAL },
    tapping: { label: '連打の実測', weights: measured.map((f) => f.weight) },
    typing: { label: 'タイプ中の実測', weights: whileTyping(coef) },
    chosen: { label: '採用した重み', weights: CHOSEN },
    first: { label: '最初の案（小指1.60）', weights: FIRST },
  };
  const evaluate = (lines, m, fingers, weights) => Object.fromEntries(ids.map((l) => [l, typeText(lines, at[l], { moves: m, allowed: allowed[fingers], weights })]));
  const relative = (r) => Object.fromEntries(ids.map((l) => [l, r[l].cost / r.jun.cost - 1]));

  // The same comparison with the record drawn again, to see how sure it is.
  const draws = Array.from({ length: Number(args.draws) }, (_, s) => fit(resample(pairs, s + 1)));
  const sample = (c) => text((i) => i % 16 === 1, c);
  const again = draws.map((c) => ({ lines: sample(c), moves: moveTable(c), typing: whileTyping(c) }));

  const results = {};
  for (const f of Object.keys(FINGERINGS)) {
    results[f] = {};
    for (const [w, { weights }] of Object.entries(weightSets)) {
      const r = evaluate(unseen, moves, f, weights);
      const d = again.map((a) => relative(evaluate(a.lines, a.moves, f, w === 'typing' ? a.typing : weights)));
      results[f][w] = Object.fromEntries(ids.map((l) => [l, {
        againstJun: relative(r)[l], range: range(d.map((x) => x[l])), betterThanJun: d.filter((x) => x[l] < 0).length / d.length,
        fingers: [...r[l].fingers], kinds: r[l].kinds,
      }]));
    }
  }
  // Weight of the little fingers at which Cuyz and Jun's layout cost the same, all other fingers being equal.
  const even = (lines, m, f) => {
    let [low, high] = [0.5, 2];
    for (let i = 0; i < 12; i++) {
      const w = (low + high) / 2;
      const weights = symmetric(1, 1, 1, w);
      const [c, j] = ['cuyz', 'jun'].map((l) => typeText(lines, at[l], { moves: m, allowed: allowed[f], weights }).cost);
      if (c > j) high = w; else low = w;
    }
    return (low + high) / 2;
  };
  const breakEven = Object.fromEntries(['standard', 'habit'].map((f) => [f, { weight: even(unseen, moves, f), range: range(again.slice(0, 60).map((a) => even(a.lines, a.moves, f))) }]));

  const genres = Object.fromEntries(['ja', 'en', 'mixed', ...Object.keys(GENRES)].map((g) => {
    const part = prepareText(streams(files.filter((x) => x.lang === g || x.genre === g), (i) => i % 2 === 1), coef, frequency, KEYS30);
    return [g, Object.fromEntries(['standard', 'habit'].map((f) => [f, relative(evaluate(part, moves, f, CHOSEN))]))];
  }));
  const counts = { all: count(files, JUN), en: count(files.filter((f) => f.lang === 'en'), JUN) };
  const shape = (l, c) => { const d = describe(at[l], c); return { ...d, fingers: [...d.fingers], rows: [...d.rows], sameFingerBy: undefined }; };

  const result = {
    layouts, breakEven, results, genres,
    weights: Object.fromEntries(Object.entries(weightSets).map(([k, v]) => [k, v])),
    tapping: measured.map(({ finger: f, weight }) => ({ finger: f, weight })),
    pairs: { words: pairs.filter((x) => x.rep < 3).length, sentences: pairs.filter((x) => x.rep === 3).length },
    effects: Object.fromEntries([...Object.keys(MOVES), 'cv', 'ring', 'leftLittle', 'rightLittle'].map((n) => [n, { change: Math.exp(coef[n]) - 1, range: range(draws.map((c) => Math.exp(c[n]) - 1)) }])),
    shapes: Object.fromEntries(ids.map((l) => [l, { all: shape(l, counts.all), en: shape(l, counts.en) }])),
  };
  const out = args.out ?? join(dirname(fileURLToPath(import.meta.url)), 'results');
  mkdirSync(out, { recursive: true });
  writeFileSync(join(out, 'physical.json'), `${JSON.stringify(result, (_, v) => (typeof v === 'number' ? Number(v.toFixed(5)) : v), 1)}\n`);

  const pc = (x, d = 1) => `${x > 0 ? '+' : ''}${(100 * x).toFixed(d)}%`;
  console.log(ids.map((l) => `${l}: ${layouts[l].rows.join(' / ')}`).join('\n'));
  console.log('重み', Object.entries(weightSets).map(([k, v]) => `${k} ${v.weights.map((x) => x.toFixed(2)).join(' ')}`).join('\n     '));
  console.log('移り方', Object.entries(result.effects).map(([k, v]) => `${k} ${pc(v.change, 0)} [${v.range.map((x) => pc(x, 0)).join(', ')}]`).join('\n       '));
  for (const f of Object.keys(results)) for (const w of Object.keys(weightSets)) {
    console.log(`${FINGERINGS[f].label} × ${weightSets[w].label}: ${ids.map((l) => `${l} ${pc(results[f][w][l].againstJun)} [${results[f][w][l].range.map((x) => pc(x)).join(', ')}] 小指${(100 * (results[f][w][l].fingers[0] + results[f][w][l].fingers[7])).toFixed(0)}`).join(' | ')}`);
  }
  console.log('Cuyz と同点になる小指の重み', JSON.stringify(breakEven));
  console.log('ジャンル別', Object.entries(genres).map(([g, r]) => `${g}: ${Object.entries(r).map(([f, x]) => `${f} ${ids.filter((l) => l !== 'jun').map((l) => `${l} ${pc(x[l])}`).join(' ')}`).join(' | ')}`).join('\n           '));
  for (const l of ids) { const s = result.shapes[l].all; console.log(l.padEnd(8), `sfb ${pc(s.sameFinger, 2)} dsfb ${pc(s.sameFingerSkip, 2)} lsb ${pc(s.lateral, 2)} alt ${pc(s.alternate)} home ${pc(s.rows[1])} fingers ${s.fingers.map((x) => (100 * x).toFixed(0)).join(' ')}`); }
}
