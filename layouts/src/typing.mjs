// Reads one typing session (events.csv, trials.csv, session.json; see SPEC_FOR_MUSE.md) and measures
// what the fingers can do: tap speed, moves with one finger, two-finger speed, and reach of every key.

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { FINGERS, finger, positionOf } from './physical.mjs';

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

/** Intervals at the start of a trial are left out: the finger is still finding its rhythm. */
const WARM_UP = 3;
/** A gap longer than this many medians is a pause, not a slow press. */
const PAUSE = 3;
const steady = (list) => { const m = median(list); return list.filter((x) => x <= PAUSE * m); };

/** Intervals between presses of the one key of a trial of task A. */
function taps(trial) {
  const key = trial.positions[0];
  const gaps = [];
  for (let i = 1; i < trial.presses.length; i++) {
    if (trial.presses[i].at === key && trial.presses[i - 1].at === key) gaps.push(trial.presses[i].t - trial.presses[i - 1].t);
  }
  return steady(gaps.slice(WARM_UP));
}

/**
 * Task A, tapping one key as fast as possible: for every finger the median interval (ms), the rated effort (1-5), and
 * the weight, which is the interval relative to the mean of the two index fingers.
 */
export function tapping(sessions) {
  const trials = sessions.flatMap((s) => s.trials.filter((t) => t.ok && t.task === 'A' && t.positions[0] >= 0));
  const fingers = FINGERS.map((name, f) => {
    const own = trials.filter((t) => finger(t.positions[0]) === f).map((t) => ({ gaps: taps(t), effort: t.effort })).filter((t) => t.gaps.length);
    const rated = own.map((t) => t.effort).filter((e) => e !== null);
    return { finger: name, ms: median(own.flatMap((t) => t.gaps)), trials: own.length, effort: rated.length ? mean(rated) : NaN };
  });
  const index = (fingers[3].ms + fingers[4].ms) / 2;
  return fingers.map((f) => ({ ...f, weight: f.ms / index }));
}
