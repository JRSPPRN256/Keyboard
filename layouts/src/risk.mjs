// A quick estimate of how often swipes are misread, for the search. The recognition test in decoder.mjs takes
// seconds per layout; this takes a small part of that and orders layouts almost the same way.
//
// For every target word, each word that starts and ends near it is a rival. Its margin is how much worse the
// recogniser would score it than the target on the target's own ideal trace: the squared distance between the two
// ideal traces, plus the difference in word cost. A rival adds exp(-sharpness * margin), and a target counts 1 at most.

import { CONTEXTS } from './decoder.mjs';
import { PICK_MS, REDO_MS } from './setup.mjs';

/**
 * - scale: cost per squared key width of distance and key width of trace
 * - cap: squared distances above this count as this much, because the recogniser caps them too
 * - limit: rivals with a larger margin are left out, because they add almost nothing
 * Of the settings tried, these follow the simulated errors of 40 varied layouts best: correlation 0.88 with
 * 20,000 rivals and 0.91 with 60,000.
 */
export const RISK = { samples: 16, scale: 3.6, cap: 1.7, sharpness: 0.6, limit: 9 };
const { samples: SAMPLES, scale: SCALE, cap: CAP, sharpness: SHARPNESS, limit: LIMIT } = RISK;

const shared = (Type, list) => { const out = new Type(new SharedArrayBuffer(Type.BYTES_PER_ELEMENT * list.length)); out.set(list); return out; };

/**
 * Time per unit that one unit of risk costs. Over the same 40 layouts the share of words that were not first was
 * 0.048 + 1.345 risk, and of words not in the first three -0.001 + 0.566 risk.
 */
export const RISK_MS = PICK_MS * (1.345 - 0.566) + REDO_MS * 0.566;

/**
 * The data that all threads share. [words] and [trie] come from setup.mjs, [targets] are tokens with word numbers.
 * Only the [count] most frequent words are rivals, besides the targets themselves.
 */
export function rivals({ words, trie, targets, count = 20000 }) {
  const cost = (w) => Math.min(w.ja ?? Infinity, w.en ?? Infinity);
  const keep = new Set([...words.keys()].sort((a, b) => cost(words[a]) - cost(words[b])).slice(0, count));
  for (const t of targets) keep.add(t.word);
  const group = (w) => (words[w].trace.charCodeAt(0) - 97) * 26 + words[w].trace.charCodeAt(words[w].trace.length - 1) - 97;
  // Words with the same first and last letter are next to each other.
  const ids = [...keep].sort((a, b) => group(a) - group(b) || a - b);
  const at = new Map(ids.map((w, i) => [w, i]));
  const start = new Int32Array(ids.length + 1);
  ids.forEach((w, i) => { start[i + 1] = start[i] + words[w].trace.length; });
  const keys = new Uint8Array(start[ids.length]);
  ids.forEach((w, i) => { for (let j = 0; j < words[w].trace.length; j++) keys[start[i] + j] = words[w].trace.charCodeAt(j) - 97; });
  const groups = new Int32Array(26 * 26 + 1);
  for (const w of ids) groups[group(w) + 1]++;
  for (let g = 0; g < 26 * 26; g++) groups[g + 1] += groups[g];
  // The same word after the same language is one target.
  const merged = new Map();
  for (const t of targets) {
    const id = at.get(t.word) * CONTEXTS.length + t.context;
    merged.set(id, (merged.get(id) ?? 0) + t.weight);
  }
  const total = [...merged.values()].reduce((a, b) => a + b, 0);
  return {
    size: ids.length, start: shared(Int32Array, start), keys: shared(Uint8Array, keys), groups: shared(Int32Array, groups),
    prior: CONTEXTS.map((_, c) => shared(Float32Array, ids.map((w) => trie.prior[c][w]))),
    target: shared(Int32Array, [...merged.keys()]), weight: shared(Float64Array, [...merged.values()].map((w) => w / total)),
  };
}

/** Points at equal distances along every word's ideal trace, and the length of the traces. */
function sample({ size, start, keys }, geo, points, lengths) {
  const along = new Float64Array(64);
  for (let i = 0; i < size; i++) {
    const s = start[i];
    const n = start[i + 1] - s;
    for (let j = 1; j < n; j++) {
      const a = keys[s + j - 1];
      const b = keys[s + j];
      along[j] = along[j - 1] + Math.sqrt((geo.x[a] - geo.x[b]) ** 2 + (geo.y[a] - geo.y[b]) ** 2);
    }
    const length = along[n - 1];
    lengths[i] = length;
    let j = 0;
    for (let p = 0; p < SAMPLES; p++) {
      const want = (length * p) / (SAMPLES - 1);
      while (j < n - 2 && along[j + 1] < want) j++;
      const step = along[j + 1] - along[j];
      const u = step > 0 ? Math.min(1, (want - along[j]) / step) : 0;
      const a = keys[s + j];
      const b = keys[s + j + 1];
      points[(i * SAMPLES + p) * 2] = geo.x[a] + u * (geo.x[b] - geo.x[a]);
      points[(i * SAMPLES + p) * 2 + 1] = geo.y[a] + u * (geo.y[b] - geo.y[a]);
    }
  }
}

export class Risk {
  constructor(data) {
    this.data = data;
    this.points = new Float32Array(data.size * SAMPLES * 2);
    this.lengths = new Float32Array(data.size);
    this.centres = new Float32Array(data.size * 4);
  }

  /** Mean over all targets of the summed rivals, 0 to 1. */
  measure(geo) {
    const { data, points, lengths, centres } = this;
    const { start, keys, groups, prior, target, weight } = data;
    sample(data, geo, points, lengths);
    const half = SAMPLES / 2;
    for (let i = 0; i < data.size; i++) {
      for (let h = 0; h < 2; h++) {
        let x = 0;
        let y = 0;
        for (let p = (i * SAMPLES + h * half) * 2, end = p + SAMPLES; p < end; p += 2) { x += points[p]; y += points[p + 1]; }
        centres[i * 4 + h * 2] = x / half;
        centres[i * 4 + h * 2 + 1] = y / half;
      }
    }
    const near = Array.from({ length: 26 }, (_, a) => {
      const list = [];
      for (let b = 0; b < 26; b++) if (Math.hypot(geo.x[a] - geo.x[b], geo.y[a] - geo.y[b]) <= geo.diagonal + 1e-9) list.push(b);
      return list;
    });
    let risk = 0;
    for (let n = 0; n < target.length; n++) {
      const i = Math.floor(target[n] / CONTEXTS.length);
      const costs = prior[target[n] % CONTEXTS.length];
      const own = costs[i];
      const scale = (SCALE * (lengths[i] + 1)) / SAMPLES;
      const at = i * SAMPLES * 2;
      const [ax, ay, bx, by] = centres.subarray(i * 4, i * 4 + 4);
      let sum = 0;
      for (const f of near[keys[start[i]]]) {
        for (const l of near[keys[start[i + 1] - 1]]) {
          for (let o = groups[f * 26 + l], end = groups[f * 26 + l + 1]; o < end; o++) {
            const most = (LIMIT + own - costs[o]) / scale;
            // Rivals whose halves lie too far apart on average are skipped before their points are compared. Because
            // of the cap a few of them would still have counted: 0.2% of the risk at most on the layouts tried.
            const cx = centres[o * 4] - ax;
            const cy = centres[o * 4 + 1] - ay;
            const dx = centres[o * 4 + 2] - bx;
            const dy = centres[o * 4 + 3] - by;
            if ((cx * cx + cy * cy + dx * dx + dy * dy) * half >= most || o === i) continue;
            let d = 0;
            for (let p = at, q = o * SAMPLES * 2, stop = p + SAMPLES * 2; p < stop && d < most; p += 2, q += 2) {
              const x = points[p] - points[q];
              const y = points[p + 1] - points[q + 1];
              const s = x * x + y * y;
              d += s < CAP ? s : CAP;
            }
            if (d < most) sum += Math.exp(-SHARPNESS * (scale * d + costs[o] - own));
          }
        }
      }
      risk += weight[n] * Math.min(1, sum);
    }
    return risk;
  }
}
