import test from 'node:test';
import assert from 'node:assert/strict';
import { connections, englishWords, japaneseClauses, partsOfSpeech } from '../src/dictionary.mjs';

const ids = ['BOS/EOS,*', '名詞,一般', '助詞,格助詞', '動詞,自立', '助動詞,*', '名詞,サ変接続'];
const parts = partsOfSpeech(ids.map((f, i) => `${i} ${f}`).join('\n'));

test('particles and auxiliary verbs follow a word, nouns do not', () => {
  assert.deepEqual([...parts.follows], [0, 0, 1, 0, 1, 0]);
  assert.equal(parts.english, 5);
});

test('the connection file is one number per line after its size', () => {
  assert.deepEqual([...connections(Buffer.from('2 2\n0\n10\r\n2000\n7'), 2)], [0, 10, 2000, 7]);
});

test('English words keep their frequency, and offensive or invalid ones are left out', () => {
  const text = [
    'dictionary=main:en', ' word=the,f=222,flags=', ' word=Too,f=180,flags=', ' word=to,f=215,flags=', " word=don't,f=185,flags=",
    ' word=a,f=208,flags=', ' word=xx1,f=100,flags=', ' word=darn,f=100,flags=,possibly_offensive=true', ' word=zz,f=0,flags=',
  ].join('\n');
  assert.deepEqual(englishWords(text), [{ trace: 'the', cost: 33 * 45 }, { trace: 'to', cost: 40 * 45 }, { trace: 'dont', cost: 70 * 45 }]);
});

test('a clause is a word with its endings, and costs what the parts and their connections cost', () => {
  const size = parts.size;
  // Everything costs 9000 to join, except what is set here: [left, right, cost].
  const connection = new Uint16Array(size * size).fill(9000);
  for (const [l, r, c] of [[0, 1, 10], [1, 0, 700], [1, 2, 100], [2, 0, 50], [0, 3, 20], [3, 4, 5], [4, 0, 30], [4, 4, 60]]) connection[l * size + r] = c;
  const dictionary = ['いえ\t1\t1\t1000\t家\nいえ\t1\t1\t3000\t云え\nを\t2\t2\t40\tを\nに\t2\t2\t60\tに', 'いき\t3\t3\t2000\t行き\nます\t4\t4\t300\tます\nた\t4\t4\t200\tた\nいえい\t1\t1\t10\tイエイ\t訂正\n10がつ\t1\t1\t10\t10月'];
  const list = japaneseClauses({ dictionary, parts, connection, count: 100 });
  const cost = Object.fromEntries(list.map((c) => [c.trace, c.cost]));
  assert.equal(cost.iewo, 10 + 1000 + 100 + 40 + 50);
  assert.equal(cost.ie, 10 + 1000 + 700);
  assert.equal(cost.ikimasuta, 20 + 2000 + 5 + 300 + 60 + 200 + 30);
  assert.equal(cost.iki, 20 + 2000 + 9000);
  assert.equal(cost.iei, undefined);
  assert.deepEqual(list.map((c) => c.cost), list.map((c) => c.cost).sort((a, b) => a - b));
});
