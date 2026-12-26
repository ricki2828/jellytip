import { test } from "node:test";
import assert from "node:assert/strict";
import { firstName, readSeen, seenCount, viewerNote, viewers, type HomeUser } from "../src/lib/household.ts";

const u = (id: string, name: string, data: HomeUser["data"] = {}): HomeUser => ({ id, name, data });
const MIN = 600_000_000;
const film = (runtimeTicks?: number, tmdb: number | null = 7) => ({ itemId: "f1", tmdb, runtimeTicks });
/** The companion's answer: what each account saw. */
const seen = (o: Record<string, { items?: string[]; tmdb?: number[] }>) => readSeen({ people: Object.entries(o).map(([id, x]) => ({ id, items: x.items ?? [], tmdb: x.tmdb ?? [] })), failed: [] });
const none = (...ids: string[]) => seen(Object.fromEntries(ids.map((i) => [i, {}])));
const notes = (v: ReturnType<typeof viewers>) => v.map((x) => [x.name, viewerNote(x)]);

test("first names, and never an email address", () => {
  assert.equal(firstName("sam.lee@example.org"), "Sam");
  assert.equal(firstName("sam28"), "Sam");
  assert.equal(firstName("Ana Lee"), "Ana");
  assert.equal(firstName("28"), "28");
});

test("you first, then seen, part-way, the rest by name", () => {
  const v = viewers([u("1", "eli"), u("2", "dee"), u("3", "cy", { PlaybackPositionTicks: 20 * MIN }), u("4", "ana", { Played: true }), u("5", "bo")], none("1", "2", "3", "4", "5"), "5", film(110 * MIN));
  assert.deepEqual(notes(v), [["Bo", "Unseen"], ["Ana", "Seen"], ["Cy", "1h 30m left"], ["Dee", "Unseen"], ["Eli", "Unseen"]]);
  assert.equal(seenCount(v), "1 person");
});

test("seen on internet TV, Letterboxd or Plex counts, for that account only, whatever the names are", () => {
  const v = viewers([u("1", "sam.a"), u("2", "sam.b"), u("3", "cy", { PlaybackPositionTicks: MIN })], seen({ "1": { tmdb: [7] }, "2": { tmdb: [8] }, "3": { tmdb: [7] } }), "9", film());
  assert.deepEqual(v.map((x) => [x.id, viewerNote(x)]), [["3", "Seen"], ["1", "Seen"], ["2", "Unseen"]]);
  assert.equal(seenCount(v), "2 people");
});

test("an account the companion could not read: not called unseen, and no count", () => {
  const v = viewers([u("1", "ana", { Played: true }), u("2", "bo")], none("1"), "1", film());
  assert.deepEqual(notes(v), [["Ana", "Seen"], ["Bo", ""]]);
  assert.equal(seenCount(v), null);
  // part-way keeps its minutes, but "Nobody yet" is not known either
  const part = viewers([u("1", "ana", { PlaybackPositionTicks: 10 * MIN })], none(), "1", film(20 * MIN));
  assert.deepEqual([viewerNote(part[0]), seenCount(part)], ["10m left", null]);
  // everybody has a mark already: the count is known
  assert.equal(seenCount(viewers([u("1", "ana", { Played: true })], none(), "1", film())), "1 person");
});

test("a mark just taken off: the older list neither brings Seen back nor allows Unseen", () => {
  const v = viewers([u("1", "ana")], seen({ "1": { items: ["F-1"], tmdb: [7] } }), "1", film());
  assert.deepEqual([v[0].state, viewerNote(v[0]), seenCount(v)], ["unseen", "", null]);
});

test("a film without a TMDB id: only a library view can be known", () => {
  const v = viewers([u("1", "ana", { Played: true }), u("2", "bo")], none("1", "2"), "1", film(undefined, null));
  assert.deepEqual(notes(v), [["Ana", "Seen"], ["Bo", ""]]);
  assert.equal(seenCount(v), null);
  assert.equal(seenCount(viewers([u("1", "ana", { Played: true })], none("1"), "1", film(undefined, null))), "1 person");
});

test("a finished film with a leftover place is seen; no length = just Started", () => {
  assert.equal(viewerNote(viewers([u("1", "a", { Played: true, PlaybackPositionTicks: 5 * MIN })], none("1"), "", film(90 * MIN))[0]), "Seen");
  assert.equal(viewerNote(viewers([u("1", "a", { PlaybackPositionTicks: 5 * MIN })], none("1"), "", film())[0]), "Started");
});

test("an answer in another shape is nothing known", () => {
  for (const x of [null, "x", {}, { people: "x" }, { people: [null, {}, { id: "1" }, { id: "1", items: "x", tmdb: [] }] }]) assert.equal(readSeen(x).size, 0);
  assert.deepEqual([...readSeen({ people: [{ id: "AB-1", items: ["C-D"], tmdb: [7, "8"] }] })].map(([id, f]) => [id, [...f.items], [...f.tmdb]]), [["ab1", ["cd"], [7]]]);
});

test("an account listed in failed is left out even if also in people", () => {
  const r = readSeen({
    people: [
      { id: "1", items: [], tmdb: [7] },
      { id: "AB-2", items: [], tmdb: [7] },
      { id: "cd3", items: [], tmdb: [7] },
      { id: "4", items: [], tmdb: [7] },
    ],
    failed: ["1", "ab2", "CD-3", null, 5],
  });
  assert.deepEqual([...r.keys()], ["4"]);
});
