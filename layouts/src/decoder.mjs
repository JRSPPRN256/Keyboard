// Swipe recognition with simulated finger noise. The scoring is the one in the IME
// (android-ime SwipeDecoder.kt, first weights), so an error rate here says what the IME would do
// with the same words. Lengths are in key widths, costs in nats.

export const WEIGHTS = {
  keySigma: 0.5, endSigma: 0.6, lineSigma: 0.45, lineWeight: 0.3, lineCap: 4,
  lengthSigma: 0.6, lengthSlack: 0.12, language: 0.8,
};
/** Finger noise in Conway and Sangaline (arXiv 1503.06300): 0.25 * sqrt(key area) in x and in y. */
export const noiseSigma = (aspect) => 0.25 * Math.sqrt(aspect);

const SPACING = 0.3;
const MAX_POINTS = 96;
const MAX_DEPTH = 40;
/** Words with a shape cost above this are not considered, as in the IME. */
const LIMIT = 40;
const INFINITE = 1e9;

/** Deterministic random numbers, so that every layout is tested with the same words and the same noise. */
export function random(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
export function normal(rnd) {
  return Math.sqrt(-2 * Math.log(1 - rnd())) * Math.cos(2 * Math.PI * rnd());
}

/** Evenly spaced points on a polyline, as the IME resamples a touch trace. */
export function resample(xs, ys) {
  const along = [0];
  for (let i = 1; i < xs.length; i++) along.push(along[i - 1] + Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]));
  const length = along[along.length - 1];
  const n = Math.min(MAX_POINTS, Math.max(2, Math.ceil(length / SPACING) + 1));
  const x = new Float64Array(n);
  const y = new Float64Array(n);
  let j = 0;
  for (let i = 0; i < n; i++) {
    const at = (length * i) / (n - 1);
    while (j < xs.length - 2 && along[j + 1] < at) j++;
    const step = along[j + 1] - along[j];
    const u = step > 0 ? Math.min(1, Math.max(0, (at - along[j]) / step)) : 0;
    x[i] = xs[j] + u * (xs[j + 1] - xs[j]);
    y[i] = ys[j] + u * (ys[j + 1] - ys[j]);
  }
  return { x, y, length };
}

/**
 * The trace of a person who aims at each key with an error. [rounding] > 0 also cuts the corners: every point
 * becomes the mean of the trace within that distance, except at the two ends.
 */
export function noisyTrace(keys, geo, rnd, sigma, rounding = 0) {
  const xs = [];
  const ys = [];
  for (const k of keys) {
    xs.push(geo.x[k] + sigma * normal(rnd));
    ys.push(geo.y[k] + sigma * normal(rnd));
  }
  const line = resample(xs, ys);
  if (rounding === 0) return line;
  const n = line.x.length;
  const reach = Math.round((rounding / line.length) * (n - 1));
  const x = new Float64Array(n);
  const y = new Float64Array(n);
  for (let i = 0; i < n; i++) {
    const r = Math.min(reach, i, n - 1 - i);
    for (let j = i - r; j <= i + r; j++) { x[i] += line.x[j]; y[i] += line.y[j]; }
    x[i] /= 2 * r + 1;
    y[i] /= 2 * r + 1;
  }
  return resample(x, y);
}

/** Letter trie over the traces of a lexicon, with each word's language cost. */
export class Trie {
  constructor(lexicon, weights = WEIGHTS) {
    this.lexicon = lexicon;
    this.weights = weights;
    let nodes = 1;
    for (let i = 0; i < lexicon.size; i++) nodes += lexicon.traces[i].length;
    this.child = new Int32Array(nodes * 26).fill(-1);
    this.word = new Int32Array(nodes).fill(-1);
    this.prior = Float64Array.from(lexicon.weight, (p) => -weights.language * Math.log(p));
    // The lowest word cost at or below each node: no word there can score better than shape + reachable.
    this.reachable = new Float64Array(nodes).fill(Infinity);
    let used = 1;
    for (let i = 0; i < lexicon.size; i++) {
      let node = 0;
      this.reachable[0] = Math.min(this.reachable[0], this.prior[i]);
      for (let j = lexicon.start[i]; j < lexicon.start[i + 1]; j++) {
        const at = node * 26 + lexicon.keys[j];
        if (this.child[at] < 0) this.child[at] = used++;
        node = this.child[at];
        this.reachable[node] = Math.min(this.reachable[node], this.prior[i]);
      }
      this.word[node] = i;
    }
    this.rows = new Float64Array((MAX_DEPTH + 1) * MAX_POINTS);
  }

  /** The [count] best words for a trace: [{ word, score, shape }], best first. */
  decode(trace, geo, count = 3) {
    const w = this.weights;
    const n = trace.x.length;
    const { child, word, prior, reachable, rows } = this;
    const hits = new Array(26);
    const lines = new Array(26 * 26);
    const hit = (k) => {
      if (hits[k]) return hits[k];
      const out = new Float64Array(n);
      for (let t = 0; t < n; t++) {
        const dx = trace.x[t] - geo.x[k];
        const dy = trace.y[t] - geo.y[k];
        const s = t === 0 || t === n - 1 ? w.endSigma : w.keySigma;
        out[t] = (dx * dx + dy * dy) / (2 * s * s);
      }
      return (hits[k] = out);
    };
    // Entry t is the cost of points 0 until t for lying off the line from a to b.
    const line = (a, b) => {
      if (lines[a * 26 + b]) return lines[a * 26 + b];
      const out = new Float64Array(n + 1);
      const vx = geo.x[b] - geo.x[a];
      const vy = geo.y[b] - geo.y[a];
      const len2 = Math.max(vx * vx + vy * vy, 1e-6);
      for (let t = 0; t < n; t++) {
        const px = trace.x[t] - geo.x[a];
        const py = trace.y[t] - geo.y[a];
        const u = Math.min(1, Math.max(0, (px * vx + py * vy) / len2));
        const dx = px - u * vx;
        const dy = py - u * vy;
        out[t + 1] = out[t] + w.lineWeight * Math.min((dx * dx + dy * dy) / (2 * w.lineSigma * w.lineSigma), w.lineCap);
      }
      return (lines[a * 26 + b] = out);
    };
    const best = [];
    /** A branch is worth following only if its best possible score is below this. */
    let worst = Infinity;
    const offer = (i, shape) => {
      const score = shape + prior[i];
      if (score >= worst) return;
      let at = best.length;
      while (at > 0 && best[at - 1].score > score) at--;
      best.splice(at, 0, { word: i, score, shape });
      if (best.length > count) best.pop();
      if (best.length === count) worst = best[count - 1].score;
    };
    const lengthCost = (path) => {
      const off = (trace.length - path) / (w.lengthSigma + w.lengthSlack * path);
      return (off * off) / 2;
    };
    const visit = (node, depth, key, path) => {
      const base = depth * MAX_POINTS;
      if (word[node] >= 0) {
        const shape = rows[base + n - 1] + lengthCost(path);
        if (shape <= LIMIT) offer(word[node], shape);
      }
      if (depth >= MAX_DEPTH) return;
      // The lowest cost of each child first. The children with the lowest cost are followed first, because
      // a good word found early lets more branches be dropped.
      const next = [];
      for (let k = 0; k < 26; k++) {
        const c = child[node * 26 + k];
        if (c < 0) continue;
        const h = hit(k);
        const l = line(key, k);
        let arrive = INFINITE;
        let lowest = INFINITE;
        for (let t = 0; t < n; t++) {
          const from = rows[base + t];
          const a = arrive + l[t];
          const v = (a < from ? a : from) + h[t];
          if (v < lowest) lowest = v;
          const leave = from - l[t + 1];
          if (leave < arrive) arrive = leave;
        }
        const far = path + Math.hypot(geo.x[key] - geo.x[k], geo.y[key] - geo.y[k]);
        // Once the path is longer than the trace, more letters only add to the length cost.
        const bound = lowest + (far > trace.length ? lengthCost(far) : 0);
        if (bound <= LIMIT && bound + reachable[c] < worst) next.push({ k, c, far, bound });
      }
      next.sort((a, b) => a.bound + reachable[a.c] - b.bound - reachable[b.c]);
      const into = base + MAX_POINTS;
      for (const { k, c, far, bound } of next) {
        if (bound + reachable[c] >= worst) continue;
        const h = hit(k);
        const l = line(key, k);
        let arrive = INFINITE;
        for (let t = 0; t < n; t++) {
          const from = rows[base + t];
          const a = arrive + l[t];
          // Two neighbouring keys can share one point when the trace is short.
          rows[into + t] = (a < from ? a : from) + h[t];
          const leave = from - l[t + 1];
          if (leave < arrive) arrive = leave;
        }
        visit(c, depth + 1, k, far);
      }
    };
    const starts = [];
    for (let k = 0; k < 26; k++) if (child[k] >= 0) starts.push({ k, first: hit(k)[0] });
    starts.sort((a, b) => a.first - b.first);
    for (const { k, first } of starts) {
      if (first > LIMIT || first + reachable[child[k]] >= worst) continue;
      rows.fill(INFINITE, MAX_POINTS, MAX_POINTS + n);
      rows[MAX_POINTS] = first;
      visit(child[k], 1, k, 0);
    }
    return best;
  }
}

/** Word numbers for a test, drawn by frequency with evenly spaced draws, which vary less than independent ones. */
export function drawWords(lexicon, count) {
  const out = new Int32Array(count);
  let i = 0;
  let sum = lexicon.weight[0];
  for (let n = 0; n < count; n++) {
    const at = (n + 0.5) / count;
    while (sum < at && i < lexicon.size - 1) sum += lexicon.weight[++i];
    out[n] = i;
  }
  return out;
}

/**
 * Recognises [draws] noisy traces per layout. Trace number n has the same word and the same noise on every
 * layout. Returns 1 for each trace whose word is first, and 1 for each whose word is among the first three.
 */
export function simulate(trie, geo, draws, { sigma, rounding = 0, seed = 1, from = 0, to = draws.length } = {}) {
  const { lexicon } = trie;
  const first = new Uint8Array(to - from);
  const three = new Uint8Array(to - from);
  for (let n = from; n < to; n++) {
    const i = draws[n];
    const keys = lexicon.keys.subarray(lexicon.start[i], lexicon.start[i + 1]);
    const trace = noisyTrace(keys, geo, random(seed * 1000003 + n), sigma, rounding);
    const found = trie.decode(trace, geo, 3);
    first[n - from] = found[0]?.word === i ? 1 : 0;
    three[n - from] = found.some((f) => f.word === i) ? 1 : 0;
  }
  return { first, three };
}
