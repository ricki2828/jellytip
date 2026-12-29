// How long an episode is, in the words every episode row, tile and page uses, and every film's: "42m", "1h 5m". One rule, so an unknown length
// (missing, zero, a stub under half a minute) says nothing anywhere, never "0m". Pure; tested in test/epLength.test.ts.
const TICKS_PER_SECOND = 10_000_000;

/** Seconds -> "42m" / "1h 5m" / "2h"; null when the length is not known. */
export function lengthText(seconds: number | null | undefined): string | null {
  if (typeof seconds !== "number" || !isFinite(seconds)) return null;
  const m = Math.round(seconds / 60);
  return m > 0 ? hoursMinutes(m) : null;
}

/** Whole minutes -> "42m" / "1h 5m" / "2h": the one way a length or a time left is written. */
export const hoursMinutes = (m: number): string => (m < 60 ? `${m}m` : `${Math.floor(m / 60)}h${m % 60 ? ` ${m % 60}m` : ""}`);

/** A library episode's length; null for anything that is not an episode (films keep their own info line). */
export const episodeLength = (i: { Type?: string; RunTimeTicks?: number | null }): string | null =>
  i.Type === "Episode" ? lengthText((i.RunTimeTicks ?? 0) / TICKS_PER_SECOND) : null;

/** An IPTV episode's length: the provider's, else the one the player measured when it was watched. */
export const iptvEpisodeLength = (e: { runtime?: number | null; progress?: { duration?: number | null } | null }): string | null =>
  lengthText(e.runtime) ?? lengthText(e.progress?.duration);

/** Joins the parts that are there: withLength("S1 E2 · Pilot", "42m"). */
export const withLength = (text: string, length: string | null | undefined): string => [text, length].filter(Boolean).join(" · ");
