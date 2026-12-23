// The store itself (api/sportBoard.ts), with React's effects run by hand and the server's answers held until the test lets them go.
import test from "node:test";
import assert from "node:assert/strict";
import { registerHooks } from "node:module";

const asks: { path: string; answer: (status: number, data: unknown) => void }[] = [];
const effects: (() => void)[] = [];
Object.assign(globalThis, {
  __asks: asks,
  __effects: effects,
  window: Object.assign(new EventTarget(), { setTimeout: (fn: () => void, ms: number) => (ms < 50 ? setTimeout(fn, ms) : 0), // a minute never passes here
    clearTimeout: () => undefined, setInterval: () => 0, clearInterval: () => undefined }),
  document: Object.assign(new EventTarget(), { hidden: false }),
  localStorage: { getItem: () => null, setItem: () => undefined },
});
const stub: Record<string, string> = {
  react: "export const useState = (v) => [typeof v === 'function' ? v() : v, () => {}]; export const useMemo = (f) => f(); export const useEffect = (f) => { const off = f(); if (off) globalThis.__effects.push(off); };",
  "./iptv": "export const hasLiveTv = async () => true; export const iptvGet = (path) => new Promise((ok) => globalThis.__asks.push({ path, answer: (status, data) => ok({ status, data }) }));",
  "../lib/startup": "export const afterStartup = async () => {};",
  "../lib/recap": "export const deviceZone = () => 'Asia/Singapore';",
  "./sportTaste": "export const MUTED_EVENT = 'jellytip-sport-muted';",
};
registerHooks({
  resolve(name, ctx, next) {
    if (ctx.parentURL?.endsWith("/api/sportBoard.ts")) {
      if (stub[name]) return { url: `data:text/javascript,${encodeURIComponent(stub[name])}`, shortCircuit: true };
      if (name.startsWith(".")) return next(`${name}.ts`, ctx);
    }
    return next(name, ctx);
  },
});
const store = await import("../src/api/sportBoard.ts");
/** Lets every short timer and promise already under way finish. Rounds, not one fixed wait: on a busy machine 5 ms can pass before a chain's first step. */
const settle = async () => {
  for (let i = 0; i < 10; i++) await new Promise((r) => setTimeout(r, 2));
};
/** Waits for something that must happen, however busy the computer is (a fixed 5 ms was too short there); fails if it never does. */
const until = async (what: string, ok: () => boolean) => {
  const end = Date.now() + 5000;
  while (!ok()) {
    assert.ok(Date.now() < end, `never happened: ${what}`);
    await settle();
  }
};
const asked = (n: number) => until(`${n} question(s) asked`, () => asks.length >= n);
/** The answer is in the store; then a moment more, so a question it wrongly sets off would be seen. */
const landed = async () => {
  await until("the answer landed", () => store.useBoardView().board !== null);
  await settle();
};
const now = Math.floor(Date.now() / 1000);
const sec = { total: 0, items: [], groups: [] };
const short = { now, updatedAt: now, row: [], live: { total: 3 } };
const whole = { ...short, live: { ...sec, total: 3 }, later: sec, week: sec, replays: sec };
/** A fresh person with nothing asked yet. */
const reset = () => {
  for (const off of effects.splice(0)) off();
  window.dispatchEvent(new Event("jellytip-session"));
  asks.length = 0;
};

test("the Sport page opened while Home's first answer is still out gets the whole board right after it", async () => {
  reset();
  store.useBoardMode(true);
  await asked(1);
  assert.equal(asks.length, 1);
  assert.match(asks[0]!.path, /view=home/);
  store.useBoardMode(false);
  await settle();
  asks[0]!.answer(200, short);
  await asked(2);
  assert.equal(asks.length, 2); // no minute of "Loading…"
  assert.doesNotMatch(asks[1]!.path, /view=home/);
  asks[1]!.answer(200, whole);
  await until("the whole board landed", () => store.useBoardView(true).board?.full === true);
  await settle();
  assert.equal(asks.length, 2);
  assert.equal(store.useBoardView(true).board?.full, true);
});

test("a server that sends the whole board to Home is not asked twice; Home alone never asks for it", async () => {
  reset();
  store.useBoardMode(true);
  await asked(1);
  store.useBoardMode(false);
  asks[0]!.answer(200, whole);
  await landed();
  assert.equal(asks.length, 1);
  reset();
  store.useBoardMode(true);
  await asked(1);
  asks[0]!.answer(200, short);
  await landed();
  assert.equal(asks.length, 1);
});

test("a short answer to the page's own question is not asked again at once", async () => {
  reset();
  store.useBoardMode(false);
  await asked(1);
  assert.doesNotMatch(asks[0]!.path, /view=home/);
  asks[0]!.answer(200, short);
  await landed();
  assert.equal(asks.length, 1);
});
