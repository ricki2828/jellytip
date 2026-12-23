// When Search asks and what it keeps (pure; tested in web/test/searchRun.test.ts). One route only, /v1/search: while typing, then the
// same words with submit=1 once typing has rested (wider lookups). Answers for older words are dropped; answers for the same words
// are merged without moving anything (lib/searchPage). A failure keeps what is on screen.
import { isEmptyPage, mergePage, type Page } from "./searchPage.ts";
import { TYPEAHEAD_DEBOUNCE_MS } from "./searchFix.ts";
import type { SearchResult } from "./search.ts";

/** Typing has rested: the wider lookup goes out. */
export const REST_MS = 600;
/** A search that takes longer than this has failed (never a hang). */
export const SEARCH_TIMEOUT_MS = 10_000;
/** `pending`: how long to wait before asking once more for just that part. */
export const LATE_MS = { discover: 300, iptv: 1000, live: 1500 } as const;
type Late = keyof typeof LATE_MS;
const LATE_TYPES: Record<Late, string> = { discover: "discover", iptv: "iptv", live: "live,channels" };
/** `pending: wider` on a submit answer: the same submit call once more after this. */
export const WIDER_MS = 1500;
const MIN_LETTERS = 2;
export const ALL_TYPES = "films,shows,people,collections,lists,iptv,discover,live,channels";

// ---------- one request ----------

export interface AskOptions {
  submit?: boolean;
  types?: string;
}
/** missing = this server has no /v1/search; failed = anything else that is not an answer. */
export type Asked = { kind: "ok"; r: SearchResult } | { kind: "missing" } | { kind: "failed" };
export type Ask = (q: string, o: AskOptions, signal: AbortSignal) => Promise<Asked>;
export type Call = (method: "GET", path: string, body: undefined, o: { signal: AbortSignal; timeoutMs: number }) => Promise<{ status: number; data: unknown }>;

export const searchPath = (q: string, o: AskOptions = {}): string => `v1/search?q=${encodeURIComponent(q)}&limit=8&types=${o.types ?? ALL_TYPES}${o.submit ? "&submit=1" : ""}`;

/** A server without the route (404) isn't asked again for a while: every keystroke would pay for the miss. */
const MISSING_MS = 5 * 60_000;

export function makeAsk(call: Call, parse: (raw: unknown) => SearchResult | null, timeoutMs = SEARCH_TIMEOUT_MS): Ask {
  let missingUntil = 0;
  return async (q, o, signal) => {
    if (Date.now() < missingUntil) return { kind: "missing" };
    const ctl = new AbortController();
    const stop = () => ctl.abort();
    signal.addEventListener("abort", stop);
    let timer: ReturnType<typeof setTimeout> | undefined;
    // a setTimeout, not AbortSignal.timeout: older WebViews lack it. Native calls can't be aborted, so the race ends those too
    const late = new Promise<{ status: number; data: unknown }>((ok) => {
      timer = setTimeout(() => {
        ctl.abort();
        ok({ status: 0, data: null });
      }, timeoutMs);
    });
    try {
      const a = await Promise.race([call("GET", searchPath(q, o), undefined, { signal: ctl.signal, timeoutMs }).catch(() => ({ status: 0, data: null })), late]);
      if (a.status === 404) {
        missingUntil = Date.now() + MISSING_MS;
        return { kind: "missing" };
      }
      const r = a.status === 200 ? parse(a.data) : null;
      return r ? { kind: "ok", r } : { kind: "failed" };
    } finally {
      clearTimeout(timer);
      signal.removeEventListener("abort", stop);
    }
  };
}

// ---------- the run ----------

export interface RunState {
  /** The words in the box, tidied. */
  words: string;
  /** The words the page on screen answers (older ones while a new search is out, or after it failed). */
  shown: string;
  page: Page | null;
  /** Something is still being asked for these words (the wider lookup included). */
  busy: boolean;
  /** Nothing could be found out about these words. */
  failed: boolean;
  /** The full search failed, but the quick one did find something: that stands, and more may be missing. */
  partial: boolean;
}
export const emptyRun = (): RunState => ({ words: "", shown: "", page: null, busy: false, failed: false, partial: false });

export interface RunDeps {
  ask: Ask;
  /** An answer as the page (lib/searchPage toPage, with the person's rights). */
  toPage: (r: SearchResult, words: string) => Page;
  /** A server without /v1/search: Jellyfin's own search. */
  fallback: (words: string) => Promise<Page>;
  onChange: (s: RunState) => void;
}

export const tidy = (t: string): string => t.replace(/\s+/g, " ").trim();

export class SearchRun {
  state: RunState;
  private deps: RunDeps;
  private ctl: AbortController | null = null;
  private timers = new Set<ReturnType<typeof setTimeout>>();

  constructor(deps: RunDeps, from: RunState = emptyRun()) {
    this.deps = deps;
    this.state = from;
  }

  /** The words in the box changed. The same words again (a space at the end) ask nothing. */
  setWords(text: string): void {
    const words = tidy(text);
    if (words === this.state.words) {
      if (this.state.busy && !this.ctl) this.start(words, 0); // Back to a search that was still out when the page was left
      return;
    }
    this.stop();
    if (words.length < MIN_LETTERS) return this.set({ ...emptyRun(), words });
    this.set({ words, busy: true, failed: false, partial: false });
    this.start(words, TYPEAHEAD_DEBOUNCE_MS);
  }

  /** "Try again": the full search at once. */
  retry(): void {
    if (this.state.words.length < MIN_LETTERS) return;
    this.stop();
    this.set({ busy: true });
    this.start(this.state.words, null);
  }

  /** Nothing more is asked or shown (leaving the page). */
  stop(): void {
    this.ctl?.abort();
    this.ctl = null;
    for (const t of this.timers) clearTimeout(t);
    this.timers.clear();
  }

  private set(p: Partial<RunState>): void {
    this.state = { ...this.state, ...p };
    this.deps.onChange(this.state);
  }

  private after(ms: number, run: () => void): void {
    const t = setTimeout(() => {
      this.timers.delete(t);
      run();
    }, ms);
    this.timers.add(t);
  }

  /** `typedMs`: when the quick search goes (null: only the full one, now). */
  private start(words: string, typedMs: number | null): void {
    const ctl = (this.ctl = new AbortController());
    const live = () => !ctl.signal.aborted;
    let out = typedMs == null ? 1 : 2; // requests still to be answered
    let full: "out" | "ok" | "failed" = "out";
    let quickLost = typedMs == null; // the server names a slow IPTV part once per words: that answer may be the one that was lost
    const pending = new Set<string>();
    const asked = new Set<Late>();

    let old: Promise<void> | null = null; // one Jellyfin search per words, whichever request finds the route missing
    const jellyfin = () =>
      (old ??= this.deps.fallback(words).then(
        (page) => void (live() && (this.show(words, page), this.set({ busy: false, failed: false, partial: false }))),
        () => void (live() && this.set({ busy: false, failed: true, partial: false })),
      ));
    const again = (what: AskOptions, ms: number) => {
      out++;
      void this.late(words, what, ms, ctl.signal).then(settle);
    };
    /** Each part an answer named is asked for once more: after the full search, which often brings it itself. */
    const followUp = () => {
      if (full === "out") return;
      if (quickLost && full === "ok") pending.add("iptv");
      for (const x of Object.keys(LATE_MS) as Late[])
        if (pending.has(x) && !asked.has(x)) {
          asked.add(x);
          again({ types: LATE_TYPES[x] }, LATE_MS[x]);
        }
    };
    /** One request is done. With the last one it is known whether anything is missing. */
    const settle = () => {
      if (!live() || --out > 0) return;
      const { page, shown } = this.state;
      const some = shown === words && !!page && !isEmptyPage(page);
      this.set({ busy: false, failed: full === "failed" && !some, partial: full === "failed" && some });
    };
    const take = (r: SearchResult) => {
      for (const p of r.pending) pending.add(p);
      this.show(words, this.deps.toPage(r, words));
    };
    const ask = async (submit: boolean) => {
      const a = await this.deps.ask(words, submit ? { submit } : {}, ctl.signal);
      if (!live()) return;
      if (a.kind === "missing") return void jellyfin();
      if (submit) full = a.kind;
      else if (a.kind === "failed") quickLost = true;
      if (a.kind === "ok") {
        take(a.r);
        if (submit) {
          this.set({ failed: false, partial: false });
          if (a.r.pending.includes("wider")) again({ submit: true }, WIDER_MS);
        }
      }
      followUp();
      settle();
    };
    if (typedMs == null) return void ask(true);
    this.after(typedMs, () => void ask(false));
    this.after(typedMs + REST_MS - TYPEAHEAD_DEBOUNCE_MS, () => void ask(true));
  }

  /** The server is still at work on this: asked for once more. A failure here changes nothing. */
  private late(words: string, what: AskOptions, ms: number, signal: AbortSignal): Promise<void> {
    return new Promise((done) => {
      signal.addEventListener("abort", () => done());
      this.after(ms, () => {
        void this.deps.ask(words, what, signal).then((a) => {
          if (!signal.aborted && a.kind === "ok") this.show(words, this.deps.toPage(a.r, words));
          done();
        });
      });
    });
  }

  private show(words: string, next: Page): void {
    const { page, shown } = this.state;
    this.set({ page: page && shown === words ? mergePage(page, next) : next, shown: words });
  }
}

/** Nothing was found and nothing more is coming. */
export const nothingFound = (s: RunState): boolean => !s.busy && !s.failed && s.shown === s.words && !!s.page && isEmptyPage(s.page);
