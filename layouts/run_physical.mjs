// 物理配列の評価．打鍵の記録から指の重みとキー間の時間を求め，配列を比べて，よりよい配列を探す．
//   node layouts/run_physical.mjs --corpus <corpus_genre> --log <記録のフォルダ> [--log <記録のフォルダ> ...] [--out <出力先>]
// 結果は <出力先>/physical.json と physical.md に書く．既定の出力先は layouts/results．

import { mkdirSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { check } from './check_typing_log.mjs';
import { GENRES, MIXED, loadCorpus } from './src/corpus.mjs';
import { KEYS30, PHYSICAL } from './src/layouts.mjs';
import { annealPairs } from './src/optimize.mjs';
import { FINGERS, FINGER_LABELS, HANDS, N, count, describe, finger, load, pace, placement, toRows } from './src/physical.mjs';
import { HEPBURN, KUNREI } from './src/romaji.mjs';
import { loadSession, measure, shiftedTimes, transitionTimes, weights } from './src/typing.mjs';

/** Finger weights that Jun started from: index, middle, ring, little finger. */
export const FIRST_WEIGHTS = [1.6, 1.25, 1.05, 1, 1, 1.05, 1.25, 1.6];

/** Counts for all text, each language and each genre. */
function countSets(files, style) {
  const pick = (test) => count(files.filter(test), style);
  return {
    all: count(files, style), ja: pick((f) => f.lang === 'ja'), en: pick((f) => f.lang === 'en'),
    ...Object.fromEntries([...Object.keys(GENRES), 'mixed'].map((g) => [g, pick((f) => f.genre === g)])),
  };
}
export const SET_LABELS = {
  all: '全体', ja: '日本語', en: '英語', ...Object.fromEntries(Object.entries({ ...GENRES, mixed: MIXED }).map(([k, g]) => [k, g.label])),
};

/** All measures of one layout for one set of counts. */
export function evaluate(rows, counts, { times, weight }, hands = HANDS.standard) {
  const at = placement(rows);
  return { ms: pace(at, counts, times[hands === HANDS.shifted ? 'shifted' : 'standard']), load: load(at, counts, weight, hands), ...describe(at, counts, hands) };
}

/**
 * Searches for the layout with the lowest time and load. [heavy] is how much one unit of finger load counts, in ms.
 * [fixed] keys stay where Jun's layout has them.
 */
export function search(counts, { times, weight }, { heavy, fixed = '', seeds = 12 }) {
  const total = counts.uni.reduce((a, b) => a + b, 0);
  const pairs = counts.bi.reduce((a, b) => a + b, 0);
  const flow = counts.bi.map((x) => x / pairs);
  const single = new Float64Array(N * N);
  for (let k = 0; k < N; k++) for (let p = 0; p < N; p++) single[k * N + p] = (heavy * counts.uni[k] * weight[finger(p)]) / total;
  const runs = Array.from({ length: seeds }, (_, seed) => annealPairs({
    n: N, flow, cost: times.standard, single, start: placement(PHYSICAL.jun.rows), fixed: [...fixed].map((c) => KEYS30.indexOf(c)), seed: seed + 1,
  })).sort((a, b) => a.cost - b.cost);
  return { rows: toRows(runs[0].at), cost: runs[0].cost, agree: runs.filter((r) => r.cost < runs[0].cost * 1.0005).length, seeds };
}

const args = process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1] ? parseArgs({
  options: { corpus: { type: 'string' }, log: { type: 'string', multiple: true }, out: { type: 'string' }, force: { type: 'boolean' } },
}).values : null;

if (args) {
  if (!args.corpus || !args.log) { console.error('--corpus と --log を指定してください．'); process.exit(2); }
  os.setPriority(os.constants.priority.PRIORITY_BELOW_NORMAL);
  const sessions = args.log.map(loadSession);
  const problems = sessions.flatMap((s, i) => check(s).problems.map((p) => `${args.log[i]}: ${p}`));
  for (const p of problems) console.error(`要確認: ${p}`);
  if (problems.length && !args.force) { console.error('記録に問題があるため止めました．このまま進めるには --force を付けてください．'); process.exit(1); }

  const measured = measure(sessions);
  const weight = weights(measured);
  const standard = transitionTimes(measured);
  const model = { weight, times: { standard, shifted: shiftedTimes(standard, HANDS.shifted) } };
  const { files, missing } = loadCorpus(args.corpus, 'physical');
  if (missing.length) { console.error(`コーパスがない: ${missing.join('，')}`); process.exit(1); }
  const sets = countSets(files, HEPBURN);

  const list = Object.entries(PHYSICAL).map(([id, l]) => ({ id, label: l.label, rows: l.rows, hands: 'standard' }));
  list.splice(1, 0, { ...list[0], id: 'jun-shifted', label: `${list[0].label}（右手を1キー左）`, hands: 'shifted' });
  // One unit of load counts as much as the mean time of a key press, so 1% of either weighs the same.
  const heavy = evaluate(PHYSICAL.cuyz.rows, sets.all, model).ms / load(placement(PHYSICAL.cuyz.rows), sets.all, weight);
  const found = {
    best: search(sets.all, model, { heavy }),
    letters: search(sets.all, model, { heavy, fixed: ';,./' }),
    quick: search(sets.all, model, { heavy: 0 }),
    light: search(sets.all, model, { heavy: heavy * 3 }),
  };
  const labels = { best: '探索した案', letters: '探索した案（記号は固定）', quick: '速さだけで探索', light: '負担を3倍重く見て探索' };
  for (const [id, f] of Object.entries(found)) list.push({ id, label: labels[id], rows: f.rows, hands: 'standard', agree: `${f.agree}/${f.seeds}` });

  const result = {
    fingers: measured.fingers.map((f, i) => ({ finger: f.finger, label: FINGER_LABELS[f.finger], weight: weight[i], first: FIRST_WEIGHTS[i], slowdown: f.slowdown, spread: f.spread, effort: f.effort, taps: f.taps })),
    heavy,
    layouts: list.map((l) => ({
      ...l,
      measures: Object.fromEntries(Object.entries(sets).map(([k, c]) => [k, evaluate(l.rows, c, model, HANDS[l.hands])])),
      kunrei: evaluate(l.rows, count(files, KUNREI), model, HANDS[l.hands]),
      firstWeights: load(placement(l.rows), sets.all, FIRST_WEIGHTS, HANDS[l.hands]),
    })),
  };
  const out = args.out ?? join(dirname(fileURLToPath(import.meta.url)), 'results');
  mkdirSync(out, { recursive: true });
  writeFileSync(join(out, 'physical.json'), `${JSON.stringify(result, null, 1)}\n`);
  const md = table(result);
  writeFileSync(join(out, 'physical.md'), md);
  console.log(md);
}

export function table(result) {
  const pc = (x, d = 2) => (100 * x).toFixed(d);
  const lines = ['### 指の重み', '', '| 指 | 重み | 最初の案 | 連打の後半の遅れ | つらさ |', '|---|---:|---:|---:|---:|'];
  for (const f of result.fingers) lines.push(`| ${f.label} | ${f.weight.toFixed(2)} | ${f.first.toFixed(2)} | ${pc(f.slowdown - 1, 1)}% | ${Number.isFinite(f.effort) ? f.effort.toFixed(1) : '－'} |`);
  lines.push('', '### 配列', '');
  for (const l of result.layouts) lines.push(`- ${l.label}: \`${l.rows.join(' / ')}\``);
  const row = (l, m) => `| ${l.label} | ${m.ms.toFixed(1)} | ${m.load.toFixed(3)} | ${pc(m.sameFinger)} | ${pc(m.sameFingerSkip)} | ${pc(m.lateral)} | ${pc(m.scissors)} | ${pc(m.alternate, 1)} | ${pc(m.redirect, 1)} | ${pc(m.fingers[0] + m.fingers[7], 1)} |`;
  for (const set of Object.keys(result.layouts[0].measures)) {
    lines.push('', `### ${SET_LABELS[set]}`, '', '| 配列 | 1打の時間 ms | 指の負担 | 同指連続 % | 同指1つ飛ばし % | 横伸ばし % | 段またぎ % | 左右交互 % | 折り返し % | 小指 % |', '|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|');
    for (const l of result.layouts) lines.push(row(l, l.measures[set]));
  }
  return `${lines.join('\n')}\n`;
}
export { FINGERS };
