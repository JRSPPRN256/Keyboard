// Two layout measures for gesture typing, as defined by Smith, Bi and Zhai (CHI 2015,
// "Optimizing Touchscreen Keyboards for Gesture Typing"). Lengths are in key widths unless a name says mm.
//
// speed:   time to draw a word's ideal trace with the CLC model, 68.8 * mm^0.469 ms per straight segment.
// clarity: mean distance between a word's ideal trace and the closest trace of another word.

/** Width of a phone key in mm (Nexus 5 in the paper). Key height is ASPECT times the width, as in the IME. */
export const KEY_MM = 6.22;
export const ASPECT = 1.4;
const SAMPLES = 40;

/** Key centres of the 26 letters. Every row is centred, as in the IME (KeyLayout.kt). */
export function geometry(rows, aspect = ASPECT) {
  const columns = Math.max(...rows.map((r) => r.length));
  const x = new Float64Array(26);
  const y = new Float64Array(26);
  rows.forEach((row, r) => {
    const left = (columns - row.length) / 2;
    [...row].forEach((ch, c) => {
      const k = ch.charCodeAt(0) - 97;
      x[k] = left + c + 0.5;
      y[k] = (r + 0.5) * aspect;
    });
  });
  return { x, y, diagonal: Math.hypot(1, aspect) };
}

/**
 * Words to evaluate. [entries] is [{ trace, weight, ... }]. Words with the same letters after merging runs
 * cannot be told apart on any layout, so they become one entry.
 */
export class Lexicon {
  constructor(entries) {
    const byTrace = new Map();
    for (const e of entries) byTrace.set(e.trace, (byTrace.get(e.trace) ?? 0) + e.weight);
    this.traces = [...byTrace.keys()].sort((a, b) => byTrace.get(b) - byTrace.get(a) || (a < b ? -1 : 1));
    const total = [...byTrace.values()].reduce((a, b) => a + b, 0);
    this.weight = Float64Array.from(this.traces, (t) => byTrace.get(t) / total);
    this.size = this.traces.length;
    this.start = new Int32Array(this.size + 1);
    this.traces.forEach((t, i) => { this.start[i + 1] = this.start[i] + t.length; });
    this.keys = new Uint8Array(this.start[this.size]);
    this.traces.forEach((t, i) => { for (let j = 0; j < t.length; j++) this.keys[this.start[i] + j] = t.charCodeAt(j) - 97; });
    // Weighted number of times each key pair is drawn, both directions together.
    this.pairs = new Float64Array(26 * 26);
    this.segments = 0;
    for (let i = 0; i < this.size; i++) {
      for (let j = this.start[i] + 1; j < this.start[i + 1]; j++) {
        this.pairs[this.keys[j - 1] * 26 + this.keys[j]] += this.weight[i];
        this.segments += this.weight[i];
      }
    }
    // Words grouped by first and last key, for the nearest neighbour search. Group g is grouped[groupStart[g]...].
    const group = (i) => this.keys[this.start[i]] * 26 + this.keys[this.start[i + 1] - 1];
    this.grouped = Int32Array.from({ length: this.size }, (_, i) => i).sort((i, j) => group(i) - group(j) || i - j);
    this.groupStart = new Int32Array(26 * 26 + 1);
    for (let i = 0; i < this.size; i++) this.groupStart[group(i) + 1]++;
    for (let g = 0; g < 26 * 26; g++) this.groupStart[g + 1] += this.groupStart[g];
  }
}

/** Mean time (ms) and mean path (key widths) of one word's ideal trace. */
export function speed(lexicon, geo, keyMm = KEY_MM) {
  let ms = 0;
  let path = 0;
  for (let a = 0; a < 26; a++) {
    for (let b = 0; b < 26; b++) {
      const w = lexicon.pairs[a * 26 + b];
      if (w === 0) continue;
      const d = Math.hypot(geo.x[a] - geo.x[b], geo.y[a] - geo.y[b]);
      path += w * d;
      ms += w * 68.8 * (d * keyMm) ** 0.469;
    }
  }
  return { ms, path };
}

/** Time (ms) to draw one trace. The mean over a lexicon is [speed]. */
export function drawMs(trace, geo, keyMm = KEY_MM) {
  let ms = 0;
  for (let j = 1; j < trace.length; j++) {
    const [a, b] = [trace.charCodeAt(j - 1) - 97, trace.charCodeAt(j) - 97];
    ms += 68.8 * (Math.hypot(geo.x[a] - geo.x[b], geo.y[a] - geo.y[b]) * keyMm) ** 0.469;
  }
  return ms;
}

/** Points at equal distances along every word's ideal trace: n points of x, y per word. */
export function sampleTraces(lexicon, geo, n = SAMPLES) {
  const out = new Float32Array(lexicon.size * n * 2);
  const along = new Float64Array(64);
  for (let i = 0; i < lexicon.size; i++) {
    const s = lexicon.start[i];
    const len = lexicon.start[i + 1] - s;
    const at = len <= 64 ? along : new Float64Array(len);
    at[0] = 0;
    for (let j = 1; j < len; j++) {
      const a = lexicon.keys[s + j - 1];
      const b = lexicon.keys[s + j];
      at[j] = at[j - 1] + Math.hypot(geo.x[a] - geo.x[b], geo.y[a] - geo.y[b]);
    }
    const length = at[len - 1];
    let j = 0;
    for (let p = 0; p < n; p++) {
      const target = (length * p) / (n - 1);
      while (j < len - 2 && at[j + 1] < target) j++;
      const step = at[j + 1] - at[j];
      const u = step > 0 ? Math.min(1, (target - at[j]) / step) : 0;
      const a = lexicon.keys[s + j];
      const b = lexicon.keys[s + j + 1];
      out[(i * n + p) * 2] = geo.x[a] + u * (geo.x[b] - geo.x[a]);
      out[(i * n + p) * 2 + 1] = geo.y[a] + u * (geo.y[b] - geo.y[a]);
    }
  }
  return out;
}

/**
 * Distance from every word to its nearest neighbour. Like the paper, only words whose first and last keys lie
 * within one key diagonal are candidates. A word without a candidate gets [geo.diagonal].
 *
 * The mean distance between two traces is never less than the distance between their centres, taken for the
 * first and the second half separately. That bound drops most candidates before their points are compared.
 */
export function nearest(lexicon, geo, { samples = SAMPLES, only = lexicon.size } = {}) {
  const { keys, start, grouped, groupStart } = lexicon;
  const points = sampleTraces(lexicon, geo, samples);
  const half = samples >> 1;
  const rest = samples - half;
  const centres = new Float32Array(lexicon.size * 4);
  const centreOf = new Float32Array(lexicon.size * 4);
  for (let g = 0; g < lexicon.size; g++) {
    const at = grouped[g] * samples * 2;
    let [ax, ay, bx, by] = [0, 0, 0, 0];
    for (let p = 0; p < half; p++) { ax += points[at + p * 2]; ay += points[at + p * 2 + 1]; }
    for (let p = half; p < samples; p++) { bx += points[at + p * 2]; by += points[at + p * 2 + 1]; }
    centres.set([ax / half, ay / half, bx / rest, by / rest], g * 4);
    centreOf.set([ax / half, ay / half, bx / rest, by / rest], grouped[g] * 4);
  }
  const near = Array.from({ length: 26 }, (_, a) => {
    const list = [];
    for (let b = 0; b < 26; b++) if (Math.hypot(geo.x[a] - geo.x[b], geo.y[a] - geo.y[b]) <= geo.diagonal + 1e-9) list.push(b);
    // The key itself first: words with the same ends are usually the closest.
    return Int32Array.from(list.sort((b, c) => (c === a) - (b === a)));
  });
  const distance = new Float64Array(only);
  const neighbour = new Int32Array(only).fill(-1);
  for (let i = 0; i < only; i++) {
    let best = geo.diagonal * samples;
    let who = -1;
    const at = i * samples * 2;
    const ax = centreOf[i * 4];
    const ay = centreOf[i * 4 + 1];
    const bx = centreOf[i * 4 + 2];
    const by = centreOf[i * 4 + 3];
    const firsts = near[keys[start[i]]];
    const lasts = near[keys[start[i + 1] - 1]];
    for (let s = 0; s < firsts.length; s++) {
      for (let e = 0; e < lasts.length; e++) {
        const group = firsts[s] * 26 + lasts[e];
        for (let g = groupStart[group]; g < groupStart[group + 1]; g++) {
          const cx = centres[g * 4] - ax;
          const cy = centres[g * 4 + 1] - ay;
          const dx = centres[g * 4 + 2] - bx;
          const dy = centres[g * 4 + 3] - by;
          if (Math.sqrt(cx * cx + cy * cy) * half + Math.sqrt(dx * dx + dy * dy) * rest >= best + 1e-3) continue;
          const o = grouped[g];
          if (o === i) continue;
          const to = o * samples * 2;
          let sum = 0;
          for (let p = 0; p < samples * 2 && sum < best; p += 2) {
            const x = points[at + p] - points[to + p];
            const y = points[at + p + 1] - points[to + p + 1];
            sum += Math.sqrt(x * x + y * y);
          }
          if (sum < best) { best = sum; who = o; }
        }
      }
    }
    distance[i] = best / samples;
    neighbour[i] = who;
  }
  return { distance, neighbour };
}

/** Frequency-weighted mean distance to the nearest neighbour, in key widths. Higher is easier to recognise. */
export function clarity(lexicon, geo, options) {
  const { distance } = nearest(lexicon, geo, options);
  let sum = 0;
  let weight = 0;
  for (let i = 0; i < distance.length; i++) { sum += lexicon.weight[i] * distance[i]; weight += lexicon.weight[i]; }
  return sum / weight;
}
