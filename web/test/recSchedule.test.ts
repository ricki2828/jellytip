import { test } from "node:test";
import assert from "node:assert/strict";
import { createScheduler, HOLD_MS, type SchedDeps } from "../src/lib/recSchedule.ts";
import { answerText, refusedText } from "../src/lib/iptvPlay.ts";

const OK = { usedGb: 1, capGb: 50, freeGb: 80, minFreeGb: 40, canRecord: true };
const LOW = { ...OK, freeGb: 30, canRecord: false };

function deps(over: Partial<SchedDeps> & { space0?: typeof OK }) {
  let space = over.space0 ?? OK;
  let at = 1;
  let posts = 0;
  let t = 1000;
  const d: SchedDeps & { posts(): number; set(s: typeof OK, bump?: boolean): void; tick(ms: number): void } = {
    space: () => space,
    spaceAt: () => at,
    refresh: async () => {},
    post: async () => {
      posts++;
      await new Promise((r) => setTimeout(r, 5));
      return { status: 201, data: null };
    },
    now: () => t,
    posts: () => posts,
    set: (s, bump = true) => ((space = s), bump && at++),
    tick: (ms) => (t += ms),
    ...over,
  };
  return d;
}

test("two concurrent calls for one programme make one POST and share the answer", async () => {
  const d = deps({});
  const s = createScheduler(d);
  const [a, b] = await Promise.all([s("p1:5", 100), s("p1:5", 100)]);
  assert.equal(d.posts(), 1);
  assert.deepEqual(a, b);
  assert.ok(a.ok);
});

test("a repeat tap right after success is held; after the hold or for another programme it posts", async () => {
  const d = deps({});
  const s = createScheduler(d);
  await s("p1:5", 100);
  await s("p1:5", 100);
  assert.equal(d.posts(), 1);
  await s("p1:5", 200);
  assert.equal(d.posts(), 2);
  d.tick(HOLD_MS + 1);
  await s("p1:5", 100);
  assert.equal(d.posts(), 3);
});

test("a failure is not held: the next tap tries again", async () => {
  let n = 0;
  const d = deps({ post: async () => ((n++), { status: n === 1 ? 503 : 201, data: null }) });
  const s = createScheduler(d);
  assert.equal((await s("c", 1)).ok, false);
  assert.equal((await s("c", 1)).ok, true);
  assert.equal(n, 2);
});

test("a cached pause is re-checked: space freed since means we POST", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => d.set(OK);
  const r = await createScheduler(d)("c", 1);
  assert.ok(r.ok);
  assert.equal(d.posts(), 1);
});

test("still paused after a fresh look: refuse with the paused wording, no POST", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => d.set(LOW as typeof OK);
  const r = await createScheduler(d)("c", 1);
  assert.equal(r.ok, false);
  assert.match(r.message, /^Recording is paused/);
  assert.equal(d.posts(), 0);
});

test("the re-read failed (cache not updated): POST anyway and let the server decide", async () => {
  const d = deps({ space0: LOW as typeof OK });
  d.refresh = async () => {}; // unreachable: at unchanged
  const r = await createScheduler(d)("c", 1);
  assert.equal(d.posts(), 1);
  assert.ok(r.ok);
});

test("a refusal for space from the server shows the paused wording once the state says so", async () => {
  const d = deps({ post: async () => ({ status: 409, data: { error: "no space" } }) });
  d.refresh = async () => d.set(LOW as typeof OK);
  const r = await createScheduler(d)("c", 1);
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
