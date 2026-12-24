// A person's page: what is available, and separately what is not (pure; tested in web/test/personMissing.test.ts).
// The server decides both the list and who may use Get it (GET /v1/people/{id}/credits): a kids profile gets neither key.
import { parseEntry, type SearchEntry } from "./search.ts";

export interface MissingTitles {
  items: SearchEntry[];
  /** All of them; the list holds only the best known. */
  total: number;
  /** This person may use Get it. Only the server says so: it is not the same as being an admin. */
  canGet: boolean;
}

/** Null = say nothing: still looking ("not available" would be a guess), an older server, or a profile that isn't told. */
export function parseMissing(raw: unknown): MissingTitles | null {
  const r = raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
  const m = r.missing && typeof r.missing === "object" ? (r.missing as Record<string, unknown>) : null;
  if (!m || r.pending === true || !Array.isArray(m.items)) return null;
  const seen = new Set<string>();
  const items: SearchEntry[] = [];
  for (const x of m.items) {
    const e = x && typeof x === "object" ? parseEntry({ ...(x as object), source: "discover" }) : null;
    if (!e || e.tmdbId == null || (e.kind !== "film" && e.kind !== "series")) continue;
    const key = `missing:${e.kind}:${e.tmdbId}`;
    if (seen.has(key)) continue;
    seen.add(key);
    items.push({ ...e, key });
  }
  if (!items.length) return null;
  const total = typeof m.total === "number" && Number.isFinite(m.total) ? Math.floor(m.total) : 0;
  return { items, total: Math.max(total, items.length), canGet: r.canGet === true };
}

/** The line beside "Not available". */
export const missingCount = (m: MissingTitles): string => (m.total > m.items.length ? `The ${m.items.length} best known of ${m.total}` : m.total === 1 ? "1 title" : `${m.total} titles`);
