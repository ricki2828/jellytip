// Where a film comes from, in plain words, for the phone's film page (pure; tested in test/plainSource.test.ts). The technical
// words (1080p, Language not confirmed) stay in the More sheet, which lists every copy. Nothing is guessed: what is not known is left out.
import type { Item, MediaSource } from "../api/jellyfin.ts";
import { availabilityOf, type Way } from "./availability.ts";
import { languageName, toSearchLanguage } from "./remoteSubtitles.ts";

export type SourceKey = "library" | "iptv";

export interface SourceChoice {
  key: SourceKey;
  label: string;
  /** The copy that plays: the best one of its kind. */
  way: Way;
  /** How many copies of this kind there are (the others are in the More sheet). */
  copies: number;
}

export const SOURCE_LABEL: Record<SourceKey, string> = { library: "Own library", iptv: "Internet TV" };

/** The places this film plays from, best first. A copy saved on the phone is the library's: both open the same player. */
export function sourceChoices(ways: readonly Way[]): SourceChoice[] {
  const out: SourceChoice[] = [];
  for (const w of ways) {
    const key: SourceKey | null = w.kind === "library" || w.kind === "downloaded" ? "library" : w.kind === "iptv" ? "iptv" : null;
    if (!key) continue;
    const had = out.find((c) => c.key === key);
    if (!had) out.push({ key, label: SOURCE_LABEL[key], way: w, copies: 1 });
    else if (key === "iptv") had.copies++;
  }
  return out;
}

const PICTURE: Record<string, string> = { "4K": "Ultra sharp", "1080p": "Sharp HD", "720p": "HD", SD: "Standard picture" };

/** The picture in plain words; null = the copy does not say. */
export const pictureWords = (quality: readonly string[]): string | null => quality.map((q) => PICTURE[q]).find(Boolean) ?? null;

/** The picture of the file that plays: the first version, which is the one the player takes, not the best one there is. */
export function filePicture(item: Item): string | null {
  const srcs = item.MediaSources ?? [];
  const [way] = availabilityOf({ ...item, MediaSources: srcs.slice(0, 1) }, srcs.length === 1 ? {} : { tech: [] });
  return way ? pictureWords(way.quality) : null;
}

const known = (code: string | undefined): code is string => !!code && !["und", "mis", "mul", "zxx"].includes(code.toLowerCase());
const isEnglish = (code: string | undefined) => /^en(g|-|$)/i.test(code ?? "");
const word = (code: string) => (isEnglish(code) ? "English" : languageName(toSearchLanguage(code) ?? code));

/** The file's own sound and subtitles: "English audio and subtitles". Only text subtitles count: the player shows no others. */
export function soundWords(src: MediaSource | null | undefined): string | null {
  const streams = src?.MediaStreams ?? [];
  const audio = streams.filter((s) => s.Type === "Audio" && known(s.Language));
  const subs = streams.filter((s) => s.Type === "Subtitle" && s.IsTextSubtitleStream && known(s.Language));
  const lang = (l: typeof streams) => l.find((s) => isEnglish(s.Language)) ?? l[0];
  const a = lang(audio);
  const t = lang(subs);
  const aw = a && word(a.Language!);
  const tw = t && word(t.Language!);
  if (aw && tw) return aw === tw ? `${aw} audio and subtitles` : `${aw} audio, ${tw} subtitles`;
  return aw ? `${aw} audio` : tw ? `${tw} subtitles` : null;
}
