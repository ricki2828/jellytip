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
  /** The last HTTP status seen for a request path (undefined: no answer at all: offline, timeout). */
  statusOf(path: string): number | undefined;
}

interface Entry<T> {
  job: Job;
  refs: number;
  pinned: boolean;
  promise: Promise<T | null>;
}

/** A remembered real 404 is asked again after this long (a deploy can answer 404 for a moment). */
export const NOT_FOUND_TTL_MS = 5 * 60_000;
/** After a failure a key is not asked again for 2 s, doubling to 30 s; success, forget() and a person switch clear it. */
export const BACKOFF_MIN_MS = 2_000;
export const BACKOFF_MAX_MS = 30_000;
export const backoffFor = (failures: number): number => Math.min(BACKOFF_MAX_MS, BACKOFF_MIN_MS * 2 ** Math.max(0, Math.min(failures, 10) - 1));

export function makeCached<C>(env: CacheEnv<C>) {
  /**
   * `pathOf` maps a key to its request path, so a null answer can be told apart: a real 404 ("the server has no such thing")
   * is remembered for 5 minutes. Any other failure (offline, timeout, 5xx, 429) is never filed as "missing": the key just
   * waits out a short per-key back-off (2 s doubling to 30 s) during which callers get null WITHOUT a request, so a down or
   * rate-limiting server is not hit by every focus or visit. An explicit Try again (forget / clear), a success, or a person
   * switch ends the wait. Concurrent callers still share one request per key.
   */
  return function cached<T>(fetcher: (key: string, job: Job) => Promise<T | null | C>, pathOf?: (key: string) => string) {
    const values = new Map<string, T>();
    const notFound = new Map<string, number>(); // key -> when the 404 was seen
    const fails = new Map<string, { n: number; until: number }>();
    const inFlight = new Map<string, Entry<T>>();
    env.onReset(() => {
      values.clear();
      notFound.clear();
      fails.clear();
      inFlight.forEach((e) => (e.job.cancelled = true));
      inFlight.clear();
    });
    return {
      clear: () => {
        values.clear();
        notFound.clear();
        fails.clear();
      },
      peek: (key: string): T | undefined => values.get(key),
      /** An explicit Try again: forget a remembered 404 and any back-off for one key so the next get asks the server. */
      forget: (key: string) => {
        notFound.delete(key);
        fails.delete(key);
      },
      get(key: string, opts: RequestOptions = {}): Promise<T | null> {
        if (values.has(key)) return Promise.resolve(values.get(key)!);
        const nf = notFound.get(key);
        if (nf != null) {
          if (env.now() - nf < NOT_FOUND_TTL_MS) return Promise.resolve(null);
          notFound.delete(key);
        }
        if (opts.signal?.aborted) return Promise.resolve(null);
        let e = inFlight.get(key);
        if (!e) {
          const b = fails.get(key);
          if (b && env.now() < b.until) return Promise.resolve(null); // waiting out a failure: no request
          const job: Job = { priority: 0, cancelled: false };
          const gen = env.generation();
          const entry: Entry<T> = { job, refs: 0, pinned: false, promise: Promise.resolve(null) };
          entry.promise = fetcher(key, job).then((v) => {
            if (inFlight.get(key) === entry) inFlight.delete(key);
            if (v === env.cancelled || gen !== env.generation()) return null; // dropped, or answered for a previous session
            if (v == null) {
              if (pathOf && env.statusOf(pathOf(key)) === 404) {
                notFound.set(key, env.now()); // a real not-found
                fails.delete(key);
              } else {
                const n = (fails.get(key)?.n ?? 0) + 1;
                fails.set(key, { n, until: env.now() + backoffFor(n) }); // never "missing", just a short wait
              }
            } else {
              values.set(key, v as T);
              fails.delete(key);
            }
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
