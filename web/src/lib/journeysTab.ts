// Whether Movies shows the Journeys tab, and when to ask the server again (pure; tested in web/test/journeysTab.test.ts).
// A list that has journeys keeps the tab. "None", "not there" and a failure are asked again when a Movies page opens, at most once
// every ASK_EVERY_MS: journeys are built overnight, and a server that was briefly away must not hide the tab for the whole visit.
import { isHomeEmpty, type JvHome } from "./journeysV1.ts";

export const ASK_EVERY_MS = 3 * 60_000;

/** The remembered answer for the person who is signed in (api/journeysV1 peekHome): value null = the server said "not there". */
export interface Remembered {
  at: number;
  value: JvHome | null;
}

export interface JourneysTabDeps {
  peek: () => Remembered | null;
  fetch: () => Promise<{ kind: string }>;
  /** The person signed in: what failed for one is not carried to the next. */
  user: () => string;
  now?: () => number;
}

export function createJourneysTab({ peek, fetch, user, now = Date.now }: JourneysTabDeps) {
  let mine = { user: "", askedAt: -Infinity, failed: false };
  const listeners = new Set<() => void>();
  const state = () => {
    if (mine.user !== user()) mine = { user: user(), askedAt: -Infinity, failed: false };
    return mine;
  };
  const has = () => {
    const h = peek()?.value;
    return !!h && !isHomeEmpty(h);
  };
  return {
    /** The last answer decides, and stays until the next one is in. With no answer at all, a failure shows the tab: its page has Retry. */
    shown: (): boolean => has() || (!peek() && state().failed),
    /** A Movies page opened. */
    async opened(): Promise<void> {
      const s = state();
      if (has() || now() - Math.max(s.askedAt, peek()?.at ?? -Infinity) < ASK_EVERY_MS) return;
      s.askedAt = now(); // before the answer: a second visit meanwhile does not ask twice
      const r = await fetch();
      s.failed = r.kind === "failed";
      for (const l of [...listeners]) l();
    },
    onChange(cb: () => void): () => void {
      listeners.add(cb);
      return () => void listeners.delete(cb);
    },
  };
}
