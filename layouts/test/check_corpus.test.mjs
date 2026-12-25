import test from 'node:test';
import assert from 'node:assert/strict';
import { check } from '../check_corpus.mjs';
import { random } from '../src/decoder.mjs';

// Made-up words drawn at random from a list of a known length.
const word = (n) => 'w' + [...n.toString(26)].map((c) => String.fromCharCode(97 + parseInt(c, 26))).join('') + 'e';
function text(words, distinct, perLine = 8) {
  const rnd = random(1);
  return Array.from({ length: Math.ceil(words / perLine) }, () =>
    Array.from({ length: perLine }, () => word(Math.floor(rnd() * distinct))).join(' ') + '.');
}

test('a text with a wide vocabulary passes', () => {
  assert.deepEqual(check(text(6000, 1500), 'en').problems, []);
});

test('sentences built from a short word list are reported', () => {
  const { problems } = check(text(6000, 60), 'en');
  assert.ok(problems.some((p) => p.includes('語彙が少ない')));
  assert.ok(problems.some((p) => p.includes('上位100語')));
});

test('a repeated ending, kanji in the reading and a missing tab are reported', () => {
  const lines = Array.from({ length: 50 }, (_, i) => `資料${i}って送った。\tしりょうを ${'かきくけこさしすせそ'[i % 10]}たって おくった。`);
  lines.push('読みがない行', '漢字\t漢字のまま');
  const { problems } = check(lines, 'ja');
  for (const word of ['同じ終わり方', 'タブ', '漢字が残っている']) assert.ok(problems.some((p) => p.includes(word)), word);
});
