// Remind me on Search's live rows (pure; tested in web/test/liveReminder.test.ts). The reminders themselves are the app's own
// (api/reminderStore), so one set on the Sport page, the TV or here is the same one.
import { displayTitle } from "./matchInfo.ts";
import { findReminder, hasStream, SET_BUT_SILENT, type Reminder } from "./reminders.ts";
import type { LiveHit } from "./search.ts";

/** Still to start: nothing to watch yet, so its row offers a reminder. */
export const isAhead = (h: Pick<LiveHit, "start">, now: number): boolean => h.start > now;

/** What the row's button does. `has`: this server has reminders for this person. */
export const liveAct = (h: Pick<LiveHit, "start" | "stop">, now: number, has: boolean): "watch" | "remind" | null => (isAhead(h, now) ? (has ? "remind" : null) : now < h.stop ? "watch" : null);

/** The game a reminder is for. A replay's fixture is over: only its airing can be waited for. */
const gameOf = (h: LiveHit): string | null => (h.replay || h.fixture?.replay ? null : h.fixture?.id ?? null);

/** What the reminder store is given: the game when it is known, else this airing on its channel. */
export function reminderAsk(h: LiveHit, title: string) {
  const game = gameOf(h);
  const at = game && h.startsAt != null ? h.startsAt : h.start;
  return { key: game ?? `${h.channel.id}:${h.start}`, title, start: at, stop: h.stop, channelId: h.channel.id, channelName: h.channel.name, fid: h.fid, matchId: game };
}

const fold = (s: string) => s.normalize("NFKD").replace(/\p{M}/gu, "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
/** Both sides of "A v B" / "B at A", in one order; null when the title is not two names. */
const pairKey = (a: string, b: string) => [fold(a), fold(b)].sort().join("|");
function sidesIn(title: string): string | null {
  const two = title.split(/\s+(?:v|vs\.?|at|@|-|–)\s+/i);
  return two.length === 2 && fold(two[0]) && fold(two[1]) ? pairKey(two[0], two[1]) : null;
}

/** The same game by name: the same title, or the same two sides in either order. Nothing looser: "Storm Women" are not "Storm". */
function namesAgree(h: LiveHit, title: string): boolean {
  if (fold(title) && [h.title, displayTitle(h.title, h.fixture)].some((t) => fold(t) === fold(title))) return true;
  const theirs = sidesIn(title);
  const f = h.fixture;
  return !!theirs && (theirs === sidesIn(h.title) || (f?.kind === "match" && theirs === pairKey(f.home.name, f.away.name)));
}
const differ = (a: string | null, b: string | null) => !!a && !!b && a !== b;

/** This person's reminder for the row: by event key, fixture id or match id. The server may keep a game's reminder under ids this
 *  answer doesn't have; then it is the one that starts during this airing, on one of its channels, with the same names. A press
 *  removes what is found here, so when it isn't certain there is none. */
export function reminderOf(items: Reminder[] | null, h: LiveHit): Reminder | null {
  if (!items) return null;
  const game = gameOf(h);
  const mine = findReminder(items, { key: h.eventKey, fid: h.fid, matchId: game }) ?? findReminder(items, { key: reminderAsk(h, h.title).key });
  if (mine) return mine;
  const like = items.filter((r) => {
    if (!hasStream(r.event) || r.event.start < h.start || r.event.start >= h.stop) return false;
    if (differ(game, r.matchId) || differ(h.fid, r.fid)) return false;
    const on = r.event.channels[0].id;
    return (on === h.channel.id || h.alternates.some((a) => a.id === on)) && namesAgree(h, r.event.title);
  });
  return like.length === 1 ? like[0] : null;
}

export interface ReminderCalls {
  add: (o: ReturnType<typeof reminderAsk>) => Promise<string | null>;
  remove: (id: Reminder["id"]) => Promise<string | null>;
}
export const NOT_SET = "Not sure that reminder was saved. Look under Reminders.";
/** Sets the reminder, or removes the one there is. Null: done; else what to tell the person. `now`: the list as it is after the call.
 *  The server may answer "you have one" for another game near this one, so it counts as set only when the list has it for this row. */
export async function switchReminder(h: LiveHit, title: string, now: () => Reminder[] | null, calls: ReminderCalls): Promise<string | null> {
  const mine = reminderOf(now(), h);
  try {
    if (mine) return await calls.remove(mine.id);
    const said = await calls.add(reminderAsk(h, title));
    return (said === null || said === SET_BUT_SILENT) && !reminderOf(now(), h) ? NOT_SET : said;
  } catch {
    return "Couldn't save the reminder. Try again.";
  }
}
