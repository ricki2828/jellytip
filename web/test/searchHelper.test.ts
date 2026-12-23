// The helper is the only door to the chat service: nothing is sent before it is tapped. One recorded call stands in for every route.
import { test } from "node:test";
import assert from "node:assert/strict";
import { parseSearch } from "../src/lib/search.ts";
import { parseIntent } from "../src/lib/searchIntent.ts";
import { toPage } from "../src/lib/searchPage.ts";
import { makeAsk, nothingFound, SearchRun } from "../src/lib/searchRun.ts";
import { SearchHelper } from "../src/lib/searchHelper.ts";

const flush = async () => {
  for (let i = 0; i < 30; i++) await Promise.resolve();
};
const reply = (rev: number, x: object = {}) => ({ v: 1, rev, mode: "llm", reply: "Slow films at sea", chips: [], cards: [{ kind: "film", source: "iptv", iptvId: "p1:m:1", title: "Low Tide" }], notes: [], sources: ["iptv"], matched: 1, partial: false, ...x });

function setup(chat: (n: number, rev: number) => { status: number; data: unknown } | Promise<{ status: number; data: unknown }> = (_n, rev) => ({ status: 200, data: reply(rev) })) {
  const calls: { path: string; body: unknown }[] = [];
  let n = 0;
  // a search that finds nothing and, like today's server, says "ask the chat this"
  const search = { status: 200, data: { q: "zzqx", parsed: { text: "zzqx", filters: {} }, groups: [], results: [], escalate: { to: "ask", q: "zzqx" } } };
  const call = async (_m: string, path: string, body: unknown) => {
    calls.push({ path, body });
    return path.startsWith("v1/search") ? search : chat(++n, (body as { rev: number }).rev);
  };
  const run = new SearchRun({ ask: makeAsk(call, parseSearch), toPage: (r, w) => toPage(r, w, parseIntent(w), true), fallback: async () => assert.fail("no fallback"), onChange: () => undefined });
  const helper = new SearchHelper(call, () => undefined);
  return { run, helper, calls, chats: () => calls.filter((c) => !c.path.startsWith("v1/search")) };
}

test("nothing reaches the chat service before the tap: not while typing, not after a rest, not on zero results", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const { run, helper, calls, chats } = setup();
  run.setWords("something slow and tense at sea");
  for (let i = 0; i < 20; i++) {
    t.mock.timers.tick(1000);
    await flush();
  }
  assert.equal(nothingFound(run.state), true);
  assert.equal(calls.length, 2);
  assert.deepEqual(chats(), []);
  helper.tap(run.state.words);
  await flush();
  assert.deepEqual(chats().map((c) => c.path), ["v1/ask/chat"], "one turn, no warm-up");
  assert.equal((chats()[0].body as { text: string }).text, "something slow and tense at sea");
  assert.equal(helper.state.chat.cards.length, 1);
  assert.equal(nothingFound(run.state), true, "the search is as it was");
});

test("with an empty box the tap only opens the line to describe it", async () => {
  const { helper, chats } = setup();
  helper.tap("");
  await flush();
  assert.equal(helper.state.open, true);
  assert.deepEqual(chats(), []);
  assert.equal(helper.describe("  a slow thriller at sea "), true);
  await flush();
  assert.equal(chats().length, 1);
  helper.tap("again"); // open already
  await flush();
  assert.equal(chats().length, 1);
});

test("a closed helper takes nothing", async () => {
  const { helper, chats } = setup();
  assert.equal(helper.describe("a slow thriller"), false);
  await flush();
  assert.deepEqual(chats(), []);
});

test("the way back: closed and empty, and an answer still on its way is dropped", async () => {
  let ok!: (r: { status: number; data: unknown }) => void;
  const { helper } = setup(() => new Promise((r) => (ok = r)));
  helper.tap("storm");
  await flush();
  assert.ok(helper.state.chat.pending);
  assert.equal(helper.describe("another"), false, "one turn at a time");
  helper.close();
  ok({ status: 200, data: reply(1) });
  await flush();
  assert.deepEqual([helper.state.open, helper.state.chat.cards.length, helper.state.chat.pending, helper.state.chat.turns.length], [false, 0, null, 0]);
});

test("chat switched off on the server: the row goes away and stays away", async () => {
  const { helper, chats } = setup(() => ({ status: 404, data: null }));
  helper.tap("storm");
  await flush();
  assert.deepEqual([helper.state.open, helper.state.off], [false, true]);
  helper.tap("storm");
  await flush();
  assert.equal(chats().length, 1);
});

test("a failed turn can be sent again; busy is tried again by itself", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const { helper, chats } = setup((n, rev) => (n === 1 ? { status: 500, data: null } : n === 2 ? { status: 200, data: { rev, busy: true, retryAfterMs: 1000, cards: [] } } : { status: 200, data: reply(rev) }));
  helper.tap("storm");
  await flush();
  assert.equal(helper.state.chat.error, "unreachable");
  helper.retry();
  await flush();
  assert.equal(helper.state.chat.busyTry, 1);
  t.mock.timers.tick(1000);
  await flush();
  assert.equal(chats().length, 3);
  assert.equal(helper.state.chat.cards.length, 1);
});

test("kept for Back: a turn that was out becomes a Retry", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const { helper } = setup(() => new Promise(() => undefined));
  helper.tap("storm");
  await flush();
  const s = helper.snapshot();
  assert.deepEqual([s.open, s.chat.pending, s.chat.error], [true, null, "unreachable"]);
});

test("in the page: chat is reached through the helper only, and only from what is tapped or sent there", async () => {
  const { readdirSync, readFileSync } = await import("node:fs");
  const page = readFileSync("src/screens/Search.tsx", "utf8");
  const calls = page.match(/helper\.(tap|describe|change|retry)\(/g) ?? [];
  assert.deepEqual(calls.sort(), ["helper.change(", "helper.describe(", "helper.retry(", "helper.tap("]);
  const helperPart = page.slice(page.indexOf("function Helper("));
  assert.equal((helperPart.match(/helper\.(tap|describe|change|retry)\(/g) ?? []).length, 4, "all four sit in the helper's own block");
  assert.ok(!/useEffect/.test(helperPart), "which has no effect that could start it");
  assert.equal((page.match(/chatCall/g) ?? []).length, 2, "the call is imported and given to the helper, nothing else");
  const users = readdirSync("src", { recursive: true }).map(String).filter((f) => /\.tsx?$/.test(f) && /v1\/(find|ask\/warm)|chatCall/.test(readFileSync(`src/${f}`, "utf8")));
  assert.deepEqual(users.sort(), ["api/chat.ts", "screens/Search.tsx"]);
});
