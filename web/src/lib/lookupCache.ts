// Per-user TTL cache with a short negative cache (pure; tested in web/test/lookupCache.test.ts).
export const HIT_TTL_MS = 10 * 60_000;
export const MISS_TTL_MS = 2 * 60_000;

/**
 * What an answer's status means for a "is it on IPTV" lookup: "ok" (use the body), "missing" (404 only: it really is not there), or
 * "unknown" (5xx, unreachable, signed out, anything else). An unknown answer must be thrown by the loader, never returned as null.
 */
export function lookupVerdict(status: number): "ok" | "missing" | "unknown" {
  if (status >= 200 && status < 300) return "ok";
  return status === 404 ? "missing" : "unknown";
}

/** A loader that throws is "unknown": the caller gets null for now, but nothing is remembered, so the next ask goes out again. */
export function createLookupCache<T>(now: () => number = Date.now) {
  const m = new Map<
    string,
    { at: number; p: Promise<T | null>; hit: boolean }
  >();
  return {
    /** `user` is part of the key, so one person's result is never served to another. */
    get(
      user: string,
      key: string,
      load: () => Promise<T | null>,
    ): Promise<T | null> {
      const k = `${user}|${key}`;
      const e = m.get(k);
      if (e && now() - e.at < (e.hit ? HIT_TTL_MS : MISS_TTL_MS)) return e.p;
      const ent: { at: number; p: Promise<T | null>; hit: boolean } = { at: now(), p: Promise.resolve(null), hit: false };
      const p: Promise<T | null> = load().catch(() => {
        if (m.get(k) === ent) m.delete(k); // a failure is not a miss: not remembered
        return null;
      });
      ent.p = p;
      m.set(k, ent);
      void p.then((v) => {
        ent.hit = v != null;
        ent.at = now();
      });
      return p;
    },
    clear: () => m.clear(),
  };
}
