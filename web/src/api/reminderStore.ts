// The person's reminders for upcoming sport, shared by the overlay toggle, the Home row and the nudge toast. A 404
// (server without the route) marks it unavailable and everything stays hidden. Polled every minute while
// there are any, every 5 min while there are none (one can be set on the TV or the phone).
import { useEffect, useState } from "react";
import { iptvGet, iptvPost } from "./iptv";
import { afterStartup } from "../lib/startup";
import { hasStream, parseReminders, pollEvery, sameGame, SET_BUT_SILENT, type Reminder } from "../lib/reminders";
import { isNative, NativeReminders } from "../lib/native";
import type { UpEvent } from "../lib/upcoming";
import { startVisiblePoll } from "../lib/visiblePoll";

const EVENT = "jellytip-reminders";
let state: Reminder[] | null = null;
let unavailable = false;
let refused = false; // 401 / 403: no live TV for this person, so nothing to ask again for
let asked = false;
let inflight: Promise<void> | null = null;
let followUp: Promise<void> | null = null;
let every = 0;
let timer: (() => void) | null = null; // stops the visible-only poll

const emit = () => window.dispatchEvent(new Event(EVENT));

function schedule() {
  const want = pollEvery({ count: state?.length ?? 0, asked, off: unavailable || refused });
  if (want === every) return;
  timer?.();
  every = want;
  timer = want ? startVisiblePoll(() => void refreshReminders(true), want) : null;
}

export function refreshReminders(force = false): Promise<void> {
  // A forced ask while one is already out: that answer may predate the change just made, so ask once more after it
  if (inflight)
    return force
      ? (followUp ??= inflight.then(() => {
          followUp = null;
          return refreshReminders(true);
        }))
      : inflight;
  if (unavailable || (!force && state)) return Promise.resolve();
  inflight = iptvGet<unknown>("v1/iptv/reminders")
    .then((a) => {
      asked = true;
      refused = a.status === 401 || a.status === 403;
      if (a.status === 404) unavailable = true;
      else if (a.status === 200) state = parseReminders(a.data);
      schedule();
      emit();
    })
    .finally(() => (inflight = null));
  return inflight;
}

window.addEventListener("jellytip-session", () => {
  state = null;
  unavailable = false;
  refused = false;
  asked = false;
  schedule();
  emit();
});

/** After a reminder was set: on the phone, ask for notification permission once (Android 13+) and sync; says so if it was refused earlier. */
async function afterAdd(): Promise<string | null> {
  if (!isNative) return null;
  const n = await NativeReminders.ensureNotifications().catch(() => null);
  void NativeReminders.sync().catch(() => undefined);
  return n?.denied ? SET_BUT_SILENT : null;
}

/** Set a reminder for an event; returns an error text, or null when it worked. A game with a fixture (fixture id or match id, from
 * `o` or the event itself) is ALWAYS a fixture reminder: the server picks the best channel when it fires. The channel path is only
 * for events with no fixture at all (a non-sport programme), or when the server refused the fixture one. */
export async function addReminder(e: UpEvent, o: { fid?: string | null; matchId?: string | null } = {}): Promise<string | null> {
  const fid = o.fid ?? e.fid ?? null;
  const matchId = o.matchId ?? e.fixture?.id ?? null;
  if (fid || matchId) {
    const r = await addFx({ fid, matchId });
    if (r.ok || !hasStream(e)) return r.msg;
  }
  const best = e.channels[0];
  const a = await iptvPost<{ id?: number | string }>("v1/iptv/reminders", { key: e.key, channelId: best.id, start: e.start, stop: e.stop, title: e.title, league: e.league ?? undefined });
  if (a.status === 404) return "Reminders aren't available on this server yet."; // the list GET decides that for the session, not one POST
  if (a.status !== 200 && a.status !== 201) return a.data?.error ?? `Server said ${a.status}`;
  await refreshReminders(true);
  return afterAdd();
}

/** Remind me for a fixture / legacy card: {fid} first (no channel needed); an older server answers 400/404, then {matchId} when known. */
export async function addFixtureReminder(o: { fid?: string | null; matchId?: string | null }): Promise<string | null> {
  return (await addFx(o)).msg;
}

/** ok: the server has the reminder (msg may still carry the phone-notifications hint); !ok: msg is the error. */
async function addFx(o: { fid?: string | null; matchId?: string | null }): Promise<{ ok: boolean; msg: string | null }> {
  const fail = (msg: string) => ({ ok: false, msg });
  let a = o.fid ? await iptvPost<{ id?: number | string; error?: string }>("v1/iptv/reminders", { fid: o.fid }) : null;
  if ((!a || a.status === 400 || a.status === 404) && o.matchId) a = await iptvPost<{ id?: number | string; error?: string }>("v1/iptv/reminders", { matchId: o.matchId });
  if (!a) return fail("Can't set a reminder for this one.");
  if (a.status === 404 && !o.matchId && !a.data?.error) {
    return fail("Reminders aren't available on this server yet."); // one POST 404 (e.g. a fixture that is gone) must not hide every reminder
  }
  if (a.status !== 200 && a.status !== 201) return fail(a.data?.error ?? `Server said ${a.status}`);
  await refreshReminders(true);
  return { ok: true, msg: await afterAdd() };
}

/** Switch a reminder off: every row for the same game goes (key, fixture id or match id), so no twin keeps notifying. */
export async function removeReminder(id: string | number): Promise<string | null> {
  const me = state?.find((r) => String(r.id) === String(id));
  const ids = new Set<string | number>([id, ...(me ? sameGame(state, me).map((r) => r.id) : [])]);
  let err: string | null = null;
  for (const x of ids) {
    const a = await iptvPost<{ ok?: boolean }>(`v1/iptv/reminders/${x}/delete`);
    if (a.status !== 200 && a.status !== 204 && a.status !== 404) err = a.data?.error ?? `Server said ${a.status}`;
  }
  await refreshReminders(true);
  return err;
}

/** The list as last answered (null until known). */
export const currentReminders = (): Reminder[] | null => (unavailable ? null : state);

/** items: null until known or when the server has no route; available: false once it answered 404. */
export function useReminders(): { items: Reminder[] | null; available: boolean } {
  const [, tick] = useState(0);
  useEffect(() => {
    let alive = true;
    const on = () => tick((n) => n + 1);
    window.addEventListener(EVENT, on);
    void afterStartup().then(() => (alive ? refreshReminders() : undefined));
    return () => {
      alive = false;
      window.removeEventListener(EVENT, on);
    };
  }, []);
  return { items: unavailable ? null : state, available: !unavailable };
}

/** Set a reminder from just the basics (the player knows the event key, start and channel but has no upcoming item). */
export const addReminderFor = (o: { key: string; title: string; start: number; stop: number; channelId: string; channelName: string; fid?: string | null; matchId?: string | null }) =>
  addReminder({
    key: o.key,
    title: o.title,
    league: null,
    start: o.start,
    stop: o.stop,
    channels: [{ id: o.channelId, name: o.channelName, num: null, logo: null, quality: null }],
    favourite: false,
    kind: null,
    art: null,
    recordable: false,
    recordingId: null,
  }, { fid: o.fid, matchId: o.matchId });
