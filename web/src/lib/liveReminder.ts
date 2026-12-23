// Remind me on Search's live rows (pure; tested in web/test/liveReminder.test.ts). The reminders themselves are the app's own
// (api/reminderStore), so one set on the Sport page, the TV or here is the same one.
import { findReminder, hasStream, type Reminder } from "./reminders.ts";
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

const fold = (s: string) => s.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();

/** This person's reminder for the row: by event key, fixture id or match id; else one that starts during this airing on its channel
 *  (the server names a game's reminder itself, and may keep it under a fixture this answer doesn't know). */
export function reminderOf(items: Reminder[] | null, h: LiveHit): Reminder | null {
  if (!items) return null;
  const game = gameOf(h);
  const mine = findReminder(items, { key: h.eventKey, fid: h.fid, matchId: game }) ?? findReminder(items, { key: reminderAsk(h, h.title).key });
  if (mine) return mine;
  return (
    items.find((r) => {
      if (!hasStream(r.event) || r.event.start < h.start || r.event.start >= h.stop) return false;
      if (game && r.matchId && r.matchId !== game) return false; // another game
      const on = r.event.channels[0].id;
      return on === h.channel.id || (h.alternates.some((a) => a.id === on) && (!!r.fid || fold(r.event.title) === fold(h.title)));
    }) ?? null
  );
}

export interface ReminderCalls {
  add: (o: ReturnType<typeof reminderAsk>) => Promise<string | null>;
  remove: (id: Reminder["id"]) => Promise<string | null>;
}
/** Sets the reminder, or removes the one there is. Null: done; else what to tell the person. */
export async function switchReminder(items: Reminder[] | null, h: LiveHit, title: string, calls: ReminderCalls): Promise<string | null> {
  const mine = reminderOf(items, h);
  try {
    return mine ? await calls.remove(mine.id) : await calls.add(reminderAsk(h, title));
  } catch {
    return "Couldn't save the reminder. Try again.";
  }
}
