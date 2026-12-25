import test from 'node:test';
import assert from 'node:assert/strict';
import { keyStream, sampleTokens, sources, swipes, tokens } from '../src/corpus.mjs';
import { KUNREI } from '../src/romaji.mjs';

const near = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, `${a} != ${b}`);

test('genre shares add up to one, half of it in each language', () => {
  for (const use of ['physical', 'swipe']) {
    const s = sources(use);
    assert.equal(s.length, 11);
    near(s.reduce((a, f) => a + f.share, 0), 1);
    near(s.filter((f) => f.lang === 'ja').reduce((a, f) => a + f.share, 0), 0.45);
    near(s.filter((f) => f.lang === 'en').reduce((a, f) => a + f.share, 0), 0.45);
  }
});

test('Japanese clauses are typed without spaces', () => {
  assert.equal(keyStream('今日は走った。\tきょうは はしった。', 'ja', KUNREI), 'kyouhahasitta.');
});

test('mixed lines keep a space only between Latin words', () => {
  assert.equal(
    keyStream('今日はmachine learningを学ぶ\tきょうは machine learningを まなぶ', 'mixed'),
    'kyouhamachine learningwomanabu',
  );
});

test('keys outside the 30 letters end a sequence', () => {
  assert.equal(keyStream("Don't stop, 2 more!", 'en'), 'don t stop,   more ');
  assert.equal(keyStream('スケート\tすけーと', 'ja'), 'suke to');
});

test('one clause is one swipe, split where the script changes', () => {
  const s = swipes('今日はGoogleで検索した。\tきょうは Googleで けんさくした。', 'mixed', KUNREI);
  assert.deepEqual(s.map((u) => [u.lang, u.trace]), [['ja', 'kyouha'], ['en', 'gogle'], ['ja', 'de'], ['ja', 'kensakusita']]);
});

test('English contractions are one swipe and single letters are taps', () => {
  assert.deepEqual(swipes("I don't see a book", 'en').map((u) => u.trace), ['dont', 'se', 'bok']);
});

test('a swipe knows the language of the word before it, also after a tapped letter', () => {
  assert.deepEqual(swipes('\tきょうは a dayを', 'mixed').map((u) => [u.trace, u.before]), [['kyouha', null], ['day', 'en'], ['wo', 'en']]);
});

test('every file has its share of the tokens, in both halves and after sampling', () => {
  const files = [
    { name: 'a', lang: 'en', share: 0.3, lines: ['one two', 'three four five six', 'seven', 'eight nine'] },
    { name: 'b', lang: 'en', share: 0.1, lines: ['on', 'in', 'at', 'by'] },
  ];
  for (const half of [0, 1, null]) {
    for (const list of [tokens(files, { half }), sampleTokens(tokens(files, { half }), 2)]) {
      near(list.filter((t) => t.file === 'a').reduce((s, t) => s + t.weight, 0), 0.75);
      near(list.filter((t) => t.file === 'b').reduce((s, t) => s + t.weight, 0), 0.25);
    }
  }
  assert.deepEqual(tokens(files, { half: 1 }).map((t) => t.trace), ['thre', 'four', 'five', 'six', 'eight', 'nine', 'in', 'by']);
});
