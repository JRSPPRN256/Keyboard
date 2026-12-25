// Reads one typing session (events.csv, trials.csv, session.json; see SPEC_FOR_MUSE.md) and measures
// what the fingers can do: tap speed, moves with one finger, two-finger speed, and reach of every key.

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { FINGERS, N, column, finger, hand, homeOf, isInner, positionOf, reachOut, row } from './physical.mjs';

export function parseCsv(text) {
  const rows = [];
  let cell = '';
  let line = [];
  let quoted = false;
  const s = text.replace(/^\uFEFF/, '');
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (quoted) {
      if (c === '"' && s[i + 1] === '"') { cell += '"'; i++; } else if (c === '"') quoted = false; else cell += c;
    } else if (c === '"') quoted = true;
    else if (c === ',') { line.push(cell); cell = ''; }
    else if (c === '\n' || c === '\r') {
      if (c === '\r' && s[i + 1] === '\n') i++;
      line.push(cell); rows.push(line); line = []; cell = '';
    } else cell += c;
  }
  if (cell !== '' || line.length) { line.push(cell); rows.push(line); }
  const [head, ...body] = rows.filter((r) => r.length > 1 || r[0] !== '');
  return body.map((r) => Object.fromEntries(head.map((h, i) => [h, r[i] ?? ''])));
}

export function loadSession(dir) {
  const read = (name) => {
    const path = join(dir, name);
    if (!existsSync(path)) throw new Error(`${path} がない`);
    return readFileSync(path, 'utf8');
  };
  return toSession(parseCsv(read('events.csv')), parseCsv(read('trials.csv')), JSON.parse(read('session.json')));
}

export function toSession(eventRows, trialRows, info) {
  const byTrial = new Map();
  for (const e of eventRows) {
    const event = { ...e, t: Number(e.t_ms), at: positionOf.get(e.code) ?? -1, target: positionOf.get(e.target_code) ?? -1 };
    if (!byTrial.has(e.trial_id)) byTrial.set(e.trial_id, []);
    byTrial.get(e.trial_id).push(event);
  }
  const trials = trialRows.map((t) => ({
    // A trial without an end was cut off by starting another task.
    ...t, ok: t.valid === '1' && t.end_ms !== '', effort: t.effort === '' ? null : Number(t.effort),
    positions: t.keys.split(' ').filter(Boolean).map((k) => positionOf.get(k) ?? -1),
    // Presses only: a held key repeats, and that is not a new press. Shift and other modifiers have long names.
    presses: (byTrial.get(t.trial_id) ?? []).filter((e) => e.type === 'down' && e.repeat !== '1' && e.key.length === 1),
    ups: (byTrial.get(t.trial_id) ?? []).filter((e) => e.type === 'up').length,
  }));
  return { info, trials, events: eventRows };
}

export function median(list) {
  if (list.length === 0) return NaN;
  const s = [...list].sort((a, b) => a - b);
  const m = s.length >> 1;
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
}
const mean = (list) => list.reduce((a, b) => a + b, 0) / list.length;
/** Spread that ignores outliers, on the scale of a standard deviation, as a share of the median. */
const spread = (list) => (1.4826 * median(list.map((x) => Math.abs(x - median(list))))) / median(list);

/** Intervals at the start of a trial are left out: the finger is still finding its rhythm. */
const WARM_UP = 3;
/** A gap longer than this many medians is a pause, not a slow press. */
const PAUSE = 3;
const steady = (list) => { const m = median(list); return list.filter((x) => x <= PAUSE * m); };

/** Task A for one trial: intervals between presses of the key, and presses of other keys. */
function taps(trial) {
  const key = trial.positions[0];
  const gaps = [];
  for (let i = 1; i < trial.presses.length; i++) {
    if (trial.presses[i].at === key && trial.presses[i - 1].at === key) gaps.push(trial.presses[i].t - trial.presses[i - 1].t);
  }
  const wrong = trial.presses.filter((e) => e.at !== key).length;
  return { gaps: steady(gaps.slice(WARM_UP)), wrong, presses: trial.presses.length };
}

/** Tasks B and C for one trial: intervals for each direction between the two keys. */
function alternation(trial) {
  const [a, b] = trial.positions;
  const there = [];
  const back = [];
  let broken = 0;
  trial.presses.forEach((e, i) => {
    if (i === 0) return;
    const from = trial.presses[i - 1];
    if (from.at === a && e.at === b) { if (i > WARM_UP) there.push(e.t - from.t); } else if (from.at === b && e.at === a) { if (i > WARM_UP) back.push(e.t - from.t); } else broken++;
  });
  return { there: steady(there), back: steady(back), broken, presses: trial.presses.length };
}

/** Tasks D and E: time and success for every requested key. */
function requested(trial, wanted) {
  const out = [];
  let since = null;
  let missed = null;
  for (const e of trial.presses) {
    const want = wanted(e);
    if (want === null) continue;
    if (want.hit) {
      if (since !== null) out.push({ target: want.key, previous: since.key, ms: e.t - since.t, missed });
      since = { t: e.t, key: want.key };
      missed = null;
    } else missed ??= e.at;
  }
  return out;
}

/** Everything measured in one or more sessions, before any model. Times are in ms. */
export function measure(sessions) {
  const trials = sessions.flatMap((s) => s.trials.filter((t) => t.ok));
  const fingers = FINGERS.map((name, f) => {
    const a = trials.filter((t) => t.task === 'A' && finger(t.positions[0] ?? 0) === f && t.positions[0] >= 0).map((t) => ({ ...taps(t), effort: t.effort }));
    const gaps = a.flatMap((x) => x.gaps);
    const half = (part) => median(a.flatMap((x) => (part === 0 ? x.gaps.slice(0, x.gaps.length >> 1) : x.gaps.slice(x.gaps.length >> 1))));
    const rated = a.map((x) => x.effort).filter((x) => x !== null);
    return {
      finger: name, taps: gaps.length, ms: median(gaps), spread: gaps.length ? spread(gaps) : NaN,
      slowdown: half(1) / half(0), wrong: a.reduce((s, x) => s + x.wrong, 0), effort: rated.length ? mean(rated) : NaN,
    };
  });
  const pairs = [];
  for (const task of ['B', 'C']) {
    const byKeys = new Map();
    for (const t of trials.filter((x) => x.task === task && x.positions.length === 2 && x.positions.every((p) => p >= 0))) {
      const id = t.positions.join('-');
      const r = alternation(t);
      const old = byKeys.get(id) ?? { task, a: t.positions[0], b: t.positions[1], there: [], back: [], broken: 0, presses: 0 };
      old.there.push(...r.there); old.back.push(...r.back); old.broken += r.broken; old.presses += r.presses;
      byKeys.set(id, old);
    }
    for (const p of byKeys.values()) pairs.push({ ...p, ab: median(p.there), ba: median(p.back) });
  }
  const random = trials.filter((t) => t.task === 'D').flatMap((t) => requested(t, (e) => (e.target < 0 ? null : { hit: e.at === e.target, key: e.target })));
  const text = trials.filter((t) => t.task === 'E').map((t) => {
    const hits = requested(t, (e) => (e.target_char === '' ? null : { hit: e.key === e.target_char, key: e.target }));
    const ms = t.presses.length > 1 ? t.presses.at(-1).t - t.presses[0].t : NaN;
    return { source: t.source, presses: hits.length, keysPerSecond: (1000 * hits.length) / ms, missed: hits.filter((h) => h.missed !== null).length, hits };
  });
  return { fingers, pairs, random, text };
}

/** Weight of each finger: its tap interval over the mean of the two index fingers. Index fingers are 1 on average. */
export function weights(measured) {
  const index = (measured.fingers[3].ms + measured.fingers[4].ms) / 2;
  return measured.fingers.map((f) => f.ms / index);
}

const travel = (p, q) => {
  // Row stagger of an ordinary keyboard, in key widths.
  const shift = [0, 0.25, 0.75];
  return Math.hypot(column(p) + shift[row(p)] - column(q) - shift[row(q)], row(p) - row(q));
};

/**
 * Time from every position to every other one (30 x 30, ms), from tasks A to D.
 * - same key: the finger's tap interval
 * - same finger, other key: tap interval plus the measured extra time per key width of travel
 * - same hand: the measured home-row pair, plus the measured extra for crossing rows, plus the reach of the key
 * - other hand: the measured left-right pairs, plus the reach of the key
 * The reach of a key is how much later it is hit than the home key of the same finger in task D.
 */
export function transitionTimes(measured) {
  const tap = measured.fingers.map((f) => f.ms);
  const between = new Map();
  for (const p of measured.pairs) { between.set(`${p.a}-${p.b}`, p.ab); between.set(`${p.b}-${p.a}`, p.ba); }
  const pair = (p, q) => between.get(`${p}-${q}`);
  const need = (value, what) => { if (!Number.isFinite(value)) throw new Error(`計測がない: ${what}`); return value; };

  // Extra time per key width when one finger moves, separately for each finger.
  const perWidth = tap.map((ms, f) => {
    const home = homeOf(f);
    const extra = [];
    for (const [key, t] of between) {
      const [p, q] = key.split('-').map(Number);
      if (finger(p) === f && finger(q) === f && (p === home || q === home)) extra.push((t - ms) / travel(p, q));
    }
    return Math.max(0, need(mean(extra), `課題Cの${FINGERS[f]}`));
  });

  const hits = Array.from({ length: N }, () => []);
  for (const r of measured.random) if (r.missed === null) hits[r.target].push(r.ms);
  const reach = hits.map((list, p) => {
    if (list.length === 0) return need(NaN, `課題Dの位置${p}`);
    return Math.max(0, median(steady(list)) - median(steady(hits[homeOf(finger(p))])));
  });

  // Extra time when neighbouring fingers press the top and the bottom row, per finger pair and direction.
  const crossing = (p, q) => {
    const rows = Math.abs(row(p) - row(q));
    if (rows === 0) return 0;
    const [f, g] = [finger(p), finger(q)];
    const extras = [];
    for (const [key, t] of between) {
      const [a, b] = key.split('-').map(Number);
      if (hand(a) !== hand(p) || hand(b) !== hand(p) || Math.abs(row(a) - row(b)) !== 2 || finger(a) === finger(b)) continue;
      const same = finger(a) === f && finger(b) === g && Math.sign(row(a) - row(b)) === Math.sign(row(p) - row(q));
      const extra = t - pair(homeOf(finger(a)), homeOf(finger(b)));
      if (same) return (Math.max(0, extra) * rows) / 2;
      extras.push(extra);
    }
    // Fingers that are not neighbours cross rows more freely: half of the hand's mean.
    return (Math.max(0, mean(extras)) * rows) / 4;
  };

  const times = new Float64Array(N * N);
  for (let p = 0; p < N; p++) {
    for (let q = 0; q < N; q++) {
      const [f, g] = [finger(p), finger(q)];
      let ms;
      if (p === q) ms = tap[f];
      else if (f === g) ms = tap[f] + perWidth[f] * travel(p, q);
      else if (hand(p) === hand(q)) {
        ms = need(pair(homeOf(f), homeOf(g)), `課題Bの${FINGERS[f]}-${FINGERS[g]}`) + crossing(p, q) + (isInner(q) ? reach[q] : 0);
      } else {
        const swap = (x) => { const h = homeOf(x); const o = homeOf(7 - x); return (pair(h, o) + pair(o, h)) / 2; };
        ms = need((swap(f) + swap(g)) / 2, `課題Bの${FINGERS[f]}-${FINGERS[g]}`) + reach[q] / 2;
      }
      times[p * N + q] = ms;
    }
  }
  return times;
}

/**
 * The transition times when the right hand rests one key further left (see HANDS.shifted). The last column was not
 * measured: it is reached sideways by the little finger, so it takes the little finger's time plus the extra that
 * the index fingers need for their own sideways columns.
 */
export function shiftedTimes(times, hands) {
  const side = [14, 15].map((p) => times[homeOf(7) * N + p] - times[homeOf(7) * N + homeOf(finger(p))]);
  const reach = Math.max(0, mean(side));
  const out = new Float64Array(N * N);
  for (let p = 0; p < N; p++) {
    for (let q = 0; q < N; q++) {
      const [a, b] = [hands.seen[p], hands.seen[q]];
      let ms = times[a * N + b];
      // Two keys of the little finger that look the same from its home key: one key width apart.
      if (p !== q && a === b) ms = times[homeOf(4) * N + 15] - times[homeOf(4) * N + homeOf(4)] + times[a * N + a];
      if (reachOut(q, hands) && p !== q) ms += reach;
      out[p * N + q] = ms;
    }
  }
  return out;
}
