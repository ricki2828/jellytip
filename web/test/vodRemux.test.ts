import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { planSeek, progressFor, rangesOf, remuxOffset, toTimeline, heldAfterTick, reportPoint, keepHold, resumeFrom, mediaErrorText, wantsRepackage } from "../src/lib/vodRemux.ts";
import { playQuery } from "../src/lib/iptvPlay.ts";

test("offset only for a remux answer", () => {
  assert.equal(remuxOffset({ remux: true, startAt: 754 }), 754);
  assert.equal(remuxOffset({ remux: true }), 0);
  assert.equal(remuxOffset({ startAt: 90 }), 0);
  assert.equal(remuxOffset(null), 0);
});

test("timeline = element time + offset", () => {
  assert.equal(toTimeline(12.5, 600), 612.5);
  assert.equal(toTimeline(-1, 0), 0);
});

test("seek inside the buffer is local, element time = target - offset", () => {
  assert.deepEqual(planSeek(640, 600, [[0, 120]], 7200), { kind: "local", t: 40 });
});

test("seek outside the buffer, before the stream began, or past it reloads from the target", () => {
  assert.deepEqual(planSeek(900, 600, [[0, 120]], 7200), { kind: "reload", start: 900 });
  assert.deepEqual(planSeek(300, 600, [[0, 120]], 7200), { kind: "reload", start: 300 });
  assert.deepEqual(planSeek(720, 600, [[0, 120]], 7200), { kind: "reload", start: 720 }); // last second of the buffer is not trusted
});

test("seek clamps to the title and never goes negative", () => {
  assert.deepEqual(planSeek(9999, 0, [], 7200), { kind: "reload", start: 7199 });
  assert.deepEqual(planSeek(-30, 0, [], 7200), { kind: "reload", start: 0 });
  assert.deepEqual(planSeek(10, 0, [], 0), { kind: "reload", start: 10 });
});

test("rangesOf reads TimeRanges", () => {
  const r = { length: 2, start: (i: number) => [0, 50][i], end: (i: number) => [10, 80][i] };
  assert.deepEqual(rangesOf(r), [[0, 10], [50, 80]]);
});

test("progress: remux saves title position and provider length, not the fragment", () => {
  assert.deepEqual(progressFor(30, 600, Infinity, 7200, true), { pos: 630, dur: 7200 });
  assert.deepEqual(progressFor(30, 600, 45, 7200, true), { pos: 630, dur: 7200 });
  assert.deepEqual(progressFor(30, 0, 7195, 7200, false), { pos: 30, dur: 7195 });
  assert.deepEqual(progressFor(30, 0, NaN, 7200, false), { pos: 30, dur: 7200 });
});

test("resume then seek: offsets compose across reloads", () => {
  // resume at 600 -> stream begins at 600; viewer is 100 s in; seeks +30 min -> reload at 2500 -> 0 s in -> 2500
  let off = 600;
  assert.equal(toTimeline(100, off), 700);
  const plan = planSeek(toTimeline(100, off) + 1800, off, [[0, 130]], 7200);
  assert.deepEqual(plan, { kind: "reload", start: 2500 });
  off = plan.kind === "reload" ? plan.start : off;
  assert.equal(toTimeline(0, off), 2500);
});

test("playQuery: films and episodes ask for compat=web and carry the start", () => {
  const f = new URLSearchParams(playQuery({ vod: "abc12345:m:9" }, "web-x").split("?")[1]);
  assert.equal(f.get("compat"), "web");
  assert.equal(f.has("start"), false);
  const e = new URLSearchParams(playQuery({ series: "a:s:1", episode: "a:e:2" }, "web-x", "ts", false, 754.9).split("?")[1]);
  assert.equal(e.get("compat"), "web");
  assert.equal(e.get("start"), "754");
  const n = new URLSearchParams(playQuery({ vod: "a:m:9" }, "d", "ts", true, 50).split("?")[1]);
  assert.equal(n.has("compat"), false); // the TV/phone plays AC-3 natively
  assert.equal(n.has("start"), false);
});

import { initialRecovery, step } from "../src/lib/streamRecovery.ts";

test("recovery on a remux resumes at the title position (element time + offset), not the element time", () => {
  const off = 600;
  const pos = toTimeline(42, off); // 42 s into a stream that began at 600
  const r = step(initialRecovery(false), { t: "stall", pos, canHls: false });
  const open = r.effects.find((f) => f.do === "open");
  assert.ok(!open || (open as { resumeAt: number | null }).resumeAt === 642 || r.state.resumeAt === 642);
  assert.equal(r.state.resumeAt, 642);
  const raw = step(initialRecovery(false), { t: "stall", pos: 42, canHls: false });
  assert.equal(raw.state.resumeAt, 42); // what the bug did
});

test("a released remux stream's reset clock never reports a rewound position", () => {
  // held at release: offset 900 + clock 120 = 1020; the released element reads 0, so the live point is the old offset
  const live = progressFor(0, 900, NaN, 3000, true);
  assert.deepEqual(live, { pos: 900, dur: 3000 });
  assert.deepEqual(reportPoint(live, { pos: 1020, dur: 3000 }), { pos: 1020, dur: 3000 });
  assert.deepEqual(reportPoint(live, null), live); // nothing held: the clock is the position
});

test("while held, a report is max(held, live)", () => {
  const h = { pos: 1020, dur: 3000 };
  assert.deepEqual(reportPoint({ pos: 900, dur: 3000 }, h), h);
  assert.deepEqual(reportPoint({ pos: 1100, dur: 3000 }, h), { pos: 1100, dur: 3000 });
});

test("the hold ends only when the real position has reached it (5 s slack), not on any tick", () => {
  const h = { pos: 1020, dur: 3000 };
  assert.equal(heldAfterTick(h, 0.4), h); // a reopen from 0 ticking
  assert.equal(heldAfterTick(h, 30), h); // 30 s into a stream restarted at 0
  assert.equal(heldAfterTick(h, 1014), h);
  assert.equal(heldAfterTick(h, 1015), null);
  assert.equal(heldAfterTick(null, 5), null);
});

test("a new hold keeps the larger one", () => {
  const good = { pos: 1020, dur: 3000 };
  assert.equal(keepHold(good, { pos: 0, dur: 3000 }), good); // reopen that never played
  assert.equal(keepHold(good, { pos: 900, dur: 3000 }), good);
  assert.deepEqual(keepHold(good, { pos: 1200, dur: 3000 }), { pos: 1200, dur: 3000 });
  assert.deepEqual(keepHold(null, { pos: 0, dur: 3000 }), { pos: 0, dur: 3000 });
});

test("every reopen resumes from the hold when it is past 5 s", () => {
  assert.equal(resumeFrom({ pos: 1020.7, dur: 3000 }, 0), 1020);
  assert.equal(resumeFrom({ pos: 3, dur: 3000 }, 0), 0);
  assert.equal(resumeFrom({ pos: 3, dur: 3000 }, 40), 40);
  assert.equal(resumeFrom(null, 40), 40);
});

test("a converted film without a length keeps its place through a release", () => {
  const p = progressFor(300, 600, NaN, 0, true);
  assert.deepEqual(p, { pos: 900, dur: 0 });
  assert.deepEqual(reportPoint({ pos: 600, dur: 0 }, p), p); // reopened: the clock reads its base again
  assert.deepEqual(reportPoint({ pos: 600, dur: 3000 }, p), { pos: 900, dur: 3000 });
});

test("both reports of the player send a converted film's place without a length", () => {
  const page = readFileSync(new URL("../src/screens/iptv/IptvPlayer.tsx", import.meta.url), "utf8");
  assert.match(page, /if \(!key \|\| !v \|\| !\(dur > 0 \|\| rm\)/);
  assert.match(page, /skip: growRef\.current \|\| !!channelId \|\| !\(dur > 0 \|\| rm\)/);
});

test("a refused film or episode file asks for the repackaged stream once", () => {
  const refused = { title: true, remux: false, asked: false, played: false, mime: "video/x-matroska", status: 200, mediaError: 4 };
  assert.equal(wantsRepackage(refused), true);
  assert.equal(wantsRepackage({ ...refused, status: 206 }), true);
  assert.equal(wantsRepackage({ ...refused, title: false }), false); // live, catch-up, a recording
  assert.equal(wantsRepackage({ ...refused, remux: true }), false); // that was the repackaged one
  assert.equal(wantsRepackage({ ...refused, asked: true }), false);
  assert.equal(wantsRepackage({ ...refused, played: true }), false); // it can play the file: something else went wrong
  for (const mime of ["video/mp4", "", null, undefined]) assert.equal(wantsRepackage({ ...refused, mime }), false, `type ${mime}`);
  for (const status of [0, 403, 404, 409, 410, 502]) assert.equal(wantsRepackage({ ...refused, status }), false, `status ${status}`);
  for (const mediaError of [null, undefined, 1, 2, 3]) assert.equal(wantsRepackage({ ...refused, mediaError }), false, `error ${mediaError}`);
});

test("playQuery: remux=1 only when asked, with the start, never for the phone's player or live TV", () => {
  const q = (...a: Parameters<typeof playQuery>) => new URLSearchParams(playQuery(...a).split("?")[1]);
  const ep = { series: "a:s:1", episode: "a:e:2" };
  assert.equal(q(ep, "d").get("remux"), null);
  const r = q(ep, "d", "ts", false, 754.9, true);
  assert.deepEqual([r.get("remux"), r.get("start"), r.get("compat")], ["1", "754", "web"]);
  assert.equal(q(ep, "d", "ts", true, 0, true).get("remux"), null);
  assert.equal(q({ channel: "a:7" }, "d", "ts", false, 0, true).get("remux"), null);
});

test("mediaErrorText: the browser's words without a link", () => {
  assert.equal(mediaErrorText("DEMUXER_ERROR_COULD_NOT_OPEN: FFmpegDemuxer: open context failed"), "DEMUXER_ERROR_COULD_NOT_OPEN: FFmpegDemuxer: open context failed");
  assert.equal(mediaErrorText("Failed to init decoder for https://host.example/v1/iptv/s/abc.mkv now"), "Failed to init decoder for <link> now");
  assert.equal(mediaErrorText("bad v1/iptv/s/abc.mkv"), "bad <link>");
  assert.equal(mediaErrorText("x".repeat(400))?.length, 160);
  for (const m of ["", " ", null, undefined]) assert.equal(mediaErrorText(m), null);
});
