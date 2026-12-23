// Where an IPTV film starts. The player saves its position over the copy's saved place as it plays, so a film started at 0:00
// because nobody asked loses the place. Only the server's own answer counts: with none, the film's page opens instead.
import { resumeAt } from "./iptvSeries.ts";
import { targetPath } from "./iptvPlay.ts";
import { vodPath, type VodProgress } from "./iptvVod.ts";

/** Longest wait for the saved place (the phone's own request gives up only after 15 s). */
export const PLACE_WAIT_MS = 4_000;

export type AskPlace = (copyId: string) => Promise<{ status: number; data: { progress?: VodProgress | null; seasons?: readonly { episodes: readonly { id: string; progress?: VodProgress | null }[] }[] | null } | null }>;

/** The saved place in seconds of a film copy, or of [episodeId] of a series copy; 0 = none worth resuming, null = it could not be read. */
export async function savedPlace(copyId: string, ask: AskPlace, waitMs = PLACE_WAIT_MS, episodeId?: string): Promise<number | null> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<null>((done) => (timer = setTimeout(() => done(null), waitMs)));
  try {
    const a = await Promise.race([ask(copyId).catch(() => null), late]);
    if (a?.status !== 200 || !a.data) return null;
    if (!episodeId) return resumeAt(a.data.progress);
    const ep = a.data.seasons?.flatMap((s) => s.episodes).find((e) => e.id === episodeId);
    return ep ? resumeAt(ep.progress) : null;
  } finally {
    clearTimeout(timer);
  }
}

/** The player's link, from [at] seconds. */
export const filmPlayPath = (copyId: string, title: string, at: number): string => `${targetPath({ vod: copyId })}&t=${encodeURIComponent(title)}${at > 0 ? `&resume=${at}` : ""}`;

/** Where Play goes: the player at the saved place, or the film's page when the place can't be read. */
export async function filmPath(copyId: string, title: string, ask: AskPlace, waitMs = PLACE_WAIT_MS): Promise<string> {
  const at = await savedPlace(copyId, ask, waitMs);
  return at == null ? vodPath(copyId) : filmPlayPath(copyId, title, at);
}

/** The same for one episode of a series: the player at its saved place, or the series' page. */
export async function episodePath(seriesId: string, episodeId: string, title: string, ask: AskPlace, waitMs = PLACE_WAIT_MS): Promise<string> {
  const at = await savedPlace(seriesId, ask, waitMs, episodeId);
  return at == null ? vodPath(seriesId) : `${targetPath({ series: seriesId, episode: episodeId })}&t=${encodeURIComponent(title)}${at > 0 ? `&resume=${at}` : ""}`;
}
