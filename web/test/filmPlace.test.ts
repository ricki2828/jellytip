// An IPTV film must start at its saved place: the player saves over it, so a start at 0:00 on a guess loses it.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { episodePath, filmPath, savedPlace, type AskPlace } from "../src/lib/filmPlace.ts";
import { findEpisodeCopy } from "../src/lib/streamCopies.ts";

const answer = (progress: unknown, status = 200): AskPlace => async () => ({ status, data: status === 200 ? { progress } : null }) as Awaited<ReturnType<AskPlace>>;
const ID = "p1:m:949";
const PLAYER = "/iptv/play?vod=p1%3Am%3A949&t=Night%20Harbour";
const PAGE = "/iptv/item?id=p1%3Am%3A949";

test("plays from the saved place", async () => {
  assert.equal(await filmPath(ID, "Night Harbour", answer({ position: 3120.7, duration: 7800, played: false })), `${PLAYER}&resume=3120`);
});

test("the server's own 'nothing saved', or watched to the end, plays from the start", async () => {
  assert.equal(await filmPath(ID, "Night Harbour", answer(null)), PLAYER);
  assert.equal(await filmPath(ID, "Night Harbour", answer({ position: 7700, duration: 7800, played: true })), PLAYER);
});

test("a place that can't be read opens the film's page, never the player", async () => {
  for (const status of [0, 401, 404, 500, 502, 503]) assert.equal(await filmPath(ID, "Night Harbour", answer(null, status)), PAGE, `HTTP ${status}`);
  assert.equal(await filmPath(ID, "Night Harbour", async () => ({ status: 200, data: null })), PAGE, "an empty answer");
  assert.equal(await filmPath(ID, "Night Harbour", () => Promise.reject(new Error("offline"))), PAGE, "a failed request");
  assert.equal(await filmPath(ID, "Night Harbour", () => new Promise(() => undefined), 20), PAGE, "no answer in time");
});

test("a saved place of 0 is not the same as one that can't be read", async () => {
  assert.equal(await savedPlace(ID, answer(null)), 0);
  assert.equal(await savedPlace(ID, answer(null, 503)), null);
});

test("an episode plays from its own saved place, or opens the series' page", async () => {
  const show = (progress: unknown): AskPlace => async () => ({ status: 200, data: { progress: { position: 50, duration: 60, played: false }, seasons: [{ episodes: [{ id: "p1:e:7", progress }] }] } }) as Awaited<ReturnType<AskPlace>>;
  const player = "/iptv/play?series=p1%3As%3A4&episode=p1%3Ae%3A7&t=Show";
  const play = (ask: AskPlace, ep = "p1:e:7") => episodePath("p1:s:4", ep, "Show", ask);
  assert.equal(await play(show({ position: 900, duration: 2800, played: false })), `${player}&resume=900`);
  assert.equal(await play(show(null)), player);
  assert.equal(await play(show(null), "p1:e:8"), "/iptv/item?id=p1%3As%3A4", "an episode the answer does not have");
  assert.equal(await play(answer(null, 503)), "/iptv/item?id=p1%3As%3A4");
});

test("an episode found on another copy brings that copy's own place", () => {
  const seasons = [{ season: 1, episodes: [{ id: "b:e:2", episode: 2, progress: { position: 900, duration: 2800, played: false } }] }];
  assert.deepEqual(findEpisodeCopy({ season: 1, episode: 2 }, seasons)?.progress, { position: 900, duration: 2800, played: false });
});

// Every file that makes a player link of any kind, with why it is safe. A new file fails here until it is added. It sees files, not
// lines: it does not prove that a listed file still asks for the place.
const MAY_LINK: Record<string, string> = {
  "lib/filmPlace.ts": "asks for the saved place first",
  "lib/journeysV1.ts": "tells whether a step can play; journeyPlay asks for the place before it plays",
  "lib/continue.ts": "Continue Watching: the entry is the saved place",
  "lib/iptvNext.ts": "the next episode, with its place",
  "lib/iptvPlay.ts": "builds the link it is given",
  "lib/channels.ts": "a personal channel follows its clock, and the player saves nothing there",
  "lib/gameCentre.ts": "live, catch-up, and a recording from the start (the button says so)",
  "lib/sportBoard.ts": "catch-up",
  "components/GameSheet.tsx": "a recording from the start (the button says so)",
  "components/RecordingsRow.tsx": "a recording, with its place",
  "screens/Player.tsx": "the next episode, with its place",
  "screens/searchPlay.ts": "the new Search (its own branch) asks for the place first",
  "screens/iptv/IptvDetails.tsx": "the page has the title's own answer, and asks for another copy's place",
  "screens/iptv/IptvPlayer.tsx": "live and catch-up",
  "screens/iptv/LiveTv.tsx": "live and catch-up",
  "screens/iptv/Recordings.tsx": "a recording, with its place",
  "lib/heroRest.ts": "only looks for such a link",
};
test("no other file makes a player link", () => {
  const src = new URL("../src/", import.meta.url);
  const files = (readdirSync(src, { recursive: true }) as string[]).filter((f) => /\.tsx?$/.test(f));
  const code = (f: string) => readFileSync(new URL(f, src), "utf8").replace(/^\s*(\/\/|\*|\/\*).*$/gm, "");
  const found = files.filter((f) => /\btargetPath\(|[`"']#?\/iptv\/play\b/.test(code(f))).sort();
  assert.ok(found.includes("lib/filmPlace.ts"), "the search itself still finds links");
  assert.deepEqual(found.filter((f) => !(f in MAY_LINK)), []);
});
