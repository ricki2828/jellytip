// A channel's own saved place (lib/channelPlaces), the TV's rules.
import { test } from "node:test";
import assert from "node:assert/strict";
import { comingUp, iptvPlaceItem, placeKeeper, readPlace, resumeTarget, savedLine, savedPlace, type PlaceStore } from "../src/lib/channelPlaces.ts";
import { tunePath, type ChanItem, type Slot } from "../src/lib/channels.ts";

const mem = (): PlaceStore & { m: Map<string, string> } => {
  const m = new Map<string, string>();
  return { m, getItem: (k) => m.get(k) ?? null, setItem: (k, v) => void m.set(k, v), removeItem: (k) => void m.delete(k) };
};
const film = (Id: string, min = 100): ChanItem => ({ Id, Name: `Film ${Id}`, Type: "Movie", RunTimeTicks: min * 60 * 10_000_000 });
const slot = (item: ChanItem, i: number): Slot => ({ item, startMs: i * 6_000_000, endMs: (i + 1) * 6_000_000 });

test("a place is kept after a minute of watching, per person and channel, and a short look does not lose it", () => {
  const s = mem();
  let t = 0;
  const keep = placeKeeper("u", "noir", () => film("a"), () => t, s);
  keep(1200, 6000); // just opened, at the clock's place
  assert.equal(readPlace("u", "noir", s), null);
  t = 61_000;
  keep(1261, 6000);
  assert.equal(readPlace("u", "noir", s)?.pos, 1261);
  assert.equal(readPlace("v", "noir", s), null);
  assert.equal(readPlace("u", "docs", s), null);
  const look = placeKeeper("u", "noir", () => film("b"), () => t, s);
  t += 20_000;
  look(3000, 6000);
  assert.equal(readPlace("u", "noir", s)?.item.Id, "a");
});

test("the end of the title clears its own place, never another title's", () => {
  const s = mem();
  let t = 0;
  const keep = placeKeeper("u", "noir", () => film("a"), () => t, s);
  t = 100_000;
  keep(2000, 6000);
  placeKeeper("u", "noir", () => film("b"), () => t, s)(5990, 6000);
  assert.equal(readPlace("u", "noir", s)?.item.Id, "a");
  keep(5710, 6000); // inside the last 5 minutes
  assert.equal(readPlace("u", "noir", s), null);
});

test("a title that played out loses its place also when its length is not known, and never another title's", () => {
  const s = mem();
  let t = 0;
  const keep = placeKeeper("u", "noir", () => film("a"), () => t, s);
  t = 100_000;
  keep(2000, 0);
  placeKeeper("u", "noir", () => film("b"), () => t, s)(0, 0, true);
  assert.equal(readPlace("u", "noir", s)?.item.Id, "a");
  keep(0, 0, true);
  assert.equal(readPlace("u", "noir", s), null);
});

test("nothing is written before the title is known, nor for a position that is no number; a broken store reads as none", () => {
  const s = mem();
  let t = 0;
  const none = placeKeeper("u", "noir", () => null, () => t, s);
  const nan = placeKeeper("u", "noir", () => film("a"), () => t, s);
  t = 100_000;
  none(500, 6000);
  nan(NaN, 6000);
  assert.equal(s.m.size, 0);
  s.setItem("jellytip.chPlace.u.noir", "{\"pos\":5}");
  assert.equal(readPlace("u", "noir", s), null);
});

test("the saved title comes from the channel's sample, else from what its player knew", () => {
  const a = film("a");
  const place = { pos: 1320, run: 0, item: { Id: "a", Name: "old name" } };
  assert.equal(savedPlace(place, [a])?.item, a);
  assert.equal(savedPlace(place, [a])?.run, 6000);
  assert.equal(savedPlace(place, [])?.item.Name, "old name");
  assert.equal(savedPlace({ ...place, pos: 6000 }, [a]), null);
  assert.equal(savedPlace(null, [a]), null);
});

test("the line names the title only when something else is on; Resume opens it at its place, off the clock", () => {
  const p = { item: film("a"), pos: 1320, run: 6000 };
  assert.equal(savedLine(p, "a"), "22m in · 1h 18m left");
  assert.equal(savedLine(p, "b"), "Film a · 22m in · 1h 18m left");
  const episode = { Id: "e", Name: "Fog", Type: "Episode", SeriesName: "Harbour Watch", ParentIndexNumber: 1, IndexNumber: 3 } as ChanItem;
  assert.equal(savedLine({ item: episode, pos: 1320, run: 6000 }, "b"), "Harbour Watch S1 E3 · 22m in · 1h 18m left");
  const target = resumeTarget(p, [slot(film("a"), 0), slot(film("b"), 1)]);
  assert.equal(tunePath(target, "noir", true), "/play/a?start=1320&then=b&ch=noir&off=1");
  const ep = resumeTarget({ item: iptvPlaceItem("pp1:e:7", "Tidewater · S1 E2", "pp1:s:3"), pos: 90, run: 2400 }, []);
  assert.equal(tunePath(ep, "docs", true), "/iptv/play?series=pp1%3As%3A3&episode=pp1%3Ae%3A7&t=Tidewater%20%C2%B7%20S1%20E2&resume=90&ch=docs&off=1");
});

test("coming up says how many and until when", () => {
  const next = [slot(film("b"), 1), slot(film("c"), 2)];
  assert.equal(comingUp(next, false, (ms) => `${ms / 60_000}`), "Next 2 films · until 300");
  assert.equal(comingUp(next.slice(1), true, () => "2:18 am"), "Next episode · until 2:18 am");
  assert.equal(comingUp([], false, () => ""), "");
});
