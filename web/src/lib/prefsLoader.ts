// A once-per-session load with retry (pure; tested in web/test/prefsLoader.test.ts). Many screens and tiles call load()
// at once and from render: one request is in flight at a time, a resolved answer is never refetched, a transient failure
// is not cached and is retried by exactly one timer (or one wait for the tab to be visible again), and reset() (sign-in
// / sign-out) drops everything so an old user's answer can never land on the next one.

export interface LoaderEnv {
  now(): number;
  setTimer(fn: () => void, ms: number): unknown;
  clearTimer(t: unknown): void;
  hidden(): boolean;
  /** Calls cb once the page is visible again; returns an unsubscribe. */
  onVisible(cb: () => void): () => void;
}

export interface LoaderOpts {
  ask(): Promise<{ status: number; data: unknown }>;
  classify(status: number): "ok" | "missing" | "retry";
  onOk(data: unknown): void;
  onMissing(): void;
  /** Not an answer (503, unreachable...): nothing is remembered. */
  onRetry(): void;
  signedIn(): boolean;
  backoff(failures: number): number;
  env: LoaderEnv;
}

export function createLoader(o: LoaderOpts) {
  const env = o.env;
  let gen = 0;
  let loading: Promise<void> | null = null;
  let failures = 0;
  let blockedUntil = 0;
  let timer: unknown;
  let hasTimer = false;
  let unsub: (() => void) | null = null;

  const clearWait = () => {
    if (hasTimer) env.clearTimer(timer);
    hasTimer = false;
    unsub?.();
    unsub = null;
  };

  function run(): Promise<void> {
    const g = gen;
    const p: Promise<void> = o.ask().then((a) => {
      if (g !== gen) return; // the person changed while this was in flight
      const c = o.classify(a.status);
      if (c === "ok" || c === "missing") {
        failures = 0;
        blockedUntil = 0;
        if (c === "ok") o.onOk(a.data);
        else o.onMissing();
        return;
      }
      loading = null; // never cached
      o.onRetry();
      if (o.signedIn()) scheduleRetry(g); // signed out: the next sign-in asks again
    });
    loading = p;
    return p;
  }

  function scheduleRetry(g: number) {
    if (hasTimer || unsub) return; // exactly one retry pending
    failures++;
    const wait = o.backoff(failures);
    blockedUntil = env.now() + wait;
    const fire = () => {
      hasTimer = false;
      if (g !== gen) return;
      if (env.hidden()) {
        unsub = env.onVisible(() => {
          unsub = null;
          if (g === gen) fire();
        });
        return;
      }
      blockedUntil = 0;
      void load();
    };
    timer = env.setTimer(fire, wait);
    hasTimer = true;
  }

  function load(): Promise<void> {
    if (loading) return loading;
    if (env.now() < blockedUntil) return Promise.resolve(); // backing off: the timer asks next
    return run();
  }

  return {
    load,
    /** Ask again now (after a 409): a fresh request even if one resolved. */
    reload(): Promise<void> {
      if (hasTimer || unsub) clearWait();
      loading = null;
      blockedUntil = 0;
      return run();
    },
    reset() {
      gen++;
      failures = 0;
      blockedUntil = 0;
      clearWait();
      loading = null;
    },
    failures: () => failures,
  };
}
