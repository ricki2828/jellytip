// A repeating poll that does not run while the tab is hidden and catches up the moment it is visible again (pure with an
// injected env; tested in web/test/visiblePoll.test.ts). Returns stop().

export interface VisibleEnv {
  hidden(): boolean;
  setInterval(fn: () => void, ms: number): unknown;
  clearInterval(t: unknown): void;
  /** Calls cb whenever the page becomes visible; returns an unsubscribe. */
  onVisible(cb: () => void): () => void;
}

export const browserEnv = (): VisibleEnv => ({
  hidden: () => typeof document !== "undefined" && document.hidden,
  setInterval: (fn, ms) => window.setInterval(fn, ms),
  clearInterval: (t) => window.clearInterval(t as number),
  onVisible: (cb) => {
    const on = () => {
      if (!document.hidden) cb();
    };
    document.addEventListener("visibilitychange", on);
    return () => document.removeEventListener("visibilitychange", on);
  },
});

export function startVisiblePoll(fn: () => void, ms: number, env: VisibleEnv = browserEnv()): () => void {
  let missed = false;
  const t = env.setInterval(() => {
    if (env.hidden()) {
      missed = true; // a tick went by unseen: one catch-up when it is looked at again
      return;
    }
    missed = false;
    fn();
  }, ms);
  const off = env.onVisible(() => {
    if (!missed) return;
    missed = false;
    fn();
  });
  return () => {
    env.clearInterval(t);
    off();
  };
}
