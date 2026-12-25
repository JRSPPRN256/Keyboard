// Runs swipe jobs on several threads. Every thread builds the lexicons once from the word lists it is given.

import { availableParallelism } from 'node:os';
import { Worker, isMainThread, parentPort, workerData } from 'node:worker_threads';
import { fileURLToPath } from 'node:url';
import { Trie, drawWords, simulate } from './decoder.mjs';
import { annealSwipe } from './optimize.mjs';
import { Lexicon, geometry } from './swipe.mjs';

export class Pool {
  /** [lexicons] is { name: [{ trace, weight }] }. Two threads are left for the person at the computer. */
  constructor(lexicons, threads = Math.max(1, availableParallelism() - 2)) {
    this.waiting = [];
    this.idle = [];
    this.workers = Array.from({ length: threads }, () => {
      const w = new Worker(fileURLToPath(import.meta.url), { workerData: { lexicons } });
      w.on('message', ({ result, error }) => {
        const { resolve, reject } = w.job;
        w.job = null;
        this.idle.push(w);
        if (error) reject(new Error(error)); else resolve(result);
        this.next();
      });
      w.on('error', (e) => w.job?.reject(e));
      this.idle.push(w);
      return w;
    });
  }

  next() {
    while (this.idle.length && this.waiting.length) {
      const w = this.idle.pop();
      w.job = this.waiting.shift();
      w.postMessage(w.job.task);
    }
  }

  run(task) {
    return new Promise((resolve, reject) => { this.waiting.push({ task, resolve, reject }); this.next(); });
  }

  /** Recognition of [count] noisy traces on one layout, spread over the threads. */
  async simulate({ lexicon, rows, count, sigma, rounding = 0, seed = 1, aspect, weights }) {
    const parts = Math.min(this.workers.length, Math.ceil(count / 100));
    const done = await Promise.all(Array.from({ length: parts }, (_, i) => this.run({
      kind: 'simulate', lexicon, rows, count, sigma, rounding, seed, aspect, weights,
      from: Math.floor((count * i) / parts), to: Math.floor((count * (i + 1)) / parts),
    })));
    return { first: Uint8Array.from(done.flatMap((d) => [...d.first])), three: Uint8Array.from(done.flatMap((d) => [...d.three])) };
  }

  close() { return Promise.all(this.workers.map((w) => w.terminate())); }
}

if (!isMainThread && workerData?.lexicons) {
  const lexicons = Object.fromEntries(Object.entries(workerData.lexicons).map(([k, v]) => [k, new Lexicon(v)]));
  const tries = new Map();
  const jobs = {
    simulate({ lexicon, rows, count, from, to, weights, aspect, ...options }) {
      const id = lexicon + JSON.stringify(weights ?? null);
      if (!tries.has(id)) tries.set(id, new Trie(lexicons[lexicon], weights));
      return simulate(tries.get(id), geometry(rows, aspect), drawWords(lexicons[lexicon], count), { ...options, from, to });
    },
    anneal({ lexicon, ...options }) { return annealSwipe({ lexicon: lexicons[lexicon], ...options }); },
  };
  parentPort.on('message', ({ kind, ...task }) => {
    try { parentPort.postMessage({ result: jobs[kind](task) }); } catch (e) { parentPort.postMessage({ error: e.stack }); }
  });
}
