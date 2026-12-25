// Simulated annealing over key positions.

import { LETTERS } from './layouts.mjs';
import { random } from './decoder.mjs';
import { geometry, speed } from './swipe.mjs';

/**
 * Physical keyboard: places [n] keys on [n] positions so that sum(flow[a,b] * cost[pos a, pos b]) plus
 * sum(single[a, pos a]) is lowest. Keys in [fixed] stay where they are in [start].
 */
export function annealPairs({ n, flow, cost, single = null, start, fixed = [], seed = 1, steps = 400000 }) {
  const rnd = random(seed);
  const at = Int32Array.from(start);
  const free = [...at.keys()].filter((k) => !fixed.includes(k));
  const total = () => {
    let s = 0;
    for (let a = 0; a < n; a++) {
      if (single) s += single[a * n + at[a]];
      for (let b = 0; b < n; b++) s += flow[a * n + b] * cost[at[a] * n + at[b]];
    }
    return s;
  };
  const change = (a, b) => {
    const p = at[a];
    const q = at[b];
    let d = flow[a * n + a] * (cost[q * n + q] - cost[p * n + p]) + flow[b * n + b] * (cost[p * n + p] - cost[q * n + q])
      + flow[a * n + b] * (cost[q * n + p] - cost[p * n + q]) + flow[b * n + a] * (cost[p * n + q] - cost[q * n + p]);
    if (single) d += single[a * n + q] - single[a * n + p] + single[b * n + p] - single[b * n + q];
    for (let c = 0; c < n; c++) {
      if (c === a || c === b) continue;
      const r = at[c];
      d += (flow[a * n + c] - flow[b * n + c]) * (cost[q * n + r] - cost[p * n + r])
        + (flow[c * n + a] - flow[c * n + b]) * (cost[r * n + q] - cost[r * n + p]);
    }
    return d;
  };
  // Shuffle, so that runs with different seeds start in different places.
  for (let i = free.length - 1; i > 0; i--) {
    const j = Math.floor(rnd() * (i + 1));
    [at[free[i]], at[free[j]]] = [at[free[j]], at[free[i]]];
  }
  let now = total();
  let best = now;
  let bestAt = Int32Array.from(at);
  const hot = now * 0.02;
  const cold = now * 0.00002;
  for (let i = 0; i < steps; i++) {
    const a = free[Math.floor(rnd() * free.length)];
    const b = free[Math.floor(rnd() * free.length)];
    if (a === b) continue;
    const d = change(a, b);
    if (d <= 0 || rnd() < Math.exp(-d / (hot * (cold / hot) ** (i / steps)))) {
      [at[a], at[b]] = [at[b], at[a]];
      now += d;
      if (now < best - 1e-12) { best = now; bestAt = Int32Array.from(at); }
    }
  }
  return { at: bestAt, cost: best };
}

/**
 * Phone: looks for the swipe layout with the least time per unit: drawing time plus [price] ms for each unit of
 * [risk] (see risk.mjs). Swaps of two letters, first on drawing time alone, which is quick, then on both.
 * With [start] it stays near that layout. Returns the [keep] best layouts it met, best first.
 */
export function annealSwipe({ lexicon, risk, price, shape = [10, 9, 7], start = null, seed = 1, steps = 6000, hot = 12, cold = 0.5, aspect, keep = 5 }) {
  const rnd = random(seed);
  const letters = start ? [...start.join('')] : [...LETTERS];
  const rowsOf = () => { let i = 0; return shape.map((n) => letters.slice(i, (i += n)).join('')); };
  const swap = () => {
    const a = Math.floor(rnd() * 26);
    const b = (a + 1 + Math.floor(rnd() * 25)) % 26;
    [letters[a], letters[b]] = [letters[b], letters[a]];
    return () => { [letters[a], letters[b]] = [letters[b], letters[a]]; };
  };
  if (!start) {
    for (let i = letters.length - 1; i > 0; i--) {
      const j = Math.floor(rnd() * (i + 1));
      [letters[i], letters[j]] = [letters[j], letters[i]];
    }
    let now = Infinity;
    for (let i = 0; i < 20000; i++) {
      const undo = swap();
      const { ms } = speed(lexicon, geometry(rowsOf(), aspect));
      if (ms <= now - 5 * hot * (0.2 ** (i / 20000)) * Math.log(1 - rnd())) now = ms; else undo();
    }
  }
  const best = [];
  let last = 0;
  /**
   * The layout's cost if it can be at most [limit]. Measuring risk is slow, so layouts that would need less than
   * 0.7 of the last accepted risk are ruled out by their time: one swap in a hundred lowers it that far.
   */
  const measure = (limit) => {
    const rows = rowsOf();
    const geo = geometry(rows, aspect);
    const { ms } = speed(lexicon, geo);
    if (ms + price * 0.7 * last > limit) return { cost: Infinity };
    const r = price ? risk.measure(geo) : 0;
    const cost = ms + price * r;
    if (best.length < keep || cost < best.at(-1).cost) {
      best.push({ rows, ms, risk: r, cost });
      best.sort((a, b) => a.cost - b.cost);
      best.length = Math.min(best.length, keep);
    }
    return { cost, r };
  };
  const first = measure(Infinity);
  let now = first.cost;
  last = first.r;
  for (let i = 0; i < steps; i++) {
    const undo = swap();
    const limit = now - hot * (cold / hot) ** (i / steps) * Math.log(1 - rnd());
    const next = measure(limit);
    if (next.cost <= limit) { now = next.cost; last = next.r; } else undo();
  }
  return best;
}
