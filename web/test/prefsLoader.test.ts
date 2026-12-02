import { test } from "node:test";
import assert from "node:assert/strict";
import { createLoader, type LoaderEnv } from "../src/lib/prefsLoader.ts";
import { backoffMs, classifyStatus } from "../src/lib/retry.ts";

function rig(answers: Array<number | "pending">, signedIn = true) {
  let t = 0;
  const timers: Array<{ id: number; at: number; fn: () => void }> = [];
  let nextId = 1;
  let hidden = false;
  const visCbs: Array<() => void> = [];
  const env: LoaderEnv = {
    now: () => t,
    setTimer: (fn, ms) => {
      const id = nextId++;
      timers.push({ id, at: t + ms, fn });
      return id;
    },
    clearTimer: (id) => {
      const i = timers.findIndex((x) => x.id === id);
      if (i >= 0) timers.splice(i, 1);
    },
    hidden: () => hidden,
    onVisible: (cb) => {
      visCbs.push(cb);
      return () => visCbs.splice(visCbs.indexOf(cb), 1);
    },
  };
  const calls: number[] = [];
  const log = { ok: 0, missing: 0, retry: 0 };
  const pend: Array<(s: number) => void> = [];
  const loader = createLoader({
    ask: () => {
      const a = answers[Math.min(calls.length, answers.length - 1)];
      calls.push(1);
      return a === "pending" ? new Promise((r) => pend.push((s) => r({ status: s, data: {} }))) : Promise.resolve({ status: a, data: {} });
    },
    classify: classifyStatus,
    onOk: () => log.ok++,
    onMissing: () => log.missing++,
    onRetry: () => log.retry++,
    signedIn: () => signedIn,
    backoff: backoffMs,
    env,
  });
  const advance = (ms: number) => {
    t += ms;
    for (const x of [...timers].filter((x) => x.at <= t)) {
      timers.splice(timers.indexOf(x), 1);
      x.fn();
    }
  };
  return { loader, calls, log, timers, advance, setHidden: (h: boolean) => (hidden = h), visCbs, pend };
}
const tick = () => new Promise((r) => setTimeout(r, 0));

test("two parallel load() calls make one request; a resolved 200 is never refetched", async () => {
  const r = rig([200]);
  await Promise.all([r.loader.load(), r.loader.load()]);
  await r.loader.load();
  await r.loader.load();
  assert.equal(r.calls.length, 1);
  assert.equal(r.log.ok, 1);
});

test("N parallel callers during a failure: one request, one retry timer, failures counted once", async () => {
  const r = rig([503, 200]);
  await Promise.all(Array.from({ length: 25 }, () => r.loader.load()));
  assert.equal(r.calls.length, 1);
  assert.equal(r.timers.length, 1);
  assert.equal(r.loader.failures(), 1);
  assert.equal(r.log.retry, 1);
  // while backing off, render-time calls ask nothing
  await r.loader.load();
  assert.equal(r.calls.length, 1);
  r.advance(5000);
  await tick();
  assert.equal(r.calls.length, 2);
  assert.equal(r.log.ok, 1);
  assert.equal(r.loader.failures(), 0);
});

test("repeated failures double the wait; 404 is final and not retried", async () => {
  const r = rig([503, 503, 404]);
  await r.loader.load();
  r.advance(5000);
  await tick();
  assert.equal(r.loader.failures(), 2);
  assert.equal(r.timers[0].at - 5000, 10000);
  r.advance(10000);
  await tick();
  assert.equal(r.log.missing, 1);
  assert.equal(r.timers.length, 0);
});

test("a hidden tab waits for visibility with a single listener", async () => {
  const r = rig([503, 200]);
  r.setHidden(true);
  await r.loader.load();
  r.advance(5000);
  assert.equal(r.visCbs.length, 1);
  r.advance(60_000);
  assert.equal(r.visCbs.length, 1);
  r.setHidden(false);
  r.visCbs[0]();
  await tick();
  assert.equal(r.calls.length, 2);
});

test("reset drops an in-flight answer and the pending retry (another user)", async () => {
  const r = rig(["pending"]);
  const p = r.loader.load();
  r.loader.reset();
  r.pend[0](200);
  await p;
  assert.equal(r.log.ok, 0);
  const f = rig([503]);
  await f.loader.load();
  f.loader.reset();
  assert.equal(f.timers.length, 0);
});

test("signed out: a failure schedules nothing", async () => {
  const r = rig([401], false);
  await r.loader.load();
  assert.equal(r.timers.length, 0);
});

test("reload asks again even after a resolved answer", async () => {
  const r = rig([200]);
  await r.loader.load();
  await r.loader.reload();
  assert.equal(r.calls.length, 2);
});
