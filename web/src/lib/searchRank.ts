// Ranking for Search (pure; tested in web/test/searchRank.test.ts).
import type { SearchEntry, SearchResult } from "./search.ts";
import { sourceLabel, type Avail } from "./availability.ts";

export type { Avail };

export const availability = (e: Pick<SearchEntry, "source">): Avail => sourceLabel(e.source);

/** Lower-case, accents and punctuation out, leading article out: "The Office (US)" ~ "office us". */
export function norm(s: string): string {
  return s
    .normalize("NFKD")
    .replace(/[̀-ͯ]/g, "")
    .toLowerCase()
    .replace(/&/g, " and ")
    .replace(/[^a-z0-9]+/g, " ")
    .replace(/^(?:the|a|an) /, "")
    .trim();
}

/** 0 = exact title, 1 = title starts with the query, 2 = anything else. */
export function matchTier(title: string, text: string): 0 | 1 | 2 {
  const t = norm(title);
  const q = norm(text);
  if (!q) return 2;
  if (t === q) return 0;
  return t.startsWith(q) ? 1 : 2;
}

const SOURCE_ORDER = { library: 0, iptv: 1, discover: 2 } as const;

/** Best tier of a title against any of the texts (the raw query and the intent-stripped text). */
const bestTier = (title: string, texts: string[]) => Math.min(...texts.map((t) => matchTier(title, t))) as 0 | 1 | 2;

/**
 * Exact title matches first, then prefix matches, then the server's order. Inside a tier: entries whose year is in the asked range,
 * then library before IPTV before not-available.
 */
export function rankEntries(list: SearchEntry[], texts: string | string[], years: { from: number; to: number } | null = null): SearchEntry[] {
  const ts = (Array.isArray(texts) ? texts : [texts]).filter(Boolean);
  const yearMiss = (e: SearchEntry) => (years && !(e.year != null && e.year >= years.from && e.year <= years.to) ? 1 : 0);
  return list
    .map((e, i) => ({ e, i, tier: ts.length ? bestTier(e.title, ts) : 2 }))
    .sort((a, b) => a.tier - b.tier || yearMiss(a.e) - yearMiss(b.e) || SOURCE_ORDER[a.e.source] - SOURCE_ORDER[b.e.source] || b.e.score - a.e.score || a.i - b.i)
    .map((x) => x.e);
}

/** Honest label for an IPTV item when the query asked for a language: the catalogue carries no language, so say it is unconfirmed. */
export function iptvLanguageNote(e: Pick<SearchEntry, "source">, r: Pick<SearchResult, "filters">): string | null {
  return e.source === "iptv" && (r.filters.language || r.filters.country) ? "Language not confirmed" : null;
}
