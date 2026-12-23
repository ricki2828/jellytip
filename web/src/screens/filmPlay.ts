// Play for an IPTV film from a screen that does not know its saved place (lib/filmPlace has the rule).
import { uid } from "../api/jellyfin";
import { vodItem } from "../api/iptv";
import { episodePath, filmPath } from "../lib/filmPlace";
import { vodPath } from "../lib/iptvVod";
import { go } from "../lib/router";
import { flashNote } from "../components/TasteButtons";

/** True while the same person is still on the page they pressed Play on: a late answer must not pull them into a film. */
export function stillHere(): () => boolean {
  const from = location.hash;
  const who = uid();
  return () => location.hash === from && uid() === who;
}

/** The page opened instead of the player: say why. */
export const PLACE_NOTE = "Couldn't check where you stopped, so it didn't start.";

// The newest press wins: an older one still waiting for its answer does nothing
let press = 0;
const playAt = async (page: string, find: () => Promise<string>): Promise<void> => {
  const mine = ++press;
  const here = stillHere();
  const path = await find();
  if (mine !== press || !here()) return;
  go(path);
  if (path === page) flashNote(PLACE_NOTE);
};
export const playIptvFilm = (copyId: string, title: string): void => void playAt(vodPath(copyId), () => filmPath(copyId, title, vodItem));
export const playIptvEpisode = (seriesId: string, episodeId: string, title: string): void => void playAt(vodPath(seriesId), () => episodePath(seriesId, episodeId, title, vodItem));
