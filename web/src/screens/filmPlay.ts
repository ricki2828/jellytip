// Play for an IPTV film from a screen that does not know its saved place (lib/filmPlace has the rule).
import { uid } from "../api/jellyfin";
import { vodItem } from "../api/iptv";
import { episodePath, filmPath } from "../lib/filmPlace";
import { oneAtATime } from "../lib/journeysV1";
import { go } from "../lib/router";

const gate = oneAtATime();

/** True while the same person is still on the page they pressed Play on: a late answer must not pull them into a film. */
export function stillHere(): () => boolean {
  const from = location.hash;
  const who = uid();
  return () => location.hash === from && uid() === who;
}

const playAt = (find: () => Promise<string>): void => {
  gate.run(async () => {
    const here = stillHere();
    const path = await find();
    if (here()) go(path);
  });
};
export const playIptvFilm = (copyId: string, title: string): void => playAt(() => filmPath(copyId, title, vodItem));
export const playIptvEpisode = (seriesId: string, episodeId: string, title: string): void => playAt(() => episodePath(seriesId, episodeId, title, vodItem));
