// Swipe recognition with simulated finger noise. The scoring is the one in the IME
// (android-ime SwipeDecoder.kt), so an error rate here says what the IME would do with the same words.
// Lengths are in key widths, costs in nats.

export const WEIGHTS = {
  keySigma: 0.5, endSigma: 0.45, lineSigma: 0.35, lineWeight: 0.22, lineCap: 7,
  lengthSigma: 0.4, lengthSlack: 0.08, language: 0.5,
};
/** What came before the word: nothing, Japanese or English. */
export const CONTEXTS = ['start', 'ja', 'en'];
/** Extra cost of a word in each language, for each of [CONTEXTS]. */
const SWITCH = { ja: [0, 0, 2], en: [0.5, 2, 0] };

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

const shared = (Type, length) => new Type(new SharedArrayBuffer(Type.BYTES_PER_ELEMENT * length));

/**
 * Letter trie over [words], each { trace, ja, en }: the cost of the word in Mozc's units as Japanese and as English,
 * or undefined. The arrays are in shared memory, so that all threads use one copy.
 * Children of node n are first[n] until first[n + 1].
 */
export function buildTrie(words, weights = WEIGHTS) {
  const traces = words.map((w) => w.trace);
  const order = [...traces.keys()].sort((i, j) => (traces[i] < traces[j] ? -1 : traces[i] > traces[j] ? 1 : 0));
  const most = traces.reduce((a, t) => a + t.length, 1);
  const letter = new Uint8Array(most);
  const first = new Int32Array(most + 1);
  const word = new Int32Array(most).fill(-1);
  const from = new Int32Array(most);
  const to = new Int32Array(most);
  const depth = new Uint8Array(most);
  to[0] = order.length;
  let nodes = 1;
  for (let n = 0; n < nodes; n++) {
    first[n] = nodes;
    let i = from[n];
    const d = depth[n];
    if (i < to[n] && traces[order[i]].length === d) word[n] = order[i++];
    while (i < to[n]) {
      const c = traces[order[i]].charCodeAt(d);
      const start = i;
      while (i < to[n] && traces[order[i]].charCodeAt(d) === c) i++;
      letter[nodes] = c - 97; from[nodes] = start; to[nodes] = i; depth[nodes] = d + 1;
      nodes++;
    }
  }
  first[nodes] = nodes;
  const data = {
    weights, size: words.length, letter: shared(Uint8Array, nodes), first: shared(Int32Array, nodes + 1), word: shared(Int32Array, nodes), prior: [], least: [],
  };
  data.letter.set(letter.subarray(0, nodes));
  data.first.set(first.subarray(0, nodes + 1));
  data.word.set(word.subarray(0, nodes));
  CONTEXTS.forEach((_, c) => {
    const prior = shared(Float64Array, words.length);
    words.forEach((w, i) => {
      prior[i] = Math.min(...['ja', 'en'].filter((l) => w[l] !== undefined).map((l) => (weights.language * w[l]) / 500 + SWITCH[l][c]));
    });
    // The lowest word cost at or below each node: no word there can score better than shape + least.
    const least = shared(Float64Array, nodes);
    for (let n = nodes - 1; n >= 0; n--) {
      least[n] = word[n] < 0 ? Infinity : prior[word[n]];
      for (let k = first[n]; k < first[n + 1]; k++) if (least[k] < least[n]) least[n] = least[k];
    }
    data.prior.push(prior);
    data.least.push(least);
  });
  return data;
}

export class Trie {
  constructor(data) {
    this.data = data;
    this.rows = new Float64Array((MAX_DEPTH + 1) * MAX_POINTS);
  }

  /** The [count] best words for a trace: [{ word, score, shape }], best first. [context] is a number in CONTEXTS. */
  decode(trace, geo, { count = 3, context = 0 } = {}) {
    const { rows } = this;
    const { letter, first, word, weights: w } = this.data;
    const prior = this.data.prior[context];
    const reachable = this.data.least[context];
    const n = trace.x.length;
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
      for (let c = first[node]; c < first[node + 1]; c++) {
        const k = letter[c];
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
    for (let c = first[0]; c < first[1]; c++) starts.push({ c, at: hit(letter[c])[0] });
    starts.sort((a, b) => a.at - b.at);
    for (const { c, at } of starts) {
      if (at > LIMIT || at + reachable[c] >= worst) continue;
      rows.fill(INFINITE, MAX_POINTS, MAX_POINTS + n);
      rows[MAX_POINTS] = at;
      visit(c, 1, letter[c], 0);
    }
    return best;
  }
}

/**
 * Recognises one noisy trace of every token, { trace, word, context }, where word is its number in the trie.
 * Token number n gets the same noise on every layout. Returns 1 for each token whose word comes first, and 1 for
 * each whose word is among the first three.
 */
export function simulate(trie, geo, tokens, { sigma, rounding = 0, seed = 1, from = 0, to = tokens.length } = {}) {
  const first = new Uint8Array(to - from);
  const three = new Uint8Array(to - from);
  for (let n = from; n < to; n++) {
    const { trace: letters, word, context } = tokens[n];
    const keys = Uint8Array.from(letters, (c) => c.charCodeAt(0) - 97);
    const trace = noisyTrace(keys, geo, random(seed * 1000003 + n), sigma, rounding);
    const found = trie.decode(trace, geo, { context });
    first[n - from] = found[0]?.word === word ? 1 : 0;
    three[n - from] = found.some((f) => f.word === word) ? 1 : 0;
  }
  return { first, three };
}
