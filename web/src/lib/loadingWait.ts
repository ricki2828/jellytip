// How long one wait has lasted, across the copies of a loading page that take over from each other. Pure (tested).

/** A copy that comes this soon after the last one left belongs to the same wait. */
const SAME_WAIT_MS = 100;

export function loadingWait() {
  let shown = 0;
  let start = -Infinity;
  let left = -Infinity;
  return {
    /** Milliseconds this wait has lasted already: 0 for a new one. */
    elapsed(now: number): number {
      if (shown === 0 && now - left > SAME_WAIT_MS) start = now;
      return Math.max(0, Math.round(now - start));
    },
    enter(): void {
      shown++;
    },
    leave(now: number): void {
      shown--;
      left = now;
    },
  };
}
