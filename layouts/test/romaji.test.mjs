import test from 'node:test';
import assert from 'node:assert/strict';
import { HEPBURN, KUNREI, traced, typed } from '../src/romaji.mjs';

test('typed romaji follows the chosen spelling', () => {
  assert.equal(typed('しゃしんをとった', HEPBURN), 'shashinwototta');
  assert.equal(typed('しゃしんをとった', KUNREI), 'syasinwototta');
  assert.equal(typed('ちょっとじかん', HEPBURN), 'chottojikann');
  assert.equal(typed('ふじつ', KUNREI), 'huzitu');
});

test('ん is doubled where a single n would be read differently', () => {
  assert.equal(typed('こんな'), 'konnna');
  assert.equal(typed('ほんや'), 'honnya');
  assert.equal(typed('きんえん'), 'kinnenn');
  assert.equal(typed('かんじ'), 'kanji');
  assert.equal(typed('かんじ', { ...HEPBURN, ん: 'nn' }), 'kannji');
});

test('loanword kana and the long vowel mark', () => {
  assert.equal(typed('パーティー'), 'pa-thi-');
  assert.equal(typed('ヴァイオリン'), 'vaiorinn');
  assert.equal(typed('ウェブ'), 'webu');
  assert.equal(typed('あっ'), 'axtsu');
});

test('traced letters merge runs and skip っ and ー', () => {
  assert.equal(traced('きょうは'), 'kyouha');
  assert.equal(traced('きって', KUNREI), 'kite');
  assert.equal(traced('スケート'), 'suketo');
  assert.equal(traced('おおきい'), 'oki');
  assert.equal(traced('こんな'), 'kona');
});

test('unknown characters are an error, not silently dropped', () => {
  assert.throws(() => typed('漢字'), /no romaji/);
});
