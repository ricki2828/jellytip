import { test } from "node:test";
import assert from "node:assert/strict";
import { GIB, applyResult, runSummaryText, cautionText, dateText, floorShare, headline, keepKnown, nextKey, parseSpace, pendingDelayMs, reasonLine, runSequential, safestKeys, startRun, totals, toggle, type Candidate, type SpaceInfo } from "../src/lib/freeSpace.ts";

const id = (n: number) => n.toString(16).padStart(32, "0");
const raw = (n: number, over: Record<string, unknown> = {}) => ({ key: "tmdb:" + n, itemId: id(n), title: "Film " + n, year: 2001, sizeBytes: n * 1024 ** 3, resolution: "4K", hdr: null, rules: ["watched"], lastPlayed: "2024-03-03", playedDateUnknown: false, playedByUsers: 1, iptvBest: null, cautions: [], addedAt: "2025-08-24", ...over });
const SPACE = { freeGb: 14, usedGb: 3711, quotaGb: 3725, minFreeGb: 40, canRecord: false, needGb: 32 };

test("parse: sorted largest first, junk rows dropped, totals read", () => {
  const r = parseSpace(200, { space: SPACE, candidates: [raw(2), raw(9), { title: "no id", sizeBytes: 5 }, raw(5, { sizeBytes: 0 })], totals: { allBytes: 11 * 1024 ** 3, safestBytes: 0 }, other: [{ kind: "trailer_cache", bytes: 5, note: "x" }, { kind: "x", bytes: 0 }] });
  assert.equal(r.kind, "ok");
  if (r.kind !== "ok") return;
  assert.deepEqual(r.data.candidates.map((c) => c.title), ["Film 9", "Film 2"]);
  assert.equal(r.data.space.needGb, 32);
  assert.equal(r.data.other.length, 1);
});

test("parse: pending, denied, errors", () => {
  assert.equal(parseSpace(202, { pending: true }).kind, "pending");
  assert.equal(parseSpace(200, { pending: true }).kind, "pending");
  assert.equal(parseSpace(403, { error: "admin only" }).kind, "denied");
  assert.equal(parseSpace(401, {}).kind, "signedout"); // signed out is not "admins only"
  assert.deepEqual(parseSpace(503, {}), { kind: "error", status: 503 });
  assert.deepEqual(parseSpace(0, null), { kind: "error", status: 0 });
});

test("reason lines are plain words", () => {
  const p = (o: Record<string, unknown>) => {
    const r = parseSpace(200, { space: SPACE, candidates: [raw(1, o)] });
    return r.kind === "ok" ? reasonLine(r.data.candidates[0]) : "";
  };
  assert.equal(p({ rules: ["iptv"], iptvBest: { quality: "4K" }, lastPlayed: null }), "Also on IPTV at 4K");
  assert.equal(p({}), "Watched, last played 3 Mar 2024");
  assert.equal(p({ lastPlayed: null, playedDateUnknown: true }), "Watched, date unknown");
  assert.equal(p({ rules: ["iptv", "watched"], iptvBest: { quality: "1080p" } }), "Also on IPTV at 1080p · Watched, last played 3 Mar 2024");
  assert.equal(dateText("2026-12-02"), "2 Dec 2026");
  assert.equal(dateText("nope"), null);
});

test("cautions read plainly", () => {
  assert.equal(cautionText("favourite for 1 user(s)"), "Someone's favourite");
  assert.equal(cautionText("favourite for 3 user(s)"), "A favourite of 3 people");
  assert.equal(cautionText("kids or family title"), "Kids or family title");
  assert.equal(cautionText("part of collection: Alien"), "Part of the Alien collection");
});

function cands(): Candidate[] {
  const r = parseSpace(200, { space: SPACE, candidates: [raw(20, { rules: ["iptv", "watched"], iptvBest: { quality: "4K" } }), raw(10), raw(5, { rules: ["iptv"] })] });
  if (r.kind !== "ok") throw new Error("x");
  return r.data.candidates;
}

test("nothing ticked by default; safest = both rules; toggle and keepKnown", () => {
  const cs = cands();
  const s = safestKeys(cs);
  assert.deepEqual([...s], ["tmdb:20"]);
  assert.equal(toggle(new Set(), "a").has("a"), true);
  assert.equal(toggle(new Set(["a"]), "a").has("a"), false);
  assert.deepEqual([...keepKnown(new Set(["tmdb:20", "gone"]), cs)], ["tmdb:20"]);
});

test("totals: running size, projected free, enough once the need is met", () => {
  const cs = cands();
  const space = SPACE as SpaceInfo;
  const none = totals(cs, new Set(), space);
  assert.deepEqual([none.count, none.bytes, none.projectedFreeGb, none.enough], [0, 0, 14, false]);
  const one = totals(cs, new Set(["tmdb:20"]), space);
  assert.equal(one.count, 1);
  assert.equal(one.projectedFreeGb, 34);
  assert.equal(one.enough, false); // needs 32 GB, ticked 20
  const two = totals(cs, new Set(["tmdb:20", "tmdb:10"]), space);
  assert.equal(two.projectedFreeGb, 44);
  assert.equal(two.enough, false); // 30 GB of the 32 GB needed
  const three = totals(cs, new Set(["tmdb:20", "tmdb:10", "tmdb:5"]), space);
  assert.equal(three.projectedFreeGb, 49);
  assert.equal(three.enough, true);
});

test("headline and bar", () => {
  assert.equal(headline(SPACE as SpaceInfo), "14 GB free; recording needs 40 GB");
  assert.match(headline({ ...SPACE, freeGb: null } as SpaceInfo), /can't tell/);
  assert.equal(floorShare(SPACE as SpaceInfo), 0.35);
  assert.equal(floorShare(SPACE as SpaceInfo, 100), 1);
});

test("runner: strictly one at a time, in order", async () => {
  let active = 0;
  let maxActive = 0;
  const seen: string[] = [];
  const r = await runSequential(["a", "b", "c"], async (k) => {
    active++;
    maxActive = Math.max(maxActive, active);
    await new Promise((x) => setTimeout(x, 3));
    seen.push(k);
    active--;
    return { ok: true, freedBytes: 1 };
  }, () => {});
  assert.equal(maxActive, 1);
  assert.deepEqual(seen, ["a", "b", "c"]);
  assert.equal(r.phase, "done");
});

test("runner: an unexpected failure stops; the rest stay queued; 404 counts as deleted", async () => {
  const calls: string[] = [];
  const r = await runSequential(["a", "b", "c", "d"], async (k) => {
    calls.push(k);
    if (k === "a") return { ok: false, error: "gone", status: 404 };
    if (k === "b") return { ok: true, freedBytes: 5 };
    return { ok: false, error: "The server is busy.", status: 503 };
  }, () => {});
  assert.deepEqual(calls, ["a", "b", "c"]);
  assert.equal(r.rows.a.state, "deleted");
  assert.equal(r.rows.b.state, "deleted");
  assert.equal(r.rows.c.state, "failed");
  assert.equal(r.rows.c.error, "The server is busy.");
  assert.equal(r.rows.d.state, "queued");
  assert.equal(r.phase, "stopped");
  assert.equal(nextKey(r), null);
});

test("runner: a thrown call is a failure; an empty run is done; state steps are observable", async () => {
  const steps: string[] = [];
  const r = await runSequential(["x"], async () => {
    throw new Error("boom");
  }, (s) => steps.push(s.rows.x?.state ?? "-"));
  assert.equal(r.rows.x.state, "failed");
  assert.deepEqual(steps, ["queued", "deleting", "failed"]);
  assert.equal(startRun([]).phase, "done");
});

test("applyResult never touches a row it was not asked about", () => {
  const r = applyResult(startRun(["a", "b"]), "a", { ok: true, freedBytes: 1 });
  assert.equal(r.rows.b.state, "queued");
  assert.equal(r.phase, "running");
});

test("poll delay backs off and caps", () => {
  assert.deepEqual([0, 1, 2, 3, 4, 9].map(pendingDelayMs), [3000, 6000, 12000, 24000, 30000, 30000]);
});

test("a unit is a GiB everywhere: sizes in bytes are divided by 1024^3 against the server's GB", () => {
  const cs = cands(); // 20, 10, 5 GiB
  const t = totals(cs, new Set(["tmdb:20"]), SPACE as SpaceInfo);
  assert.equal(t.bytes, 20 * GIB);
  assert.equal(t.projectedFreeGb, 34);
});

test("quota unavailable: canRecord and needGb stay null, never 0", () => {
  const r = parseSpace(200, { space: { freeGb: null, usedGb: null, quotaGb: null, minFreeGb: 40, canRecord: null, needGb: null, error: "quota unavailable" }, candidates: [] });
  assert.equal(r.kind, "ok");
  if (r.kind !== "ok") return;
  assert.equal(r.data.space.canRecord, null);
  assert.equal(r.data.space.needGb, null);
  assert.equal(totals([], new Set(), r.data.space).enough, false);
});

test("runner: stop is checked before each next delete; the one in flight finishes", async () => {
  let stop = false;
  const calls: string[] = [];
  const r = await runSequential(["a", "b", "c"], async (k) => {
    calls.push(k);
    if (k === "a") stop = true; // the page is left while "a" is being deleted
    return { ok: true, freedBytes: 1 };
  }, () => {}, () => stop);
  assert.deepEqual(calls, ["a"]);
  assert.equal(r.rows.a.state, "deleted");
  assert.equal(r.rows.b.state, "queued");
  assert.equal(r.phase, "stopped");
  assert.equal(r.halted, true);
  assert.equal(nextKey(r), null);
  assert.equal(runSummaryText(1), "A delete run was stopped. 1 film was deleted.");
  assert.equal(runSummaryText(2), "A delete run was stopped. 2 films were deleted.");
});

test("runner: stop before the very first delete deletes nothing", async () => {
  const calls: string[] = [];
  const r = await runSequential(["a"], async (k) => (calls.push(k), { ok: true, freedBytes: 1 }), () => {}, () => true);
  assert.deepEqual(calls, []);
  assert.equal(r.halted, true);
});

test("last-run note: cleared on a person switch, and a run that finishes later cannot write it", async () => {
  const { createLastRun, pendingDelayMs } = await import("../src/lib/freeSpace.ts");
  const l = createLastRun();
  const t = l.begin();
  l.finish(t, { deleted: 2, halted: true });
  l.onSession();
  assert.equal(l.take(), null); // next person sees nothing
  const t2 = l.begin();
  l.onSession(); // switch while the run is still going
  l.finish(t2, { deleted: 5, halted: true }); // late finish
  assert.equal(l.take(), null);
  assert.ok(pendingDelayMs(7) <= 30_000); // the poll backs off to a cap
});
