// Simulated annealing over key positions.

import { LETTERS } from './layouts.mjs';
import { random } from './decoder.mjs';
import { clarity, geometry, speed } from './swipe.mjs';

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

/** Adds [item] to a Pareto front of { rows, ms, clarity }: less time and more clarity are better. */
export function addToFront(front, item) {
  if (front.some((f) => f.ms <= item.ms && f.clarity >= item.clarity)) return false;
  for (let i = front.length - 1; i >= 0; i--) if (item.ms <= front[i].ms && item.clarity >= front[i].clarity) front.splice(i, 1);
  front.push(item);
  return true;
}

/**
 * Phone: looks for swipe layouts that are quick to draw and easy to tell apart. [balance] 0 looks only at time,
 * 1 only at clarity. Both are taken relative to [reference]. Returns every layout on the way that no other beats.
 */
export function annealSwipe({ lexicon, shape = [10, 9, 7], balance = 0.5, reference, start = null, seed = 1, steps = 3000, aspect, only, samples = 20 }) {
  const rnd = random(seed);
  const rowsOf = (letters) => { let i = 0; return shape.map((n) => letters.slice(i, (i += n)).join('')); };
  const measure = (letters) => {
    const rows = rowsOf(letters);
    const geo = geometry(rows, aspect);
    return { rows, ms: speed(lexicon, geo).ms, clarity: clarity(lexicon, geo, { samples, only }) };
  };
  const value = (m) => (1 - balance) * (m.ms / reference.ms) - balance * (m.clarity / reference.clarity);
  const letters = start ? [...start.join('')] : [...LETTERS];
  if (!start) {
    for (let i = letters.length - 1; i > 0; i--) {
      const j = Math.floor(rnd() * (i + 1));
      [letters[i], letters[j]] = [letters[j], letters[i]];
    }
  }
  const front = [];
  let now = measure(letters);
  let nowValue = value(now);
  addToFront(front, now);
  const hot = start ? 0.01 : 0.05;
  const cold = 0.0003;
  for (let i = 0; i < steps; i++) {
    const a = Math.floor(rnd() * 26);
    const b = Math.floor(rnd() * 26);
    if (a === b) continue;
    [letters[a], letters[b]] = [letters[b], letters[a]];
    const next = measure(letters);
    const d = value(next) - nowValue;
    addToFront(front, next);
    if (d <= 0 || rnd() < Math.exp(-d / (hot * (cold / hot) ** (i / steps)))) {
      now = next;
      nowValue += d;
    } else [letters[a], letters[b]] = [letters[b], letters[a]];
  }
  return front;
}
