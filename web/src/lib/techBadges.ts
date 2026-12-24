// Premium-format badges (pure parts tested in web/test/techBadges.test.ts). Contract "Tech badges" in
// ~/ai/plans/jellytip-10x.md: values 4K, DV, HDR10+, HDR, ATMOS, DTSX, TRUEHD, DTSHDMA, from `tech` on
// /v1/items/{id}/backdrops and `techs` maps (item id → values) on the rows / specials / carousels payloads (same
// placement as logoStyles). Missing = nothing drawn. Tiles show at most two: best video, best audio.
// Film and show pages (23-Dec, "drop the technical ones"): picture size, 3D, HDR kinds, IMAX and Atmos only; never codecs or
// other sound formats. 3D and IMAX are said on those pages only, never on tiles. The TV's twin is JellytipPageLabels.kt.
import type { Item } from "../api/jellyfin.ts";

const VIDEO = ["DV", "HDR10+", "HDR"] as const;
const AUDIO = ["ATMOS", "DTSX", "TRUEHD", "DTSHDMA"] as const;
const KNOWN = new Set<string>(["4K", "3D", ...VIDEO, "IMAX", ...AUDIO]);

const LABEL: Record<string, string> = { DTSX: "DTS:X", TRUEHD: "TrueHD", DTSHDMA: "DTS-HD MA" };
const label = (v: string) => LABEL[v] ?? v;

/** Known values only, upper-cased, deduplicated; anything else (junk, a newer server's value) drops out. */
export function parseTech(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const out: string[] = [];
  for (const x of raw) {
    const v = typeof x === "string" ? x.toUpperCase() : "";
    if (KNOWN.has(v) && !out.includes(v)) out.push(v);
  }
  return out;
}

/** Tile badges: best video (with 4K folded in: "4K DV", "4K HDR") then best object audio (Atmos / DTS:X); ≤ 2. */
export function tileBadges(tech: readonly string[]): string[] {
  const s = new Set(tech);
  const out: string[] = [];
  const v = VIDEO.find((t) => s.has(t));
  if (v) out.push(s.has("4K") ? `4K ${v}` : v);
  else if (s.has("4K")) out.push("4K");
  const a = (["ATMOS", "DTSX"] as const).find((t) => s.has(t));
  if (a) out.push(label(a));
  return out;
}

const LONG: Record<string, string> = { DV: "Dolby Vision", ATMOS: "Dolby Atmos" };

/** Film and show pages: the picture formats, then Atmos, in the contract's order (room for the long names). */
export function detailBadges(tech: readonly string[]): string[] {
  const s = new Set(tech);
  return ["4K", "3D", ...VIDEO, "IMAX", "ATMOS"].filter((t) => s.has(t)).map((t) => LONG[t] ?? label(t));
}

/** The sound formats a page leaves out (DTS:X, TrueHD, DTS-HD MA): only for telling two otherwise equal copies apart. */
export function technicalBadges(tech: readonly string[]): string[] {
  const s = new Set(tech);
  return AUDIO.filter((t) => t !== "ATMOS" && s.has(t)).map(label);
}

/** A library file's own labels, e.g. ["4K", "HDR"], from the first media source: picture size and range, no codecs or sound. */
export function fileBadges(item: Pick<Item, "MediaSources">): string[] {
  const v = item.MediaSources?.[0]?.MediaStreams?.find((x) => x.Type === "Video");
  const out: string[] = [];
  if (v?.Width) out.push(v.Width >= 3200 ? "4K" : v.Width >= 1800 ? "1080p" : v.Width >= 1200 ? "720p" : "SD");
  if (v?.VideoRangeType && v.VideoRangeType !== "SDR") out.push(v.VideoRangeType.startsWith("DOVI") ? "Dolby Vision" : "HDR");
  return out;
}

/** True when the list says anything about the picture (then the file's own 4K / HDR / DV guesses are redundant). */
export const hasVideoTech = (tech: readonly string[]) => tech.some((t) => t === "4K" || (VIDEO as readonly string[]).includes(t));

// ---------- what the server has said, per item ----------

const techs = new Map<string, string[]>();
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => techs.clear());

/** Remember a `techs` map (item id → values) or one id + `tech` list from any payload; junk is ignored. */
export function registerTechs(map: unknown) {
  if (!map || typeof map !== "object" || Array.isArray(map)) return;
  for (const [id, v] of Object.entries(map as Record<string, unknown>)) {
    const t = parseTech(v);
    if (t.length) techs.set(id, t);
    else if (Array.isArray(v)) techs.delete(id);
  }
}

/** Known formats for an item ([] = none or not said). */
export const techOf = (id: string | null | undefined): string[] => (id ? techs.get(id) ?? [] : []);
