// Stage 4: calm "thinking" status for the Ask concierge: a rotating verb + a dotted scan band (CSS, transform only, no blur).
import { useEffect, useState } from "react";

export const THINKING_VERBS = ["Reading", "Searching", "Matching", "Narrowing", "Ranking"] as const;
export const VERB_MS = 1600;

/** Verb for tick n (wraps; negative / NaN safe). */
export function verbAt(n: number): string {
  const i = Number.isFinite(n) ? Math.abs(Math.trunc(n)) : 0;
  return THINKING_VERBS[i % THINKING_VERBS.length];
}

/** Rotating verb while `active`; static first verb under reduced motion. */
export function useThinkingVerb(active: boolean): string {
  const [n, setN] = useState(0);
  useEffect(() => {
    if (!active) return;
    setN(0);
    if (typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const t = window.setInterval(() => setN((v) => v + 1), VERB_MS);
    return () => window.clearInterval(t);
  }, [active]);
  return verbAt(n);
}
