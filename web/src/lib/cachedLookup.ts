// Per-key lookup cache for the companion API (pure of browser globals: the environment is injected; tested in
// test/cachedLookup.test.ts). One request in flight per key, shared by every caller.
export interface Job {
  priority: number;
  cancelled: boolean;
}
export interface RequestOptions {
  /** Details / hero lookups jump ahead of the tile rankings queued for a screen full of cards. */
  priority?: "high";
  /** Abort when the caller goes away (an unmounted card); the request is dropped once no caller still wants it. */
  signal?: AbortSignal;
}
export interface CacheEnv<C> {
  generation(): number;
  /** Register a function to run when the signed-in person changes. */
  onReset(fn: () => void): void;
  /** Let the queue move after a job was dropped. */
  pump(): void;
  cancelled: C;
  priorityHigh: number;
  now(): number;
}

interface Entry<T> {
  job: Job;
  refs: number;
  pinned: boolean;
  promise: Promise<T | null>;
}

const FAILURE_TTL_MS = 60_000;

export function makeCached<C>(env: CacheEnv<C>) {
  return function cached<T>(fetcher: (key: string, job: Job) => Promise<T | null | C>) {
    const values = new Map<string, T>();
    const failedAt = new Map<string, number>();
    const inFlight = new Map<string, Entry<T>>();
    env.onReset(() => {
      values.clear();
      failedAt.clear();
      inFlight.forEach((e) => (e.job.cancelled = true));
      inFlight.clear();
    });
    return {
      clear: () => {
        values.clear();
        failedAt.clear();
      },
      peek: (key: string): T | undefined => values.get(key),
      forget: (key: string) => void failedAt.delete(key),
      get(key: string, opts: RequestOptions = {}): Promise<T | null> {
        if (values.has(key)) return Promise.resolve(values.get(key)!);
        const f = failedAt.get(key);
        if (f && env.now() - f < FAILURE_TTL_MS) return Promise.resolve(null);
        if (opts.signal?.aborted) return Promise.resolve(null);
        let e = inFlight.get(key);
        if (!e) {
          const job: Job = { priority: 0, cancelled: false };
          const gen = env.generation();
          const entry: Entry<T> = { job, refs: 0, pinned: false, promise: Promise.resolve(null) };
          entry.promise = fetcher(key, job).then((v) => {
            if (inFlight.get(key) === entry) inFlight.delete(key);
            if (v === env.cancelled || gen !== env.generation()) return null; // dropped, or answered for a previous session
            if (v == null) failedAt.set(key, env.now());
            else values.set(key, v as T);
            return v as T | null;
          });
          inFlight.set(key, entry);
          e = entry;
        }
        const entry = e;
        if (opts.priority === "high") entry.job.priority = env.priorityHigh;
        if (opts.signal) {
          entry.refs++;
          opts.signal.addEventListener(
            "abort",
            () => {
              if (--entry.refs > 0 || entry.pinned) return;
              entry.job.cancelled = true;
              if (inFlight.get(key) === entry) inFlight.delete(key);
              env.pump();
            },
            { once: true },
          );
        } else entry.pinned = true; // a caller without a signal always wants the answer
        return entry.promise;
      },
    };
  };
}
