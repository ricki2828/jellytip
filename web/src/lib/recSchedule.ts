// One place that schedules a recording (tested in test/recSchedule.test.ts). The server has no duplicate check and every
// recording is a provider stream at start time, so two taps must never mean two POSTs: calls with the same channel + start
// share one promise while it is pending; after a success a repeat tap is held only while that recording is still in the
// current person's refreshed list (so cancel/delete then Record again posts, and another person never inherits a hold). A pause cached from an earlier look is re-checked
// with the server first; if that look fails, the server decides (we POST anyway).
import type { Space } from "../api/iptv";
import { recPause } from "./recPause.ts";
import { answerText } from "./iptvPlay.ts";

export const HOLD_MS = 60_000;

export interface SchedDeps {
  space(): Space | null;
  /** When the cached recordings/space were last updated (ms). */
  spaceAt(): number;
  refresh(): Promise<void>;
  post(channel: string, start: number): Promise<{ status: number; data?: { warning?: string | null; error?: string; code?: string; recording?: { id?: number | string } | null } | null }>;
  now(): number;
  /** Who is signed in (keys every entry). */
  person(): string;
  /** The current person's recordings as last read (null = unknown). */
  recs(): { id: number | string }[] | null;
}
export type SchedResult = { ok: boolean; message: string };
type Done = SchedResult & { rid?: string | null; fresh?: boolean };
interface Entry {
  p: Promise<SchedResult>;
  /** null while the POST is pending. */
  done: { rid: string | null; fresh: boolean; until: number } | null;
}

export function createScheduler(d: SchedDeps) {
  const flights = new Map<string, Entry>();
  // The server stores its own start (kick-off minus pre-roll, start minus padding, or "now" for a programme already on air),
  // so a recording is recognised by the id the POST returned, never by its start time.
  const held = (f: Entry): boolean => {
    const x = f.done;
    if (!x) return true;
    const list = d.recs();
    if (x.rid != null && x.fresh && list) return list.some((r) => String(r.id) === x.rid); // the list was read after it landed: it must still be there
    // Unknown (no id back, or the list could not be loaded): hold for the short window only. A duplicate POST would be a
    // second provider stream at start time; a held tap only means "already scheduled", which the person can see in the list.
    return d.now() < x.until;
  };
  async function run(channel: string, start: number): Promise<Done> {
    if (recPause(d.space())) {
      const before = d.spaceAt();
      await d.refresh();
      // Still paused after a fresh look: refuse. The look failed (nothing updated): let the server decide.
      if (d.spaceAt() !== before) {
        const p = recPause(d.space());
        if (p) return { ok: false, message: p.line };
      }
    }
    const a = await d.post(channel, start);
    if (a.status === 200 || a.status === 201) {
      const before = d.spaceAt();
      await d.refresh(); // the list must show it before a repeat tap is judged
      const rid = a.data?.recording?.id;
      return { ok: true, message: [a.data?.warning, "Recording scheduled. It'll appear on Home."].filter(Boolean).join(" "), rid: rid == null ? null : String(rid), fresh: d.spaceAt() !== before };
    }
    const before = d.spaceAt();
    await d.refresh(); // the refusal may be "no space": if the server now says paused, use the same wording
    const p = d.spaceAt() !== before ? recPause(d.space()) : null;
    return { ok: false, message: p ? p.line : answerText(a.status, a.data) };
  }
  function schedule(channel: string, start: number): Promise<SchedResult> {
    const key = `${d.person()}|${channel}@${start}`;
    const f = flights.get(key);
    if (f) {
      if (held(f)) return f.p;
      flights.delete(key);
    }
    for (const [k, e] of flights) if (e.done && e.done.rid == null && d.now() >= e.done.until) flights.delete(k); // prune expired unknown holds
    const entry: Entry = { p: Promise.resolve({ ok: false, message: "" }), done: null };
    entry.p = run(channel, start).then(
      (r) => {
        if (r.ok) entry.done = { rid: r.rid ?? null, fresh: !!r.fresh, until: d.now() + HOLD_MS };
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
  /** Forget every hold (sign-in change, a cancel or delete). A pending POST still resolves for the tap that started it. */
  const reset = () => flights.clear();
  return { schedule, reset };
}
