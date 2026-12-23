// "Today" or "Tonight": the word for a moment, in the viewer's own zone (pure; tested in test/dayPart.test.ts).
// The TV has the same rules and the same test table (jellytip/tonighttl/JellytipDayPart.kt). Tonight = 5 pm to 5 am.
export type DayPart = "Today" | "Tonight";
export const EVENING_H = 17;
export const MORNING_H = 5;

export const partAt = (ms: number): DayPart => {
  const h = new Date(ms).getHours();
  return h >= EVENING_H || h < MORNING_H ? "Tonight" : "Today";
};

/** Milliseconds until the word changes (always > 0). */
export function msToChange(ms: number): number {
  const d = new Date(ms);
  const h = d.getHours();
  const next = new Date(ms);
  if (h >= EVENING_H) next.setDate(d.getDate() + 1);
  next.setHours(h >= EVENING_H || h < MORNING_H ? MORNING_H : EVENING_H, 0, 0, 0);
  return Math.max(1, next.getTime() - ms);
}

/** A sport slot's label, from when the GAME is (an 11 am game is never "tonight", whatever the time now). */
export const gameLabel = (inProgress: boolean, startsAt: number | null): string =>
  inProgress ? "Live now" : startsAt == null ? "Coming up" : partAt(startsAt) === "Tonight" ? "Later tonight" : "Later today";

/** A film slot's label: bedtime only means something in the evening. */
export const filmLabel = (first: boolean, now: number): string =>
  partAt(now) === "Tonight" ? (first ? "Fits tonight" : "Before bed") : first ? "Time for a film" : "Or this one";
