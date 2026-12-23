// An IPTV film must start at its saved place: the player saves over it, so a start at 0:00 on a guess loses it.
import { test } from "node:test";
import assert from "node:assert/strict";
import { filmPath, savedPlace, type AskPlace } from "../src/lib/filmPlace.ts";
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

test("an episode found on another copy brings that copy's own place", () => {
  const seasons = [{ season: 1, episodes: [{ id: "b:e:2", episode: 2, progress: { position: 900, duration: 2800, played: false } }] }];
  assert.deepEqual(findEpisodeCopy({ season: 1, episode: 2 }, seasons)?.progress, { position: 900, duration: 2800, played: false });
});
