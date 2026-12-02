// IPTV ids: `<provider>:m:<id>` (film), `<provider>:s:<id>` (series), `<provider>:e:<id>` (episode). The companion's
// /v1/iptv/vod/<id> route and the /iptv/item page exist for films and series only; an episode id always answers 404 there, which
// must never be read as "this title is gone". Pure; tested in test/vodId.test.ts.
import { vodPath } from "./iptvVod.ts";

export type VodIdKind = "film" | "series" | "episode";
const RE = /^[A-Za-z0-9_-]{1,40}:([mse]):[A-Za-z0-9_.-]{1,64}$/;

export function vodIdKind(id: unknown): VodIdKind | null {
  const m = typeof id === "string" ? RE.exec(id) : null;
  return m ? (m[1] === "m" ? "film" : m[1] === "s" ? "series" : "episode") : null;
}

/** Only a film or series id has a vod detail to ask for. */
export const canLookUpVod = (id: unknown): boolean => {
  const k = vodIdKind(id);
  return k === "film" || k === "series";
};

/** What the Home hero's tile carries: its id, and (episodes) the IPTV series id when the Continue entry has one. */
export interface HeroIds {
  id: string;
  seriesId?: string | null;
}

/**
 * Where hero Details / a click goes: a film or series -> its page; an episode -> its series page when the tile has a valid series
 * id; otherwise null (no Details button, a click does nothing). Never the player route: nothing here opens a provider stream.
 */
export function heroDetailsPath(t: HeroIds): string | null {
  const k = vodIdKind(t.id);
  if (k === "film" || k === "series") return vodPath(t.id);
  if (k === "episode" && vodIdKind(t.seriesId) === "series") return vodPath(t.seriesId as string);
  return null;
}

/** Whose trailer the hero previews: its own for a film / series, the series' for an episode, null when there is none to ask. */
export function heroTrailerId(t: HeroIds): string | null {
  const k = vodIdKind(t.id);
  if (k === "film" || k === "series") return t.id;
  return k === "episode" && vodIdKind(t.seriesId) === "series" ? (t.seriesId as string) : null;
}
