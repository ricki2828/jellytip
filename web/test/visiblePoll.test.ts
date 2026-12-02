import { test } from "node:test";
import assert from "node:assert/strict";
import { startVisiblePoll, type VisibleEnv } from "../src/lib/visiblePoll.ts";

function rig() {
  let hidden = false;
  let tick: (() => void) | null = null;
  const vis: Array<() => void> = [];
  const env: VisibleEnv = {
    hidden: () => hidden,
    setInterval: (fn) => ((tick = fn), 1),
    clearInterval: () => (tick = null),
    onVisible: (cb) => (vis.push(cb), () => vis.splice(vis.indexOf(cb), 1)),
  };
  return { env, tick: () => tick?.(), setHidden: (h: boolean) => (hidden = h), show: () => vis.slice().forEach((c) => c()), live: () => tick !== null, listeners: () => vis.length };
}

test("polls while visible, skips while hidden, one catch-up on return", () => {
  const r = rig();
  let n = 0;
  const stop = startVisiblePoll(() => n++, 1000, r.env);
  r.tick(); r.tick();
  assert.equal(n, 2);
  r.setHidden(true);
  r.tick(); r.tick(); r.tick();
  assert.equal(n, 2);
  r.setHidden(false);
  r.show();
  assert.equal(n, 3); // exactly one catch-up
  r.show();
  assert.equal(n, 3); // nothing was missed since
  stop();
});

test("no catch-up when no tick was missed; stop releases timer and listener", () => {
  const r = rig();
  let n = 0;
  const stop = startVisiblePoll(() => n++, 1000, r.env);
  r.setHidden(true); r.setHidden(false); r.show();
  assert.equal(n, 0);
  stop();
  assert.equal(r.live(), false);
  assert.equal(r.listeners(), 0);
});
