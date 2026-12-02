import { test } from "node:test";
import assert from "node:assert/strict";
import { cardMonth, cardTitle, dismissKey, heading, hoursLine, notEnoughText, partialLine, monthLabel, monthOptions, openTarget, parseRecap, prevMonth, readDismissed, recapLines, recapNotes, S, showCard } from "../src/lib/recap.ts";

const FULL = {
  month: "2026-11", tz: "UTC", partial: false, frozen: true, capped: false, enough: true, titles: 28, films: 19, episodes: 19, shows: 9, hours: 57.0, hoursApprox: true, hoursText: "about 57 hours",
  rewatchesCounted: false, laterRewatchesMissing: false,
  topShow: { title: "<i>Severance</i>", episodes: 9, itemId: "jf9", tmdbId: 123 }, topDirector: { name: "Ana Lily Amirpour", films: 2 }, topGenre: { name: "Drama", titles: 11 },
  thumbs: { up: 6, down: 0 }, journeysFinished: 1, favourite: { media: "movie", title: "Heat", year: 1995, tmdbId: 949, itemId: null, reason: "thumbsUp" },
};
const ok = (o: object = {}) => parseRecap(200, { ...FULL, ...o });

test("404/501 = missing (nothing shown, no error); 503/0 = error; 401 = signed out; junk = error", () => {
  assert.deepEqual(parseRecap(404, null), { kind: "missing" });
  assert.deepEqual(parseRecap(501, null), { kind: "missing" });
  assert.deepEqual(parseRecap(503, { error: "x" }), { kind: "error", status: 503 });
  assert.deepEqual(parseRecap(0, null), { kind: "error", status: 0 });
  assert.deepEqual(parseRecap(401, null), { kind: "signedout" });
  assert.deepEqual(parseRecap(200, { month: "bad" }), { kind: "error", status: 200 });
});

test("full month: lines, hours always 'about', titles stay raw text", () => {
  const r = ok();
  assert.ok(r.kind === "ok");
  const L = recapLines(r.recap);
  assert.deepEqual(L.map((l) => l.label), ["Watched", "Time", "Most-watched show", "Top genre", "Most-watched director", "Your thumbs", "Journeys finished", "Favourite of the month"]);
  assert.equal(L[0].value, "19 films and 19 episodes");
  assert.equal(L[1].value, "about 57 hours");
  assert.equal(L[2].value, "<i>Severance</i> (9 episodes)"); // React renders it as text
  assert.equal(L[5].value, "6 up, 0 down");
  assert.equal(L[7].value, "Heat (1995), you gave it a thumbs up");
});

test("hours are never an exact figure: a bare number gets 'about'; 'less than an hour' stays", () => {
  assert.equal(hoursLine((ok({ hoursText: "57 hours" }) as any).recap), "about 57 hours");
  assert.equal(hoursLine((ok({ hoursText: "less than an hour" }) as any).recap), "less than an hour");
  assert.equal(hoursLine((ok({ hoursText: "about 1 hour" }) as any).recap), "about 1 hour");
  assert.equal(hoursLine((ok({ hoursText: "" }) as any).recap), null);
});

test("singular wording and empty facets are left out", () => {
  const r = ok({ films: 1, episodes: 1, topShow: null, topDirector: null, topGenre: null, thumbs: { up: 0, down: 0 }, journeysFinished: 0, favourite: null }) as any;
  const L = recapLines(r.recap);
  assert.deepEqual(L.map((l) => l.label), ["Watched", "Time"]);
  assert.equal(L[0].value, "1 film and 1 episode");
});

test("honesty notes: rewatches missing, capped, and the once-each line always", () => {
  assert.deepEqual(recapNotes((ok() as any).recap), [S.onceEach]);
  assert.deepEqual(recapNotes((ok({ laterRewatchesMissing: true }) as any).recap), [S.laterRewatches, S.onceEach]);
  assert.deepEqual(recapNotes((ok({ capped: true, laterRewatchesMissing: true }) as any).recap), [S.capped, S.laterRewatches, S.onceEach]);
  assert.equal(S.laterRewatches, "Titles you have rewatched since may be missing.");
  assert.equal(S.capped, "This is a busy month: showing the most recent titles.");
  assert.equal(S.notEnough, "Not enough watched this month to make a recap yet.");
});

test("partial month: plain heading plus 'So far this month' as its own line", () => {
  const p = (ok({ partial: true, month: "2026-12" }) as any).recap;
  assert.equal(heading(p), "December 2026");
  assert.equal(partialLine(p), "So far this month");
  assert.equal(heading((ok() as any).recap), "November 2026");
  assert.equal(partialLine((ok() as any).recap), null);
});

test("not enough: the current month says 'this month ... yet', a past month names itself", () => {
  assert.equal(notEnoughText((ok({ partial: true, enough: false }) as any).recap), "Not enough watched this month to make a recap yet.");
  assert.equal(notEnoughText((ok({ enough: false, month: "2026-10" }) as any).recap), "Not enough watched in October to make a recap.");
});

test("months: previous, label, options from this month back to 2020-01", () => {
  assert.equal(prevMonth("2026-01"), "2025-12");
  assert.equal(prevMonth("2026-12"), "2026-11");
  assert.equal(monthLabel("2026-11"), "November 2026");
  const o = monthOptions(new Date(2026, 11, 2));
  assert.equal(o[0], "2026-12");
  assert.equal(o.at(-1), "2020-01");
  assert.equal(o.length, 6 * 12 + 12);
});

test("the Home card: first 7 days only, previous month, enough only, not once dismissed, not for 'not enough'", () => {
  const d = (day: number) => new Date(2026, 11, day, 12);
  assert.equal(cardMonth(d(1)), "2026-11");
  assert.equal(cardMonth(d(7)), "2026-11");
  assert.equal(cardMonth(d(8)), null);
  assert.equal(cardTitle("2026-11"), "Your November on Jellytip");
  const r = ok();
  assert.equal(showCard(d(2), r, null), true);
  assert.equal(showCard(d(9), r, null), false);
  assert.equal(showCard(d(2), r, "2026-11"), false); // dismissed for November
  assert.equal(showCard(d(2), r, "2026-10"), true); // an older dismissal does not hide this month
  assert.equal(showCard(d(2), ok({ enough: false }), null), false);
  assert.equal(showCard(d(2), ok({ month: "2026-10" }), null), false); // not the month the card is about
  assert.equal(showCard(d(2), { kind: "missing" }, null), false);
  assert.equal(showCard(d(2), null, null), false);
});

test("opening a title: library item, an IPTV-only film by tmdb, otherwise a search", () => {
  assert.deepEqual(openTarget({ itemId: "jf1", tmdbId: 1, media: "movie", title: "T" }), { kind: "library", id: "jf1" });
  assert.deepEqual(openTarget({ itemId: null, tmdbId: 949, media: "movie", title: "Heat" }), { kind: "iptv-film", title: "Heat", tmdbId: 949 });
  assert.deepEqual(openTarget({ itemId: null, tmdbId: 5, media: "series", title: "S" }), { kind: "search", q: "S" });
});

test("dismissal key is per person; only a month string is accepted back", () => {
  assert.equal(dismissKey(""), null);
  assert.notEqual(dismissKey("a"), dismissKey("b"));
  assert.equal(readDismissed("2026-11"), "2026-11");
  assert.equal(readDismissed("junk"), null);
  assert.equal(readDismissed(null), null);
});
