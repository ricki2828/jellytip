// Play for an IPTV film from a screen that does not know its saved place (lib/filmPlace has the rule).
import { uid } from "../api/jellyfin";
import { vodItem } from "../api/iptv";
import { filmPath } from "../lib/filmPlace";
import { oneAtATime } from "../lib/journeysV1";
import { go } from "../lib/router";

const gate = oneAtATime();

/** True while the same person is still on the page they pressed Play on: a late answer must not pull them into a film. */
export function stillHere(): () => boolean {
  const from = location.hash;
  const who = uid();
  return () => location.hash === from && uid() === who;
}

export function playIptvFilm(copyId: string, title: string): void {
  gate.run(async () => {
    const here = stillHere();
    const path = await filmPath(copyId, title, vodItem);
    if (here()) go(path);
  });
}
