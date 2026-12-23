// One place that schedules a recording (tested in test/recSchedule.test.ts, one test per transition below).
// The server has no duplicate check and every recording is a provider stream at start time, so two taps must never
// mean two POSTs. A recording is recognised by the id the POST returned (the server stores its own start).
//
//   state      meaning                              next tap                         leaves when
//   PENDING    POST in flight                       shares the same promise          POST ok -> UNSEEN; POST fails -> gone
//   UNSEEN     posted, id not yet in a list         held (cached answer)             id appears live -> SEEN; HOLD_MS passes -> gone
//                                                   (also: no id back / list unknown: time only)
//   SEEN       id was in a list                     one fresh look first, then held  a later list lacks it, or it is failed/cancelled -> gone
//   gone       entry removed                        POSTs again
//   Without a live row in the list, an entry also goes at (start or now) + 6 h. A list in flight from BEFORE the POST can lack the id: that is UNSEEN, not
//   "cancelled" (the id must have been seen once before a missing id drops the hold). A pause cached from an earlier look is
//   re-checked with the server first; if that look fails, the server decides (we POST anyway).
import type { Space } from "../api/iptv";
import { recPause } from "./recPause.ts";
import { answerText } from "./iptvPlay.ts";

export const HOLD_MS = 60_000;
// `start` is epoch SECONDS (addRecording sends it as such), the clock is ms
const CAP_MS = 6 * 3600_000;
const LIVE = ["scheduled", "recording", "done"];

/** Times and title to record when the guide has no programme at that start. */
export type OwnTimes = { stop: number; title: string } | null;
export interface SchedDeps {
  space(): Space | null;
  /** When the cached recordings/space were last updated (ms). */
  spaceAt(): number;
  refresh(): Promise<void>;
  post(channel: string, start: number, own?: OwnTimes): Promise<{ status: number; data?: { warning?: string | null; error?: string; code?: string; recording?: { id?: number | string } | null } | null }>;
  now(): number;
  /** Who is signed in (keys every entry). */
  person(): string;
  /** The current person's recordings as last read (null = unknown). `state` is the server's (failed rows are kept). */
  recs(): { id: number | string; state?: string }[] | null;
}
export type SchedResult = { ok: boolean; message: string };
interface Entry {
  p: Promise<SchedResult>;
  /** null = PENDING. */
  done: { rid: string | null; seen: boolean; until: number; cap: number } | null;
}

export function createScheduler(d: SchedDeps) {
  const flights = new Map<string, Entry>();
  /** True while a repeat tap must be held. Marks SEEN as a side effect. */
  const holds = (f: Entry): boolean => {
    const x = f.done;
    if (!x) return true;
    const list = d.recs();
    if (x.rid != null && list) {
      const r = list.find((q) => String(q.id) === x.rid);
      if (r) {
        if (r.state != null && !LIVE.includes(r.state)) return false; // failed or cancelled: record again
        x.seen = true;
        return true; // live in the list: held however long ahead it is (the cap never applies here)
      }
      if (x.seen) return false; // it was there and a later list lacks it (cancelled/deleted elsewhere)
    }
    if (d.now() > x.cap) return false;
    // Not seen yet (the list may predate the POST), no id back, or the list is unknown: time only. A duplicate POST would be a
    // second provider stream at start time; a held tap only means "already scheduled", which the person can see in the list.
    return d.now() < x.until;
  };
  async function run(channel: string, start: number, own?: OwnTimes): Promise<SchedResult & { rid?: string | null }> {
    if (recPause(d.space())) {
      const before = d.spaceAt();
      await d.refresh();
      // Still paused after a fresh look: refuse. The look failed (nothing updated): let the server decide.
      if (d.spaceAt() !== before) {
        const p = recPause(d.space());
        if (p) return { ok: false, message: p.line };
      }
    }
    const a = await d.post(channel, start, own);
    if (a.status === 200 || a.status === 201) {
      await d.refresh();
      const rid = a.data?.recording?.id;
      return { ok: true, message: [a.data?.warning, "Recording scheduled. It'll appear on Home."].filter(Boolean).join(" "), rid: rid == null ? null : String(rid) };
    }
    const before = d.spaceAt();
    await d.refresh(); // the refusal may be "no space": if the server now says paused, use the same wording
    const p = d.spaceAt() !== before ? recPause(d.space()) : null;
    return { ok: false, message: p ? p.line : answerText(a.status, a.data) };
  }
  function begin(key: string, channel: string, start: number, own?: OwnTimes): Promise<SchedResult> {
    const entry: Entry = { p: Promise.resolve({ ok: false, message: "" }), done: null };
    entry.p = run(channel, start, own).then(
      (r) => {
        if (r.ok) entry.done = { rid: r.rid ?? null, seen: !!r.rid && !!d.recs()?.some((q) => String(q.id) === r.rid && (q.state == null || LIVE.includes(q.state))), until: d.now() + HOLD_MS, cap: Math.max(start * 1000, d.now()) + CAP_MS };
        else flights.delete(key);
        return { ok: r.ok, message: r.message };
      },
      (e) => {
        flights.delete(key);
        throw e;
      },
    );
    flights.set(key, entry);
    return entry.p;
  }
  async function schedule(channel: string, start: number, own?: OwnTimes): Promise<SchedResult> {
    const key = `${d.person()}|${channel}@${start}`;
    for (const [k, e] of flights) if (e.done && !holds(e)) flights.delete(k); // prune gone entries
    const f = flights.get(key);
    if (!f) return begin(key, channel, start, own);
    if (f.done && f.done.rid != null) {
      // One bounded fresh look (it may have been cancelled on another device). If it fails the list is unchanged and the hold stays.
      try {
        await d.refresh();
      } catch {
        /* keep the hold */
      }
      if (d.person() !== key.split("|")[0]) return f.p; // signed in as someone else during the look: never post under the new person's token for the old key
      const now = flights.get(key);
      if (now !== f) return now ? now.p : begin(key, channel, start, own); // reset or another tap got there first
      if (!holds(f)) {
        flights.delete(key);
        return begin(key, channel, start, own);
      }
    }
    return f.p;
  }
  /** Forget every hold (sign-in change, a cancel or delete). A pending POST still resolves for the tap that started it. */
  const reset = () => flights.clear();
  return { schedule, reset };
}
