import test from 'node:test';
import assert from 'node:assert/strict';
import { SWIPE } from '../src/layouts.mjs';
import { PICK_MS, REDO_MS, difference, errors, prepare, tokenTimes, total, vocabulary } from '../src/setup.mjs';
import { Lexicon, geometry, speed } from '../src/swipe.mjs';

const near = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, `${a} != ${b}`);
const dictionary = {
  ja: [{ trace: 'kyouha', cost: 3000 }, { trace: 'to', cost: 4000 }, { trace: 'neko', cost: 6000 }],
  en: [{ trace: 'the', cost: 2700 }, { trace: 'to', cost: 3000 }],
};

test('the vocabulary holds the dictionary and every corpus word, with a cost for each language', () => {
  const { words, index } = vocabulary(dictionary, [{ trace: 'the', lang: 'en' }, { trace: 'sprint', lang: 'en' }, { trace: 'the', lang: 'ja' }]);
  assert.deepEqual(words[index.get('to')], { trace: 'to', ja: 4000, en: 3000 });
  assert.deepEqual(words[index.get('sprint')], { trace: 'sprint', en: 3500 });
  assert.deepEqual(words[index.get('the')], { trace: 'the', en: 2700, ja: 6500 });
  assert.equal(words.length, 5);
});

test('the search and the test use different lines, and every token has its number in the trie', () => {
  const files = [{ name: 'en_chat', lang: 'en', share: 1, lines: ['the sprint', 'to the cat'] }];
  const p = prepare({ files, dictionary });
  assert.deepEqual(p.search.map((t) => t.trace), ['the', 'sprint']);
  assert.deepEqual(p.test.map((t) => t.trace), ['to', 'the', 'cat']);
  for (const t of [...p.sample.search, ...p.sample.test]) assert.equal(p.words[t.word].trace, t.trace);
});

test('errors are weighted, and corrections add to the time', () => {
  const e = errors([{ weight: 1 }, { weight: 1 }, { weight: 2 }], { first: [1, 0, 0], three: [1, 1, 0] });
  near(e.first, 0.75);
  near(e.three, 0.5);
  near(total(1000, e), 1000 + 0.25 * PICK_MS + 0.5 * REDO_MS);
});

test('the times of the tokens add up to the total of the layout', () => {
  const list = [{ trace: 'the', weight: 1 }, { trace: 'kyouha', weight: 3 }, { trace: 'neko', weight: 2 }];
  const result = { first: [1, 0, 0], three: [1, 1, 0] };
  const geo = geometry(SWIPE.jun.rows);
  const { mean, low, high } = difference(list, tokenTimes(list, geo, result));
  near(mean, total(speed(new Lexicon(list), geo).ms, errors(list, result)));
  assert.ok(low < mean && mean < high);
  const same = difference(list, [5, 5, 5]);
  near(same.high - same.low, 0);
});
