// results/physical.json と results/swipe_test.json から，ジャンル別の結果を results_genre.json にまとめる．
//   node layouts/summarize.mjs
// 値は，Junさんの案との差．物理は負担の差（%），スワイプは1区切りあたりの時間の差（ミリ秒）と95%区間．

import { readFileSync, writeFileSync } from 'node:fs';
import { GENRES, MIXED, sources } from './src/corpus.mjs';

const read = (name) => JSON.parse(readFileSync(new URL(`results/${name}.json`, import.meta.url), 'utf8'));
const physical = read('physical');
const swipe = read('swipe_test');
const round = (x, digits = 1) => Number(x.toFixed(digits));

const labels = { ...Object.fromEntries(Object.entries(GENRES).map(([k, g]) => [k, g.label])), mixed: MIXED.label };
const genres = Object.fromEntries(Object.entries(labels).map(([genre, label]) => {
  const files = sources('swipe').filter((s) => s.genre === genre).map((s) => s.name);
  const share = (use) => round(100 * sources(use).filter((s) => s.genre === genre).reduce((a, s) => a + s.share, 0));
  return [genre, {
    label,
    share_percent: { physical: share('physical'), swipe: share('swipe') },
    physical_percent: Object.fromEntries(Object.keys(physical.layouts).filter((l) => l !== 'jun').map((l) => [l, {
      standard_fingers: round(100 * physical.genres[genre].standard[l]), own_fingers: round(100 * physical.genres[genre].habit[l]),
    }])),
    swipe_ms: Object.fromEntries(files.map((f) => [f, swipe.settings.base.rows.map((r, i) => ({
      layout: swipe.layouts[i].rows.join(' / '), difference: round(r.files[f].mean), interval: [round(r.files[f].low), round(r.files[f].high)],
    })).filter((_, i) => swipe.layouts[i].from !== 'jun')])),
  }];
}));

const out = {
  baseline: { physical: physical.layouts.jun.rows.join(' / '), swipe: swipe.layouts.find((l) => l.from === 'jun').rows.join(' / ') },
  physical_layouts: Object.fromEntries(Object.entries(physical.layouts).map(([k, l]) => [k, { label: l.label, rows: l.rows.join(' / ') }])),
  finger_weights: physical.weights.chosen.weights,
  genres,
};
writeFileSync(new URL('results_genre.json', import.meta.url), `${JSON.stringify(out, null, 1)}\n`);
