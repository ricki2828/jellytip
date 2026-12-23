// Remind me on Search's live rows, against the app's own reminder list. Invented games.
import { test } from "node:test";
import assert from "node:assert/strict";
import { liveAct, NOT_SET, reminderAsk, reminderOf, switchReminder } from "../src/lib/liveReminder.ts";
import { parseReminders, SET_BUT_SILENT } from "../src/lib/reminders.ts";
import { parseLiveHits } from "../src/lib/search.ts";

const T = 1_800_000_000;
const side = (name: string) => ({ name });
const hit = (x: object = {}) => parseLiveHits([{ title: "Storm v Harbour", start: T, stop: T + 7200, channel: { id: "p1:11", name: "Sport One" }, alternateChannels: [{ id: "p1:12", name: "Sport Two" }], ...x }])[0];
const game = (id: string, x: object = {}) => hit({ matchInfo: { id, home: side("Harbour"), away: side("Storm"), ...x } });
const rem = (id: string, x: object = {}) => ({ id, key: `k${id}`, title: "Storm at Harbour", start: T, stop: T + 7200, channel: { id: "p9:1", name: "Elsewhere" }, ...x });
const list = (...items: object[]) => parseReminders({ items });

test("ahead: Remind me, or nothing without reminders; from its start: Watch; over: nothing", () => {
  assert.equal(liveAct(hit(), T - 1, true), "remind");
  assert.equal(liveAct(hit(), T - 1, false), null);
  assert.equal(liveAct(hit(), T, true), "watch");
  assert.equal(liveAct(hit(), T, false), "watch");
  assert.equal(liveAct(hit(), T + 7200, true), null);
});

test("what is asked for: the game when it is known, else the airing on its channel", () => {
  const a = reminderAsk(game("m1"), "Storm v Harbour");
  assert.deepEqual([a.key, a.matchId, a.channelId], ["m1", "m1", "p1:11"]);
  const b = reminderAsk(hit({ title: "Storm Chasers" }), "Storm Chasers");
  assert.deepEqual([b.key, b.matchId, b.fid, b.start], [`p1:11:${T}`, null, null, T]);
  assert.equal(reminderAsk(game("m1", { replay: true }), "x").matchId, null, "a replay's game is over");
  assert.equal(reminderAsk(hit({ fid: "f1" }), "x").fid, "f1");
});

test("a reminder set elsewhere is found: match id, fixture id, event key, or a game that starts in this airing", () => {
  assert.equal(reminderOf(list(rem("a", { fid: "f1", matchId: "m1" })), game("m1"))?.id, "a");
  assert.equal(reminderOf(list(rem("b", { fid: "f1" })), hit({ fid: "f1" }))?.id, "b");
  assert.equal(reminderOf(list(rem("c", { key: "ev@1" })), hit({ eventKey: "ev@1" }))?.id, "c");
  assert.equal(reminderOf(list(rem("d", { key: `p1:11:${T}` })), hit())?.id, "d");
  assert.equal(reminderOf(list(rem("e", { fid: "f1", start: T + 1800, channel: { id: "p1:11", name: "Sport One" } })), game("m1"))?.id, "e", "kick-off half an hour into the coverage");
  assert.equal(reminderOf(list(rem("f", { fid: "f1", channel: { id: "p1:12", name: "Sport Two" } })), hit())?.id, "f", "its best channel is another one of the row's");
});

test("another programme's reminder is not this one's", () => {
  const on = { channel: { id: "p1:11", name: "Sport One" } };
  assert.equal(reminderOf(list(rem("a", { ...on, start: T + 7200, stop: T + 9000 })), hit()), null, "the next programme");
  assert.equal(reminderOf(list(rem("b", { ...on, start: T - 1800 })), hit()), null, "the one before");
  assert.equal(reminderOf(list(rem("c", { ...on, matchId: "m2", fid: "f2" })), game("m1")), null, "another game");
  assert.equal(reminderOf(list(rem("d", { title: "Evening News", channel: { id: "p1:12", name: "Sport Two" } })), hit()), null);
  assert.equal(reminderOf(null, hit()), null);
});

/** A five hour airing of "Storm v Harbour" and a reminder for another game three hours in: never this row's, whatever id is missing. */
for (const [name, row, r] of [
  ["the row has a match id, the reminder none", { matchInfo: { id: "m1", home: side("Harbour"), away: side("Storm") } }, {}],
  ["the reminder has a match id, the row none", {}, { fid: "f2", matchId: "m2" }],
  ["two fixture ids", { fid: "f1" }, { fid: "f2" }],
  ["on another of the row's channels", {}, { fid: "f2", channel: { id: "p1:12", name: "Sport Two" } }],
] as [string, object, object][])
  test(`another game in the same airing is not this one: ${name}`, async () => {
    const h = hit({ stop: T + 5 * 3600, ...row });
    const other = list(rem("other", { title: "Rivers at Peaks", start: T + 3 * 3600, stop: T + 5 * 3600, channel: { id: "p1:11", name: "Sport One" }, ...r }));
    assert.equal(reminderOf(other, h), null);
    const removed: unknown[] = [];
    await switchReminder(h, "x", () => other, { add: async () => null, remove: async (id) => (removed.push(id), null) });
    assert.deepEqual(removed, []);
  });

test("the same two names in either order are this game; near names, other ids or two candidates are not", () => {
  const on = { channel: { id: "p1:11", name: "Sport One" }, start: T + 1800 };
  const found = (title: string, h = hit(), x: object = {}) => reminderOf(list(rem("a", { ...on, title, ...x })), h)?.id ?? null;
  assert.equal(found("Harbour at Storm"), "a");
  assert.equal(found("Storm vs. Harbour"), "a");
  assert.equal(found("STORM V HARBOUR"), "a");
  assert.equal(found("Harbour at Storm", hit({ title: "Coastal League Live", matchInfo: { id: "m1", home: side("Storm"), away: side("Harbour") } })), "a", "the names come from the match");
  assert.equal(found("Harbour Women at Storm Women"), null);
  assert.equal(found("Harbour at Rovers"), null);
  assert.equal(found("Harbour at Storm", hit({ fid: "f1" }), { fid: "f2" }), null);
  assert.equal(found("Harbour at Storm", game("m1"), { matchId: "m2" }), null);
  assert.equal(reminderOf(list(rem("a", { ...on, title: "Harbour at Storm" }), rem("b", { ...on, start: T + 5400, title: "Harbour at Storm" })), hit()), null, "a double-header: which one is not certain");
});

test("a press sets it; when there is one, wherever it was set, a press removes that and adds nothing", async () => {
  const did: string[] = [];
  let items = list();
  const calls = {
    add: async (o: { key: string; matchId: string | null }) => (did.push(`add ${o.key} ${o.matchId}`), (items = list(rem("a", { fid: "f1", matchId: "m1" }))), null),
    remove: async (id: string | number) => (did.push(`remove ${id}`), (items = list()), null),
  };
  const press = () => switchReminder(game("m1"), "x", () => items, calls);
  assert.equal(await press(), null);
  assert.equal(await press(), null);
  assert.deepEqual(did, ["add m1 m1", "remove a"]);
});

test("the server says yes but keeps another game's reminder: it is not said to be set", async () => {
  const other = list(rem("other", { fid: "f2", matchId: "m2", title: "Rivers at Peaks", start: T - 3000, channel: { id: "p1:11", name: "Sport One" } }));
  for (const yes of [null, SET_BUT_SILENT]) {
    assert.equal(await switchReminder(hit(), "x", () => other, { add: async () => yes, remove: async () => null }), NOT_SET);
    let items = list();
    assert.equal(await switchReminder(hit(), "x", () => items, { add: async (o) => ((items = list(rem("a", { key: o.key }))), yes), remove: async () => null }), yes);
  }
});

test("refused or offline: what to say comes back", async () => {
  const no = { add: async () => "at most 50 reminders", remove: async () => null };
  assert.equal(await switchReminder(hit(), "x", () => [], no), "at most 50 reminders");
  const off = { ...no, add: async () => Promise.reject(new Error("x")) };
  assert.equal(await switchReminder(hit(), "x", () => [], off), "Couldn't save the reminder. Try again.");
});
