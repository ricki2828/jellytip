// Search on the companion (GET /v1/search). When to ask, what to keep and what a failure means: lib/searchRun.
import { companionCall as call } from "./companionCall";
import { parseSearch, type SearchEntry } from "../lib/search";
import { makeAsk } from "../lib/searchRun";
import { registerLogoStyles } from "../lib/logoStyle";
import { registerTechs } from "../lib/techBadges";

export const askSearch = makeAsk(call, (raw) => {
  const r = parseSearch(raw);
  if (r) {
    registerTechs(r.techs);
    registerLogoStyles(r.logoStyles);
  }
  return r;
});

export interface Suggestions {
  recent: string[];
  suggested: string[];
}

export async function suggestions(): Promise<Suggestions | null> {
  const a = await call("GET", "v1/search/suggest");
  if (a.status !== 200 || !a.data || typeof a.data !== "object") return null;
  const d = a.data as { recent?: unknown; suggested?: unknown };
  const strs = (v: unknown) => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string" && !!x.trim()).slice(0, 12) : []);
  return { recent: strs(d.recent), suggested: strs(d.suggested) };
}

/** A result was opened: remember the query (fire and forget). */
export const recordRecent = (q: string) => void (q.trim().length >= 2 && call("POST", "v1/search/recent", { q: q.trim() }));
/** The companion has no DELETE: `{clear: true}` empties the list. */
export const clearRecent = () => call("POST", "v1/search/recent", { clear: true });

/** A ranked result was opened (fire and forget; never blocks navigation). `pos` is 1-based, the top hit being 1. */
export function recordClick(q: string, e: SearchEntry, pos: number) {
  const id = e.kind === "person" ? e.personId : e.kind === "collection" ? e.hubId ?? e.tmdbCollectionId : e.source === "library" ? e.id : e.source === "iptv" ? e.iptvId : e.tmdbId;
  if (!q.trim() || id == null || pos < 1) return;
  void call("POST", "v1/search/click", { q: q.trim(), kind: e.kind, id, pos, source: e.source, ...(e.tmdbId != null ? { tmdbId: e.tmdbId } : {}) }).catch(() => undefined);
}
