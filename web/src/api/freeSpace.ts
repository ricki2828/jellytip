import { companionCall } from "./companionCall";
import { deleteFromServer } from "./libdelete";
import { createLastRun, parseSpace, runSequential, type DeleteResult, type RunState, type SpaceReply } from "../lib/freeSpace";

/** Admin only: 403 = denied, 401 = signed out, 202 = the first scan is still running. `refresh` asks for a new scan (rate-limited by the server). */
export async function fetchSpace(refresh = false, signal?: AbortSignal): Promise<SpaceReply> {
  const r = await companionCall("GET", `v1/admin/space${refresh ? "?refresh=1" : ""}`, undefined, { signal, timeoutMs: 20_000 });
  return parseSpace(r.status, r.data);
}

/** The existing per-title delete (never a bulk one). */
export async function deleteTitle(itemId: string): Promise<DeleteResult> {
  return deleteFromServer(itemId);
}

// ---- the delete run lives here, not in the page: one run at a time for the whole app, and it stops (after the delete in
// flight) when the page goes away or the tab is hidden, so leaving the screen never leaves deletes running unseen. ----
let running = false;
let stopRequested = false;
const lastRun = createLastRun(); // a person switch clears it; a late finish cannot write it
window.addEventListener("jellytip-session", () => {
  requestStop();
  lastRun.onSession();
});

export const runningNow = () => running;
export const requestStop = () => {
  if (running) stopRequested = true;
};
/** What the last run did (once): the page shows it when it is opened again. */
export const takeLastRun = () => lastRun.take();

export async function runDeletes(items: { key: string; itemId: string }[], onState: (r: RunState) => void): Promise<RunState | null> {
  if (running) return null;
  running = true;
  stopRequested = false;
  const mine = lastRun.begin();
  const ids = new Map(items.map((i) => [i.key, i.itemId]));
  try {
    const end = await runSequential(items.map((i) => i.key), (k) => deleteTitle(ids.get(k)!), onState, () => stopRequested || document.hidden);
    lastRun.finish(mine, { deleted: end.order.filter((k) => end.rows[k].state === "deleted").length, halted: !!end.halted });
    return end;
  } finally {
    running = false;
    stopRequested = false;
  }
}
