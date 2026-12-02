// "Recording is paused": say when the recorder cannot record, in plain words, from what /v1/iptv/recordings already
// returns in `space` (canRecord, reason, usedGb, capGb, freeGb, minFreeGb). Pure; tested in test/recPause.test.ts.
import type { Space } from "../api/iptv";

export interface RecPause {
  /** One line for banners and rows: "Recording is paused: ..." */
  line: string;
  /** What to do about it, or null. */
  advice: string | null;
  /** The label a disabled Record button carries. */
  button: string;
  /** Optional: auto-recordings skipped for space (only when the server says so). */
  skipped: string | null;
}

const gb = (n: number) => `${Math.round(n)} GB`;

/** null when recording works (or nothing is known). Never shows the server's internal reason text. */
export function recPause(space: Space | null | undefined): RecPause | null {
  if (!space || space.canRecord !== false) return null;
  let line: string;
  let advice: string | null = "Free up space to record again.";
  if (space.capGb > 0 && space.usedGb >= space.capGb) {
    line = "Recording is paused: your recordings are at their size limit.";
    advice = "Delete some recordings to record again.";
  } else if (space.freeGb != null && space.minFreeGb != null && space.freeGb < space.minFreeGb) {
    line = `Recording is paused: the server is low on space. It has about ${gb(space.freeGb)} free and needs ${gb(space.minFreeGb)}.`;
  } else {
    line = "Recording is paused: the server can't check its free space right now.";
    advice = "It will start again by itself when it can.";
  }
  const n = space.skippedForSpace?.count ?? 0;
  const skipped = n > 0 ? `${n} auto-recording${n === 1 ? "" : "s"} skipped for space${space.skippedForSpace?.since ? " since " + new Date(space.skippedForSpace.since * 1000).toLocaleDateString("en-GB", { day: "numeric", month: "short" }) : ""}.` : null;
  return { line, advice, button: "Record (paused)", skipped };
}
