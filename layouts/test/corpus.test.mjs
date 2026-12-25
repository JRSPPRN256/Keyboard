import test from 'node:test';
import assert from 'node:assert/strict';
import { keyStream, sources, swipes } from '../src/corpus.mjs';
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
