import test from 'node:test';
import assert from 'node:assert/strict';
import { normal, random } from '../src/decoder.mjs';
import { CODES, homeOf } from '../src/physical.mjs';
import { parseCsv, tapping, toSession } from '../src/typing.mjs';

/** A made-up typist who taps every home key twice with known speeds. */
const TAP = [210, 190, 165, 155, 150, 160, 185, 205];
function session() {
  const rnd = random(3);
  const events = [];
  const trials = [];
  let t = 1000;
  for (let id = 1; id <= 17; id++) {
    const f = (id - 1) % 8;
    const press = (code, key) => events.push({ trial_id: String(id), code, key, repeat: '0', target_code: '', type: 'down', t_ms: t.toFixed(1) });
    // The last trial was cut off by starting another task: far too slow, and without an end.
    for (let i = 0; i < 40; i++) { press(CODES[homeOf(f)], 'x'); t += id === 17 ? 900 : TAP[f] * (1 + 0.06 * normal(rnd)); if (i === 20) press('ShiftLeft', 'Shift'); }
    t += 2000;
    trials.push({ trial_id: String(id), task: 'A', keys: CODES[homeOf(f)], valid: '1', end_ms: id === 17 ? '' : String(t), effort: String((f % 5) + 1) });
  }
  return toSession(events, trials, {});
}

test('CSV with quotes, a byte order mark and Windows line ends', () => {
  assert.deepEqual(parseCsv('\uFEFFa,b\r\n1,"x, ""y"""\r\n,\r\n'), [{ a: '1', b: 'x, "y"' }, { a: '', b: '' }]);
});

test('finger speeds of a known typist are recovered, and unfinished trials are left out', () => {
  const fingers = tapping([session()]);
  fingers.forEach((f, i) => {
    assert.ok(Math.abs(f.ms / TAP[i] - 1) < 0.03, `${f.finger} ${f.ms}`);
    assert.equal(f.trials, 2);
    assert.equal(f.effort, (i % 5) + 1);
  });
  assert.ok(Math.abs(fingers[0].weight - TAP[0] / ((TAP[3] + TAP[4]) / 2)) < 0.05);
  assert.ok(Math.abs((fingers[3].weight + fingers[4].weight) / 2 - 1) < 1e-9);
});
