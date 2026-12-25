// A tap on a title that isn't here, wherever it is shown, opens its details page; Get it is there (Ricki 25-Dec, card R6).
import { uid } from "../api/jellyfin";
import { missingMemory, missingPath, pickEntry, type MissingPick } from "./missingTitle";
import { go } from "./router";
import type { SearchEntry } from "./search";

/** Only for titles the caller was offered: its list decides who may open one, and the server is asked again on the page. */
export function openMissing(e: SearchEntry | null): void {
  const to = e && missingPath(e);
  if (!to) return;
  missingMemory.open(uid(), e);
  go(to);
}
export const openPick = (p: MissingPick) => openMissing(pickEntry(p));
/** Asked for on its page a moment ago (the list may not know yet). */
export const askedFor = (e: Pick<SearchEntry, "kind" | "tmdbId">) => missingMemory.asked(uid(), e);
