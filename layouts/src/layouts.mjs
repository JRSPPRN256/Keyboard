// Every layout that is compared. Swipe layouts have letters only (rows of 10, 9 and 7, like a phone).
// Physical layouts have the 30 keys of the three letter rows: 26 letters and ; , . /

export const LETTERS = 'abcdefghijklmnopqrstuvwxyz';
export const PUNCTUATION = ';,./';
export const KEYS30 = LETTERS + PUNCTUATION;

export const SWIPE = {
  jun: { label: 'Junさんの案', rows: ['xpymrouwfz', 'vbleaksjq', 'gdnihtc'] },
  qwerty: { label: 'QWERTY', rows: ['qwertyuiop', 'asdfghjkl', 'zxcvbnm'] },
};

// Jun's physical layout has 10, 9 and 7 letters, so ; , . / stay where QWERTY has them.
// Cuyz and Cuyp: https://zenn.dev/paalon/articles/75012d13efb267
export const PHYSICAL = {
  jun: { label: 'Junさんの案', rows: ['fbkwrqoyvz', 'csthneaiu;', 'gdmlxjp,./'] },
  cuyz: { label: 'Cuyz', rows: [';cuyzvdhgj', 'aoei.ktnsr', 'qx,p/fwmbl'] },
  cuyp: { label: 'Cuyp', rows: [';cuypvdhgj', 'aoei.ktnsr', 'qx,z/fwmbl'] },
  qwerty: { label: 'QWERTY', rows: ['qwertyuiop', 'asdfghjkl;', 'zxcvbnm,./'] },
};

/** Throws unless [rows] holds each key of [keys] exactly once in rows of the given lengths. */
export function checkLayout(rows, keys, lengths) {
  const got = rows.map((r) => r.length);
  if (got.length !== lengths.length || got.some((n, i) => n !== lengths[i])) {
    throw new Error(`rows of ${got.join('/')} keys, expected ${lengths.join('/')}`);
  }
  const sorted = [...rows.join('')].sort().join('');
  if (sorted !== [...keys].sort().join('')) throw new Error(`keys do not match: ${rows.join(' ')}`);
  return rows;
}

for (const l of Object.values(SWIPE)) checkLayout(l.rows, LETTERS, [10, 9, 7]);
for (const l of Object.values(PHYSICAL)) checkLayout(l.rows, KEYS30, [10, 10, 10]);
