// Kana to romaji, in the spelling a person uses.
// typed:  every key press, for the physical keyboard (ん as n or nn, っ as a doubled consonant, ー as -).
// traced: the letters a swipe goes through. Runs of one letter are merged, and ー and っ add no letter.
//         This is the same rule as the IME (android-ime Romaji.traceVariants).

export const HEPBURN = {
  し: 'shi', ち: 'chi', つ: 'tsu', ふ: 'fu', じ: 'ji', しゃ: 'sha', ちゃ: 'cha', じゃ: 'ja', っ: 'double', ん: 'n',
};
export const KUNREI = {
  し: 'si', ち: 'ti', つ: 'tu', ふ: 'hu', じ: 'zi', しゃ: 'sya', ちゃ: 'tya', じゃ: 'zya', っ: 'double', ん: 'n',
};

/** How Jun types, as recorded with the fingering tool. */
export const JUN = {
  し: 'si', ち: 'ti', つ: 'tsu', ふ: 'fu', じ: 'ji', しゃ: 'sya', ちゃ: 'tya', じゃ: 'ja', っ: 'double', ん: 'n',
};

const VOWELS = 'aiueo';

function table(style) {
  const t = new Map();
  const row = (prefix, kana) => {
    kana.split(' ').forEach((k, i) => { if (k !== '_') t.set(k, prefix + VOWELS[i]); });
  };
  row('', 'あ い う え お');
  row('k', 'か き く け こ'); row('g', 'が ぎ ぐ げ ご');
  row('s', 'さ _ す せ そ'); row('z', 'ざ _ ず ぜ ぞ');
  row('t', 'た _ _ て と'); row('d', 'だ ぢ づ で ど');
  row('n', 'な に ぬ ね の'); row('h', 'は ひ _ へ ほ');
  row('b', 'ば び ぶ べ ぼ'); row('p', 'ぱ ぴ ぷ ぺ ぽ');
  row('m', 'ま み む め も'); row('y', 'や _ ゆ いぇ よ'); row('r', 'ら り る れ ろ');
  row('ky', 'きゃ きぃ きゅ きぇ きょ'); row('gy', 'ぎゃ ぎぃ ぎゅ ぎぇ ぎょ');
  row('ny', 'にゃ にぃ にゅ にぇ にょ'); row('hy', 'ひゃ ひぃ ひゅ ひぇ ひょ');
  row('by', 'びゃ びぃ びゅ びぇ びょ'); row('py', 'ぴゃ ぴぃ ぴゅ ぴぇ ぴょ');
  row('my', 'みゃ みぃ みゅ みぇ みょ'); row('ry', 'りゃ りぃ りゅ りぇ りょ');
  row('dy', 'ぢゃ ぢぃ ぢゅ ぢぇ ぢょ');
  row('v', 'ゔぁ ゔぃ ゔ ゔぇ ゔぉ'); row('f', 'ふぁ ふぃ _ ふぇ ふぉ'); t.set('ふゅ', 'fyu');
  row('ts', 'つぁ つぃ _ つぇ つぉ'); row('q', 'くぁ くぃ _ くぇ くぉ'); t.set('ぐぁ', 'gwa');
  row('x', 'ぁ ぃ ぅ ぇ ぉ');
  for (const [k, r] of Object.entries({
    わ: 'wa', うぃ: 'wi', うぇ: 'we', うぉ: 'who', を: 'wo',
    てぃ: 'thi', てゅ: 'thu', でぃ: 'dhi', でゅ: 'dhu', とぅ: 'twu', どぅ: 'dwu',
    ゃ: 'xya', ゅ: 'xyu', ょ: 'xyo', ゎ: 'xwa', ゐ: 'wi', ゑ: 'we',
  })) t.set(k, r);
  for (const k of ['し', 'ち', 'つ', 'ふ', 'じ']) t.set(k, style[k]);
  for (const [k, vowels] of [['しゃ', 'しゃ _ しゅ しぇ しょ'], ['ちゃ', 'ちゃ _ ちゅ ちぇ ちょ'], ['じゃ', 'じゃ _ じゅ じぇ じょ']]) {
    const prefix = style[k].slice(0, -1);
    vowels.split(' ').forEach((u, i) => { if (u !== '_') t.set(u, prefix + 'aiueo'[i]); });
  }
  return t;
}

const tables = new WeakMap();
const tableOf = (style) => {
  if (!tables.has(style)) tables.set(style, table(style));
  return tables.get(style);
};

/** Katakana to hiragana. The long vowel mark stays. */
export const hiragana = (s) => s.normalize('NFKC').replace(/[ァ-ヶ]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0x60));

/** Kana units with their romaji: [['きょ', 'kyo'], ['う', 'u'], ...]. っ, ん and ー keep romaji null. */
function units(kana, style) {
  const t = tableOf(style);
  const out = [];
  for (let i = 0; i < kana.length;) {
    const two = kana.slice(i, i + 2);
    if (two.length === 2 && t.has(two)) { out.push([two, t.get(two)]); i += 2; continue; }
    const one = kana[i++];
    if ('っんー'.includes(one)) out.push([one, null]);
    else if (t.has(one)) out.push([one, t.get(one)]);
    else throw new Error(`no romaji for ${one} in ${kana}`);
  }
  return out;
}

export function typed(kana, style = HEPBURN) {
  const u = units(hiragana(kana), style);
  let out = '';
  u.forEach(([k, r], i) => {
    const next = u[i + 1]?.[1] ?? '';
    if (r !== null) out += r;
    else if (k === 'ー') out += '-';
    else if (k === 'ん') out += style.ん === 'nn' || next === '' || 'aiueoyn'.includes(next[0]) ? 'nn' : 'n';
    else out += next !== '' && !'aiueon'.includes(next[0]) ? next[0] : style.つ === 'tsu' ? 'xtsu' : 'xtu';
  });
  return out;
}

export function traced(kana, style = HEPBURN) {
  const u = units(hiragana(kana), style);
  const letters = u.map(([k, r], i) => {
    if (r !== null) return r;
    if (k === 'ん') return 'n';
    if (k === 'っ' && i === u.length - 1) return 'xtu';
    return '';
  }).join('');
  return merge(letters);
}

/** Runs of the same letter become one: a finger cannot trace a letter twice in a row. */
export const merge = (letters) => letters.replace(/(.)\1+/g, '$1');
