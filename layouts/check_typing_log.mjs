// 打鍵の記録が分析に使える状態かを確認する．
//   node layouts/check_typing_log.mjs D:\keyboards\typing-log\<session_id>
// 問題があれば「要確認」と理由を表示し，終了コード 1 を返す．

import { pathToFileURL } from 'node:url';
import { CODES, homeOf } from './src/physical.mjs';
import { loadSession } from './src/typing.mjs';

const at = (s) => s.split(' ').map((c) => CODES.indexOf({ ';': 'Semicolon', ',': 'Comma', '.': 'Period', '/': 'Slash' }[c] ?? `Key${c}`));
export const PAIRS_B = 'A S|A D|A F|S D|S F|D F|J K|J L|J ;|K L|K ;|L ;|F J|D K|S L|A ;|Q X|Z W|W C|X E|E V|C R|U ,|M I|I .|, O|O /|. P'.split('|').map(at);
export const PAIRS_C = 'A Q|S W|D E|F R|J U|K I|L O|; P|A Z|S X|D C|F V|J M|K ,|L .|; /|F G|J H'.split('|').map(at);
const name = (positions) => positions.map((p) => (CODES[p] ?? '?').replace('Key', '')).join(' と ');

export function check(session) {
  const problems = [];
  const notes = [];
  const ok = session.trials.filter((t) => t.ok);
  const of = (task) => ok.filter((t) => t.task === task);
  const down = session.events.filter((e) => e.type === 'down' && e.repeat !== '1').length;
  const up = session.events.filter((e) => e.type === 'up').length;
  if (Math.abs(down - up) > Math.max(20, down * 0.02)) problems.push(`down（${down}）と up（${up}）の数が合わない`);
  // The clock starts again when the page is reloaded, so only the order inside a trial matters.
  if (session.events.some((e, i) => i > 0 && e.trial_id === session.events[i - 1].trial_id && Number(e.t_ms) < Number(session.events[i - 1].t_ms))) {
    problems.push('試行の中で時刻が逆戻りしている');
  }
  const empty = ok.filter((t) => t.presses.length === 0);
  if (empty.length) problems.push(`打鍵のない試行が${empty.length}件ある`);

  const done = (task, wanted, least) => {
    const missing = wanted.filter((w) => !of(task).some((t) => t.positions.length === w.length && w.every((p, i) => t.positions[i] === p)
      && t.presses.filter((e) => w.includes(e.at)).length >= least));
    if (of(task).length === 0) notes.push(`課題${task}はまだ記録がない`);
    else if (of(task).every((t) => t.positions.length === 0)) problems.push(`課題${task}の keys が空で，どのキーの記録か分からない`);
    else if (missing.length) problems.push(`課題${task}で足りない条件: ${missing.map(name).join('，')}`);
  };
  done('A', [0, 1, 2, 3, 4, 5, 6, 7].map((f) => [homeOf(f)]), 20);
  done('B', PAIRS_B, 15);
  done('C', PAIRS_C, 10);
  if (of('A').length && of('A').some((t) => t.effort === null)) problems.push('課題Aのつらさが空の試行がある');
  const d = of('D').flatMap((t) => t.presses.filter((e) => e.at >= 0 && e.at === e.target));
  if (d.length === 0) notes.push('課題Dはまだ記録がない');
  else {
    const few = CODES.filter((_, p) => d.filter((e) => e.at === p).length < 15);
    if (few.length) problems.push(`課題Dで15回に届かないキー: ${few.join('，')}`);
  }
  const e = of('E');
  if (e.length === 0) notes.push('課題Eはまだ記録がない');
  else if (new Set(e.map((t) => t.source)).size < 11) problems.push(`課題Eで打ったファイルが${new Set(e.map((t) => t.source)).size}個しかない（11個必要）`);
  return { problems, notes, trials: ok.length, presses: down };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  if (!process.argv[2]) { console.error('記録のフォルダを指定してください．'); process.exit(2); }
  const r = check(loadSession(process.argv[2]));
  console.log(`有効な試行${r.trials}件，打鍵${r.presses}回`);
  for (const n of r.notes) console.log(`  ${n}`);
  for (const p of r.problems) console.log(`  要確認: ${p}`);
  console.log(r.problems.length ? '' : '記録に問題はありません．');
  process.exitCode = r.problems.length ? 1 : 0;
}
