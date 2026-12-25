// Runs swipe jobs on several threads. Every thread builds the lexicons once from the word lists it is given.

import { availableParallelism } from 'node:os';
import { Worker, isMainThread, parentPort, workerData } from 'node:worker_threads';
import { fileURLToPath } from 'node:url';
import { Trie, simulate } from './decoder.mjs';
import { annealSwipe } from './optimize.mjs';
import { Risk } from './risk.mjs';
import { Lexicon, geometry } from './swipe.mjs';

export class Pool {
  /**
   * [lexicons] is { name: [{ trace, weight }] } and [risks] { name: data from rivals() }, both for the search.
   * [tries] is { name: { trie, tokens } } for the recognition test: a trie from buildTrie, and the traces to recognise.
   * Only a third of the processors are used, so that the computer stays usable meanwhile.
   */
  constructor({ lexicons = {}, risks = {}, tries = {} }, threads = Math.max(1, Math.floor(availableParallelism() / 3))) {
    this.tries = tries;
    this.waiting = [];
    this.idle = [];
    this.workers = Array.from({ length: threads }, () => {
      const w = new Worker(fileURLToPath(import.meta.url), { workerData: { lexicons, risks, tries } });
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

  /** Recognition of every token of a trie on one layout, spread over the threads. */
  async simulate({ trie, rows, sigma, rounding, seed, aspect }) {
    const count = this.tries[trie].tokens.length;
    const parts = Math.min(this.workers.length * 2, Math.ceil(count / 50));
    const done = await Promise.all(Array.from({ length: parts }, (_, i) => this.run({
      kind: 'simulate', trie, rows, sigma, rounding, seed, aspect,
      from: Math.floor((count * i) / parts), to: Math.floor((count * (i + 1)) / parts),
    })));
    return { first: Uint8Array.from(done.flatMap((d) => [...d.first])), three: Uint8Array.from(done.flatMap((d) => [...d.three])) };
  }

  close() { return Promise.all(this.workers.map((w) => w.terminate())); }
}

if (!isMainThread && workerData?.lexicons) {
  const lexicons = Object.fromEntries(Object.entries(workerData.lexicons).map(([k, v]) => [k, new Lexicon(v)]));
  const tries = Object.fromEntries(Object.entries(workerData.tries).map(([k, v]) => [k, { trie: new Trie(v.trie), tokens: v.tokens }]));
  const risks = Object.fromEntries(Object.entries(workerData.risks).map(([k, v]) => [k, new Risk(v)]));
  const jobs = {
    simulate({ trie, rows, aspect, ...options }) {
      return simulate(tries[trie].trie, geometry(rows, aspect), tries[trie].tokens, options);
    },
    risk({ risk, rows, aspect }) { return risks[risk].measure(geometry(rows, aspect)); },
    anneal({ lexicon, risk, ...options }) { return annealSwipe({ lexicon: lexicons[lexicon], risk: risks[risk], ...options }); },
  };
  parentPort.on('message', ({ kind, ...task }) => {
    try { parentPort.postMessage({ result: jobs[kind](task) }); } catch (e) { parentPort.postMessage({ error: e.stack }); }
  });
}
