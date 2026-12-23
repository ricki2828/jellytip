import { test } from "node:test";
import assert from "node:assert/strict";
import { createScheduler, HOLD_MS, type SchedDeps } from "../src/lib/recSchedule.ts";
import { answerText, refusedText } from "../src/lib/iptvPlay.ts";

const START = 1 + 2 * 86400; // epoch seconds, about two days after the fake clock (1000 ms)
const OK = { usedGb: 1, capGb: 50, freeGb: 80, minFreeGb: 40, canRecord: true };
const LOW = { ...OK, freeGb: 30, canRecord: false };

function deps(over: Partial<SchedDeps> & { space0?: typeof OK }) {
  let space = over.space0 ?? OK;
  let at = 1;
  let posts = 0;
  let t = 1000;
  let who = "u1";
  let list: { id: string }[] | null = [];
  const d: SchedDeps & { posts(): number; as(p: string): void; setList(l: { id: string }[] | null): void; set(s: typeof OK, bump?: boolean): void; tick(ms: number): void } = {
    space: () => space,
    spaceAt: () => at,
    refresh: async () => {
      at++; // a refresh that worked (the list is current as of now)
    },
    post: async () => {
      posts++;
      await new Promise((r) => setTimeout(r, 5));
      return { status: 201, data: { recording: { id: "r1" } } };
    },
    now: () => t,
    person: () => who,
    recs: () => list,
    posts: () => posts,
    as: (p) => (who = p),
    setList: (l) => (list = l),
    set: (s, bump = true) => ((space = s), bump && at++),
    tick: (ms) => (t += ms),
    ...over,
  };
  return d;
}

test("two concurrent calls for one programme make one POST and share the answer", async () => {
  const d = deps({});
  const s = createScheduler(d).schedule;
  const [a, b] = await Promise.all([s("p1:5", 100), s("p1:5", 100)]);
  assert.equal(d.posts(), 1);
  assert.deepEqual(a, b);
  assert.ok(a.ok);
});

test("a repeat tap right after success is held; another programme posts", async () => {
  const d = deps({});
  const s = createScheduler(d).schedule;
  await s("p1:5", 100);
  d.setList([{ id: "r1" }]); // the refreshed list shows the id the POST returned (its start is irrelevant)
  await s("p1:5", 100);
  assert.equal(d.posts(), 1);
  await s("p1:5", 200);
  assert.equal(d.posts(), 2);
});

test("a failure is not held: the next tap tries again", async () => {
  let n = 0;
  const d = deps({ post: async () => ((n++), { status: n === 1 ? 503 : 201, data: null }) });
  const s = createScheduler(d).schedule;
  assert.equal((await s("c", 1)).ok, false);
  assert.equal((await s("c", 1)).ok, true);
  assert.equal(n, 2);
});

test("a cached pause is re-checked: space freed since means we POST", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => d.set(OK);
  const r = await createScheduler(d).schedule("c", 1);
  assert.ok(r.ok);
  assert.equal(d.posts(), 1);
});

test("still paused after a fresh look: refuse with the paused wording, no POST", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => d.set(LOW as typeof OK);
  const r = await createScheduler(d).schedule("c", 1);
  assert.equal(r.ok, false);
  assert.match(r.message, /^Recording is paused/);
  assert.equal(d.posts(), 0);
});

test("the re-read failed (cache not updated): POST anyway and let the server decide", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => {}; // unreachable: at unchanged
  const r = await createScheduler(d).schedule("c", 1);
  assert.equal(d.posts(), 1);
  assert.ok(r.ok);
});

test("a refusal for space from the server shows the paused wording once the state says so", async () => {
  const d = deps({ post: async () => ({ status: 409, data: { error: "no space" } }) });
  d.refresh = async () => d.set(LOW as typeof OK);
  const r = await createScheduler(d).schedule("c", 1);
  assert.equal(r.ok, false);
  assert.match(r.message, /^Recording is paused/);
});

test("raw server text with a provider host is never shown for a refusal code", () => {
  const raw = "HTTPSConnectionPool(host='line.provider-xyz.example', port=443): Max retries exceeded (urllib3)";
  for (const code of ["provider_auth", "provider_error", "provider_unreachable", "provider_refused"]) {
    const t = answerText(502, { code, error: raw });
    assert.ok(!/provider-xyz|urllib|HTTPS/.test(t), code);
    assert.ok(t.length > 10);
  }
  assert.equal(answerText(500, { error: "Something specific." }), "Something specific.");
  assert.equal(answerText(503, null), "The server is busy.");
  assert.equal(answerText(500, { code: "unknown_code", error: "Plain server sentence." }), "Plain server sentence.");
});

test("our own server failing is not the provider's refusal", () => {
  assert.match(refusedText(503), /Jellytip's server/);
  assert.equal(refusedText(403), "The provider refused the stream.");
});

const REC = [{ id: "r1" }];

test("record, cancel, record again inside the hold: two POSTs", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(REC); // the list read after the POST shows it: SEEN
  await sch.schedule("p1:5", START);
  d.setList([]); // cancelled: the list no longer has it
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("a cancel or delete resets every hold even if the list still shows it", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  await sch.schedule("p1:5", START);
  d.setList(REC);
  sch.reset();
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("another person signing in gets their own POST for the same programme", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  await sch.schedule("p1:5", START);
  d.setList(REC);
  d.as("u2");
  d.setList(REC); // even if their list somehow matched, the hold is per person
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("a double tap while the POST is in flight is one POST; once the list shows it, a later tap is still held", async () => {
  const d = deps({});
  d.refresh = async () => d.setList(REC);
  const sch = createScheduler(d);
  const [a, b] = await Promise.all([sch.schedule("p1:5", START), sch.schedule("p1:5", START)]);
  assert.equal(d.posts(), 1);
  assert.deepEqual(a, b);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("held by id for as long as the recording is in the list, however its stored start differs", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  await sch.schedule("p1:5", START);
  d.setList(REC); // the server stored it 20 min earlier: we never compare starts
  d.tick(HOLD_MS * 10);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("the list could not be loaded: held for the window (the safer direction), then it may post", async () => {
  const d = deps({});
  d.refresh = async () => {}; // unreachable: nothing updates
  const sch = createScheduler(d);
  await sch.schedule("p1:5", START);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
  d.tick(HOLD_MS + 1);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("no id in the answer: held for the window only", async () => {
  let n = 0;
  const d = deps({ post: async () => ((n++), { status: 201, data: null }) });
  const sch = createScheduler(d);
  await sch.schedule("p1:5", START);
  await sch.schedule("p1:5", START);
  assert.equal(n, 1);
  d.tick(HOLD_MS + 1);
  await sch.schedule("p1:5", START);
  assert.equal(n, 2);
});

test("cancelled elsewhere (id gone from a fresh list): the next tap posts", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(REC);
  await sch.schedule("p1:5", START);
  d.setList([]);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("SEEN -> gone: a failed row in the list means the next tap posts (server keeps failed rows)", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList([{ id: "r1", state: "scheduled" }]);
  await sch.schedule("p1:5", START);
  d.setList([{ id: "r1", state: "failed" }]);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("SEEN stays held while it is scheduled, recording or done", async () => {
  for (const st of ["scheduled", "recording", "done"]) {
    const d = deps({});
    const sch = createScheduler(d);
    d.setList([{ id: "r1", state: st }]);
    await sch.schedule("p1:5", START);
    await sch.schedule("p1:5", START);
    assert.equal(d.posts(), 1, st);
  }
});

test("UNSEEN: a list read BEFORE the POST (id missing) does not drop the hold; a repeat tap posts nothing", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList([]); // stale in-flight GET answered with a list that predates the POST
  await sch.schedule("p1:5", START);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("UNSEEN -> SEEN -> gone: seen once, then a LATER list lacks it, so the next tap posts", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList([]);
  await sch.schedule("p1:5", START);
  d.setList(REC);
  await sch.schedule("p1:5", START); // seen now
  assert.equal(d.posts(), 1);
  d.setList([]);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("SEEN: a held tap looks once more first; cancelled on another device, the fresh list drops the hold", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(REC);
  await sch.schedule("p1:5", START);
  d.refresh = async () => {
    d.setList([]); // the fresh look shows it gone
  };
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("SEEN: the fresh look fails, the hold stays", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(REC);
  await sch.schedule("p1:5", START);
  d.refresh = async () => {
    throw new Error("down");
  };
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("cap: a scheduled row two days ahead is still held after 7 h (live in the list beats the cap): one POST", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList([{ id: "r1", state: "scheduled" }]);
  await sch.schedule("p1:5", START);
  d.tick(7 * 3600_000);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("cap: with no live row (list unknown) an entry is gone after the window anyway", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(null);
  await sch.schedule("p1:5", START);
  d.tick(7 * 3600_000);
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 2);
});

test("a person switch during the fresh look: no POST under the old key", async () => {
  const d = deps({});
  const sch = createScheduler(d);
  d.setList(REC);
  await sch.schedule("p1:5", START);
  d.refresh = async () => {
    d.as("u2");
    d.setList([]);
  };
  await sch.schedule("p1:5", START);
  assert.equal(d.posts(), 1);
});

test("a game with no guide programme passes its own times on; a guide programme passes none", async () => {
  const got: unknown[] = [];
  const d = deps({ post: async (...a: unknown[]) => (got.push(a), { status: 201, data: { recording: { id: "r1" } } }) });
  const s = createScheduler(d).schedule;
  await s("p1:5", 100, { stop: 200, title: "Cal Poly v UNLV" });
  await s("p1:6", 100);
  assert.deepEqual(got, [["p1:5", 100, { stop: 200, title: "Cal Poly v UNLV" }], ["p1:6", 100, undefined]]);
});
