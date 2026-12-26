import { test } from "node:test";
import assert from "node:assert/strict";
import { firstName, seenCount, viewerNote, viewers, type HomeUser } from "../src/lib/household.ts";

const u = (id: string, name: string, data: HomeUser["data"] = {}): HomeUser => ({ id, name, data });
const plex = (name: string) => ({ name, source: "plex" });
const MIN = 600_000_000;

test("first names, and never an email address", () => {
  assert.equal(firstName("sam.lee@example.org"), "Sam");
  assert.equal(firstName("sam28"), "Sam");
  assert.equal(firstName("Ana Lee"), "Ana");
  assert.equal(firstName("28"), "28");
});

test("you first, then seen, part-way, the rest by name", () => {
  const v = viewers([u("1", "eli"), u("2", "dee"), u("3", "cy", { PlaybackPositionTicks: 20 * MIN }), u("4", "ana", { Played: true }), u("5", "bo")], [], "5", 110 * MIN);
  assert.deepEqual(v.map((x) => [x.name, viewerNote(x)]), [["Bo", "Unseen"], ["Ana", "Seen"], ["Cy", "1h 30m left"], ["Dee", "Unseen"], ["Eli", "Unseen"]]);
  assert.equal(seenCount(v), "1 person");
});

test("an old Plex view counts as seen, and never turns seen into unseen", () => {
  const v = viewers([u("1", "ana28"), u("2", "bo", { Played: true })], [plex("Ana")], "1", undefined);
  assert.deepEqual(v.map((x) => x.state), ["seen", "seen"]);
});

test("two accounts with one first name: the name alone marks neither", () => {
  const v = viewers([u("1", "sam.a"), u("2", "sam.b")], [plex("Sam")], "9", undefined);
  assert.deepEqual(v.map((x) => [x.name, x.state, viewerNote(x)]), [["Sam", "unseen", ""], ["Sam", "unseen", ""]]);
});

test("a finished film with a leftover place is seen; no length = just Started", () => {
  assert.equal(viewerNote(viewers([u("1", "a", { Played: true, PlaybackPositionTicks: 5 * MIN })], [], "", 90 * MIN)[0]), "Seen");
  assert.equal(viewerNote(viewers([u("1", "a", { PlaybackPositionTicks: 5 * MIN })], [], "", undefined)[0]), "Started");
});

test("a copied Jellyfin row never overrides the account's own fresh record", () => {
  assert.equal(viewers([u("1", "ana")], [{ name: "ana", source: "jellyfin" }], "1", undefined)[0].state, "unseen");
});

test("a Plex name no account matches: nobody is called unseen, nobody is counted twice, and no count is given", () => {
  const v = viewers([u("1", "sam"), u("2", "bo99")], [plex("Sam Other")], "1", undefined);
  assert.deepEqual(v.map((x) => [x.name, viewerNote(x)]), [["Sam", ""], ["Bo", ""]]);
  assert.equal(seenCount(v), null);
  const robbo = viewers([u("1", "robbo19", { Played: true }), u("2", "bo")], [plex("Robert")], "1", undefined);
  assert.deepEqual(robbo.map((x) => [x.name, viewerNote(x)]), [["Robbo", "Seen"], ["Bo", ""]]);
  assert.equal(seenCount(viewers([u("1", "robbo19", { Played: true })], [plex("Robert")], "1", undefined)), "1 person"); // everybody has a mark
  assert.equal(viewers([u("1", "Sam Other"), u("2", "sam")], [plex("sam other")], "9", undefined)[0].id, "1"); // the whole name wins
});
