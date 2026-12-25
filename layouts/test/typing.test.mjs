import test from 'node:test';
import assert from 'node:assert/strict';
import { PAIRS_B, PAIRS_C, check } from '../check_typing_log.mjs';
import { normal, random } from '../src/decoder.mjs';
import { CODES, FINGERS, HANDS, N, finger, hand, homeOf, positionOf, row } from '../src/physical.mjs';
import { measure, median, parseCsv, shiftedTimes, toSession, transitionTimes, weights } from '../src/typing.mjs';

const near = (a, b, share, what = '') => assert.ok(Math.abs(a - b) <= share * Math.abs(b), `${what} ${a} is not within ${share * 100}% of ${b}`);

/** A made-up typist with known speeds, who does the whole test. */
const TAP = [210, 190, 165, 155, 150, 160, 185, 205];
function session({ errors = 0.03, seed = 3 } = {}) {
  const rnd = random(seed);
  const events = [];
  const trials = [];
  let t = 1000;
  let id = 0;
  const press = (p, extra = {}) => {
    const base = { trial_id: String(id), code: CODES[p], key: 'x', repeat: '0', target_code: '', target_char: '', ...extra };
    events.push({ ...base, type: 'down', t_ms: t.toFixed(1) });
    events.push({ ...base, type: 'up', t_ms: (t + 40).toFixed(1) });
  };
  const wait = (ms) => { t += Math.max(45, ms * (1 + 0.06 * normal(rnd))); };
  const trial = (task, positions, run, more = {}) => {
    id++;
    const start = t;
    run();
    trials.push({ trial_id: String(id), task, round: '1', fingers: '', keys: positions.map((p) => CODES[p]).join(' '), source: '', start_ms: String(start), end_ms: String(t), valid: '1', effort: '', ...more });
    t += 3000;
  };
  for (let r = 0; r < 2; r++) {
    for (let f = 0; f < 8; f++) trial('A', [homeOf(f)], () => { for (let i = 0; i < 44; i++) { press(homeOf(f)); wait(TAP[f]); } }, { effort: String(f % 5 + 1) });
  }
  const cross = (p, q) => (hand(p) !== hand(q) ? 80 : 95 + (Math.abs(row(p) - row(q)) === 2 ? 30 : 0));
  for (const [a, b] of PAIRS_B) trial('B', [a, b], () => { for (let i = 0; i < 60; i++) { press(i % 2 ? b : a); wait(cross(a, b)); } });
  for (const [a, b] of PAIRS_C) trial('C', [a, b], () => { for (let i = 0; i < 30; i++) { press(i % 2 ? b : a); wait(TAP[finger(a)] + 40); } });
  trial('D', [], () => {
    let last = -1;
    for (let i = 0; i < 600; i++) {
      const p = (i * 7) % N;
      const target = { target_code: CODES[p] };
      if (rnd() < errors) { press((p + 1) % N, target); wait(150); }
      press(p, target);
      last = p;
      wait(400 + (row((p + 7) % N) !== 1 ? 60 : 0));
    }
    assert.notEqual(last, -1);
  });
  return toSession(events, trials, {});
}

test('CSV with quotes, a byte order mark and Windows line ends', () => {
  assert.deepEqual(parseCsv('\uFEFFa,b\r\n1,"x, ""y"""\r\n,\r\n'), [{ a: '1', b: 'x, "y"' }, { a: '', b: '' }]);
});

test('finger speeds of a known typist are recovered', () => {
  const m = measure([session()]);
  m.fingers.forEach((f, i) => near(f.ms, TAP[i], 0.03, f.finger));
  const w = weights(m);
  near(w[0], TAP[0] / ((TAP[3] + TAP[4]) / 2), 0.04);
  near((w[3] + w[4]) / 2, 1, 1e-9);
});

test('a slip in task D is counted once and its time is not used', () => {
  const m = measure([session({ errors: 0.1 })]);
  const missed = m.random.filter((r) => r.missed !== null).length;
  assert.ok(missed > 40 && missed < 80, `${missed}`);
  near(median(m.random.filter((r) => r.missed === null).map((r) => r.ms)), 460, 0.05);
});

test('transition times follow the measurements', () => {
  const times = transitionTimes(measure([session()]));
  const time = (a, b) => times[positionOf.get(a) * N + positionOf.get(b)];
  near(time('KeyA', 'KeyA'), 210, 0.03);
  near(time('KeyA', 'KeyQ'), 250, 0.04);
  near(time('KeyA', 'KeyS'), 95, 0.05);
  near(time('KeyQ', 'KeyX'), 125, 0.08);
  near(time('KeyF', 'KeyJ'), 80, 0.05);
  near(time('KeyF', 'KeyU'), 110, 0.15);
  assert.ok(times.every((t) => t > 0));
});

test('with the right hand one key to the left, the key of H has the time of the key of J', () => {
  const times = transitionTimes(measure([session()]));
  const moved = shiftedTimes(times, HANDS.shifted);
  const at = (a, b) => positionOf.get(a) * N + positionOf.get(b);
  assert.equal(moved[at('KeyF', 'KeyH')], times[at('KeyF', 'KeyJ')]);
  assert.equal(moved[at('KeyH', 'KeyL')], times[at('KeyJ', 'Semicolon')]);
  assert.equal(moved[at('KeyA', 'KeyS')], times[at('KeyA', 'KeyS')]);
  // The outer column costs more than the little finger's home column, and is not the same key.
  assert.ok(moved[at('KeyF', 'Semicolon')] > moved[at('KeyF', 'KeyL')]);
  assert.ok(moved[at('KeyL', 'Semicolon')] > moved[at('KeyL', 'KeyL')]);
});

test('a complete log passes the check, and gaps are named', () => {
  const s = session();
  assert.deepEqual(check(s).problems, []);
  assert.deepEqual(check(s).notes, ['課題Eはまだ記録がない']);
  // The first version of the recorder left the keys of tasks B and C empty.
  const broken = { ...s, trials: s.trials.map((t) => (t.task === 'B' ? { ...t, positions: [] } : t)) };
  assert.ok(check(broken).problems.some((p) => p.startsWith('課題Bの keys が空')));
  const partly = { ...s, trials: s.trials.filter((t) => t.keys !== 'KeyA KeyS') };
  assert.deepEqual(check(partly).problems, ['課題Bで足りない条件: A と S']);
});
