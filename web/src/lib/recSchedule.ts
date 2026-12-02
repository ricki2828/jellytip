// One place that schedules a recording (tested in test/recSchedule.test.ts). The server has no duplicate check and every
// recording is a provider stream at start time, so two taps must never mean two POSTs: calls with the same channel + start
// share one promise while it is pending; after a success a repeat tap is held only while that recording is still in the
// current person's refreshed list (so cancel/delete then Record again posts, and another person never inherits a hold). A pause cached from an earlier look is re-checked
// with the server first; if that look fails, the server decides (we POST anyway).
import type { Space } from "../api/iptv";
import { recPause } from "./recPause.ts";
import { answerText } from "./iptvPlay.ts";

export const HOLD_MS = 60_000;
const MATCH_S = 300; // a stored recording starts within 5 min of the programme start we sent

export interface SchedDeps {
  space(): Space | null;
  /** When the cached space was last updated (ms). */
  spaceAt(): number;
  refresh(): Promise<void>;
  post(channel: string, start: number): Promise<{ status: number; data?: { warning?: string | null; error?: string; code?: string } | null }>;
  now(): number;
  /** Who is signed in (keys every entry). */
  person(): string;
  /** The current person's recordings as last read (null = unknown). */
  recs(): { channelId: string; start: number; state: string }[] | null;
}
export type SchedResult = { ok: boolean; message: string };

export function createScheduler(d: SchedDeps) {
  const flights = new Map<string, { p: Promise<SchedResult>; until: number | null }>();
  const inStore = (channel: string, start: number) =>
    !!d.recs()?.some((r) => r.channelId === channel && Math.abs(r.start - start) <= MATCH_S && (r.state === "scheduled" || r.state === "recording" || r.state === "done"));
  async function run(channel: string, start: number): Promise<SchedResult> {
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
      await d.refresh(); // the list must show it before a repeat tap is judged
      return { ok: true, message: [a.data?.warning, "Recording scheduled. It'll appear on Home."].filter(Boolean).join(" ") };
    }
    const before = d.spaceAt();
    await d.refresh(); // the refusal may be "no space": if the server now says paused, use the same wording
    const p = d.spaceAt() !== before ? recPause(d.space()) : null;
    return { ok: false, message: p ? p.line : answerText(a.status, a.data) };
  }
  function schedule(channel: string, start: number): Promise<SchedResult> {
    const t = d.now();
    for (const [k, f] of flights) if (f.until !== null && t >= f.until) flights.delete(k); // prune expired holds
    const key = `${d.person()}|${channel}@${start}`;
    const f = flights.get(key);
    if (f) {
      if (f.until === null) return f.p; // still pending: share it
      if (inStore(channel, start)) return f.p; // held only while the recording is really there
      flights.delete(key);
    }
    const entry: { p: Promise<SchedResult>; until: number | null } = { p: Promise.resolve({ ok: false, message: "" }), until: null };
    entry.p = run(channel, start).then(
      (r) => {
        if (r.ok) entry.until = d.now() + HOLD_MS;
        else flights.delete(key);
        return r;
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
