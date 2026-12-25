// コーパスが評価に使える状態かを確認する．
//   node layouts/check_corpus.mjs [コーパスのフォルダ]
// 問題があれば「要修正」と理由を表示し，終了コード 1 を返す．

import { pathToFileURL } from 'node:url';
import { pieces, readLines, sources, swipes } from './src/corpus.mjs';

// 実際の英文（技術文書，論文，変更履歴）は，3,800語の中に700〜1,200種類の単語がある．
export const LIMITS = { letters: 18000, enDistinct: 0.15, jaDistinct: 0.4, mixedDistinct: 0.3, top100: 0.75, sameEnding: 0.05 };

export function check(lines, lang) {
  const problems = [];
  const units = lines.flatMap((l) => swipes(l, lang));
  const count = new Map();
  for (const u of units) count.set(u.text, (count.get(u.text) ?? 0) + 1);
  const byCount = [...count].sort((a, b) => b[1] - a[1]);
  const letters = units.reduce((a, u) => a + u.trace.length, 0);
  const distinct = count.size / units.length;
  const top100 = byCount.slice(0, 100).reduce((a, [, n]) => a + n, 0) / units.length;
  const least = { en: LIMITS.enDistinct, ja: LIMITS.jaDistinct, mixed: LIMITS.mixedDistinct }[lang];
  if (letters < LIMITS.letters) problems.push(`分量が足りない（英字で${letters}字．目安は2万字）`);
  if (distinct < least) problems.push(`語彙が少ない（${units.length}語のうち${count.size}種類．${Math.ceil(units.length * least)}種類以上にする）`);
  if (lang === 'en' && top100 > LIMITS.top100) problems.push(`上位100語だけで${Math.round(top100 * 100)}%を占める（${LIMITS.top100 * 100}%以下にする）`);
  const endings = new Map();
  for (const l of lines) {
    const end = swipes(l, lang).slice(-2).map((u) => u.text).join(' ');
    endings.set(end, (endings.get(end) ?? 0) + 1);
  }
  const [end, n] = [...endings].sort((a, b) => b[1] - a[1])[0] ?? ['', 0];
  if (n / lines.length > LIMITS.sameEnding) problems.push(`同じ終わり方の文が多い（「${end}」が${lines.length}文のうち${n}文）`);
  if (new Set(lines).size < lines.length) problems.push(`同じ文が${lines.length - new Set(lines).size}回重複している`);
  if (lang !== 'en') {
    const noTab = lines.filter((l) => l.split('\t').length !== 2).length;
    if (noTab) problems.push(`「表記＋タブ＋読み」になっていない行が${noTab}行ある`);
    const kanji = lines.filter((l) => /\p{Script=Han}/u.test(l.split('\t')[1] ?? '')).length;
    if (kanji) problems.push(`読みに漢字が残っている行が${kanji}行ある`);
    const long = lines.filter((l) => pieces(l, lang).some((p) => p.kind === 'kana' && p.text.length > 14)).length;
    if (long > lines.length * 0.05) problems.push(`文節で区切られていない行が${long}行ある（1区切りが15文字以上）`);
  }
  return { letters, words: units.length, distinct: count.size, problems };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const dir = process.argv[2] ?? 'D:/keyboards/corpus_genre';
  let bad = 0;
  for (const s of sources('swipe')) {
    const lines = readLines(dir, s.file);
    const r = lines ? check(lines, s.lang) : { problems: ['ファイルがない'] };
    if (r.problems.length) bad++;
    console.log(`${r.problems.length ? '要修正' : 'OK    '} ${s.file.padEnd(14)} ${lines ? `${r.words}語，${r.distinct}種類，英字${r.letters}字` : ''}`);
    for (const p of r.problems) console.log(`         - ${p}`);
  }
  console.log(bad ? `\n${bad}ファイルに修正が必要です．` : '\nすべて使えます．');
  process.exitCode = bad ? 1 : 0;
}
