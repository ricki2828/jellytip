// Where a person was on each of My Channels: the TV's ChannelPlaces.kt and ChannelGuide.kt. A channel play never writes the person's
// own place in a title, so this is a second, separate place: one per person and channel, the last title watched there, on this device
// only. Pure apart from localStorage; tested in test/channelPlaces.test.ts.
import { isIptvEpisodeId, itemLabel, type ChanItem, type Slot, type Target, targetFor } from "./channels.ts";
import { hoursMinutes } from "./epLength.ts";

/** A short look at the channel does not lose the older place. */
export const MIN_WATCH_S = 60;
/** This near the end the title is done and its place goes (never more than a twentieth of it). */
export const END_S = 5 * 60;

export interface ChannelPlace {
  pos: number;
  /** The length the player measured, seconds; 0 = not known. */
  run: number;
  /** The title as its player knew it: a channel can play what is not in its own sample any more. */
  item: ChanItem;
}

export interface PlaceStore {
  getItem(k: string): string | null;
  setItem(k: string, v: string): void;
  removeItem(k: string): void;
}
const store = (): PlaceStore | null => {
  try {
    return typeof localStorage === "undefined" ? null : localStorage;
  } catch {
    return null;
  }
};
const key = (user: string, channel: string) => `jellytip.chPlace.${user}.${channel}`;

export function readPlace(user: string, channel: string, s: PlaceStore | null = store()): ChannelPlace | null {
  try {
    const p = JSON.parse(s?.getItem(key(user, channel)) ?? "null") as ChannelPlace | null;
    const ok = p && Number.isFinite(p.pos) && p.pos > 0 && Number.isFinite(p.run) && typeof p.item?.Id === "string" && !!p.item.Id && typeof p.item.Name === "string";
    return ok ? p : null;
  } catch {
    return null;
  }
}

/** What a player reports to while a channel plays one title: one keeper per title opened. [ended]: played out, also when its length is not known. */
export function placeKeeper(user: string, channel: string, title: () => ChanItem | null, now: () => number = Date.now, s: PlaceStore | null = store()): (pos: number, run: number, ended?: boolean) => void {
  const since = now();
  return (pos, run, ended = false) => {
    const item = title();
    if (!s || !item || !Number.isFinite(pos)) return;
    const len = Number.isFinite(run) && run > 0 ? run : 0;
    try {
      if (ended || (len > 0 && pos >= len - Math.min(END_S, len / 20))) {
        if (readPlace(user, channel, s)?.item.Id === item.Id) s.removeItem(key(user, channel));
        return;
      }
      if (now() - since < MIN_WATCH_S * 1000 || pos < MIN_WATCH_S) return;
      s.setItem(key(user, channel), JSON.stringify({ pos: Math.floor(pos), run: Math.floor(len), item } satisfies ChannelPlace));
    } catch {
      // a full or private store: the channel simply has no saved place
    }
  };
}

/** A library title as a channel keeps it. */
export const chanItemOf = ({ Id, Name, Type, SeriesName, SeriesId, ParentIndexNumber, IndexNumber, ProductionYear, RunTimeTicks }: ChanItem): ChanItem => ({ Id, Name, Type, SeriesName, SeriesId, ParentIndexNumber, IndexNumber, ProductionYear, RunTimeTicks });

/** The title an internet TV player is showing, as a channel keeps it (the player knows its name only as one line). */
export const iptvPlaceItem = (id: string, title: string, seriesId?: string): ChanItem => ({ Id: id, Name: title, ...(isIptvEpisodeId(id) && seriesId ? { SeriesId: seriesId } : {}) });

export interface SavedPlace {
  item: ChanItem;
  pos: number;
  run: number;
}

/** The place in the channel's own title, else in the title as its player knew it. */
export function savedPlace(place: ChannelPlace | null, pool: readonly ChanItem[]): SavedPlace | null {
  if (!place) return null;
  const item = pool.find((i) => i.Id === place.item.Id) ?? place.item;
  const run = place.run || (item.RunTimeTicks ?? 0) / 10_000_000;
  return run > 0 && place.pos >= run ? null : { item, pos: place.pos, run };
}

/** Resume: the saved title at its place, then what the channel has next that is not that title. */
export const resumeTarget = (p: SavedPlace, slots: readonly Slot[]): Target => targetFor(p.item, p.pos, slots.map((s) => s.item).find((i) => i.Id !== p.item.Id));

const length = (s: number) => hoursMinutes(Math.max(1, Math.floor(Math.max(0, s) / 60)));

/** A show's name alone would read as the episode that is on now. */
const savedName = (i: ChanItem): string => itemLabel(i).title + (i.SeriesName && i.ParentIndexNumber != null && i.IndexNumber != null ? ` S${i.ParentIndexNumber} E${i.IndexNumber}` : "");

/** "22m in · 1h 26m left", with the title in front when the channel is showing something else now. */
export const savedLine = (p: SavedPlace, onNow: string | null): string =>
  [p.item.Id === onNow ? null : savedName(p.item), `${length(p.pos)} in`, p.run > 0 ? `${length(p.run - p.pos)} left` : null].filter(Boolean).join(" · ");

/** "Next 3 films · until 2:18 am". */
export function comingUp(next: readonly Slot[], episodes: boolean, clock: (ms: number) => string): string {
  const what = episodes ? "episode" : "film";
  const last = next[next.length - 1];
  return last ? `${next.length === 1 ? `Next ${what}` : `Next ${next.length} ${what}s`} · until ${clock(last.endMs)}` : "";
}
