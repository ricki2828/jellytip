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
  /** The last HTTP status seen for a request path (undefined: no answer at all: offline, timeout). */
  statusOf(path: string): number | undefined;
}

interface Entry<T> {
  job: Job;
  refs: number;
  pinned: boolean;
  promise: Promise<T | null>;
}

export function makeCached<C>(env: CacheEnv<C>) {
  /**
   * `pathOf` maps a key to its request path, so a null answer can be told apart: a real 404 ("the server has no such thing")
   * is remembered for the session, ANY other failure (offline, timeout, 5xx, 429) is not stored at all, so the next caller
   * (or an explicit Try again) asks the server again. Retry pacing belongs to the callers' backoff (lib/retry) and to the
   * request queue; never to remembering a failure. Concurrent callers still share one request per key.
   */
  return function cached<T>(fetcher: (key: string, job: Job) => Promise<T | null | C>, pathOf?: (key: string) => string) {
    const values = new Map<string, T>();
    const notFound = new Set<string>();
    const inFlight = new Map<string, Entry<T>>();
    env.onReset(() => {
      values.clear();
      notFound.clear();
      inFlight.forEach((e) => (e.job.cancelled = true));
      inFlight.clear();
    });
    return {
      clear: () => {
        values.clear();
        notFound.clear();
      },
      peek: (key: string): T | undefined => values.get(key),
      /** Forget a remembered 404 for one key so the next get asks the server again. */
      forget: (key: string) => void notFound.delete(key),
      get(key: string, opts: RequestOptions = {}): Promise<T | null> {
        if (values.has(key)) return Promise.resolve(values.get(key)!);
        if (notFound.has(key)) return Promise.resolve(null);
        if (opts.signal?.aborted) return Promise.resolve(null);
        let e = inFlight.get(key);
        if (!e) {
          const job: Job = { priority: 0, cancelled: false };
          const gen = env.generation();
          const entry: Entry<T> = { job, refs: 0, pinned: false, promise: Promise.resolve(null) };
          entry.promise = fetcher(key, job).then((v) => {
            if (inFlight.get(key) === entry) inFlight.delete(key);
            if (v === env.cancelled || gen !== env.generation()) return null; // dropped, or answered for a previous session
            if (v == null) {
              if (pathOf && env.statusOf(pathOf(key)) === 404) notFound.add(key); // a real not-found; nothing else is remembered
            } else values.set(key, v as T);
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
