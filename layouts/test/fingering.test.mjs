import test from 'node:test';
import assert from 'node:assert/strict';
import { charPosition, classify, habits, sentencePairs, toRecord, wordPairs } from '../src/fingering.mjs';
import { FINGERS, finger } from '../src/physical.mjs';

const F = (name) => FINGERS.indexOf(name);
const code = (c) => (c === ' ' ? 'Space' : c === ',' ? 'Comma' : `Key${c.toUpperCase()}`);
/** Presses of [typed] while [target] was asked for, 100 ms apart. */
const events = (stage, id, target, typed, rep) => [...typed].map((c, i) => ({ stage, trial_id: id, t_ms: i * 100, type: 'down', code: code(c), key: c, repeat: 0, target_char: target[i], pos: i, rep }));
const word = (id, keys, fingers) => ({ word_id: `w${id}`, genre: 'ja_chat', keys, fingers: fingers.split(' '), certainties: fingers.split(' ').map(() => 'high'), trial_id: id, valid: 1, is_redeclare: false });

const record = toRecord({
  stage1: {
    word_results: [word(1, 'kino', 'RI RM RI RM'), word(2, 'nino', 'RI RM RI RM'), word(3, 'kino', 'RI RM U RM'), { ...word(4, 'kino', 'RI RM RI RM'), valid: 0 }],
    events: [
      ...events('stage1', 1, 'kino', 'kino', 1), ...events('stage1', 1, 'kino', 'kjno', 2),
      { stage: 'stage1', trial_id: 1, t_ms: 50, type: 'up', code: 'KeyK', key: 'k', repeat: 0, target_char: 'k', pos: 0, rep: 1 },
      ...events('stage1', 3, 'kino', 'kino', 1),
    ],
  },
  typing: {
    trials: [{ trial_id: 9, genre: 'mixed', speed: 'normal', correction: 'none', valid: 1 }, { trial_id: 10, genre: 'mixed', valid: 0 }],
    events: events('stage2', 9, 'kino koxno', 'kino koyno'),
  },
});

test('only correct neighbouring presses with known fingers become pairs', () => {
  const list = wordPairs(record.words);
  // Word 1: ki, in, no the first time; the second time only no. Word 3 has no finger for n.
  assert.deepEqual(list.map((x) => `${x.group} ${x.a}${x.b}`), ['w1 ki', 'w1 in', 'w1 no', 'w1 no', 'w3 ki']);
  assert.ok(list.every((x) => x.ms === 100));
});

test('sentences take the finger used after the same letter, and skip unclear letters and spaces', () => {
  const list = sentencePairs(record.trials, record.words);
  assert.deepEqual(list.map((x) => `${x.a}${x.b} ${FINGERS[x.f]}>${FINGERS[x.g]}`), ['ki RI>RM', 'in RM>RI', 'no RI>RM', 'ko RI>RM', 'no RI>RM']);
  assert.deepEqual(list.map((x) => x.slip), [false, false, false, false, true]);
});

test('kinds of moves come from the real fingers', () => {
  const kind = (a, f, b, g) => classify(charPosition(a), F(f), charPosition(b), F(g));
  assert.equal(kind('d', 'LI', 'e', 'LM'), 'outward');
  assert.equal(kind('d', 'LM', 'e', 'LM'), 'same');
  assert.equal(kind('o', 'RM', 'k', 'RI'), 'inward');
  assert.equal(kind('o', 'RM', 'o', 'RM'), 'repeat');
  assert.equal(kind('o', 'RM', 'e', 'LM'), 'alternate');
});

test('habits mix the noted fingers with the standard one', () => {
  const table = habits(record.words);
  const o = charPosition('o');
  assert.equal(table[o][F('RM')], 3 / 4);
  assert.equal(table[o][F('RR')], 1 / 4);
  assert.equal(table[charPosition('q')][finger(charPosition('q'))], 1);
});
