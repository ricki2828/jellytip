// When Search asks, and what stays on screen. The real request code (makeAsk) runs over a recorded call; time is mocked. Invented titles.
import { test, type TestContext } from "node:test";
import assert from "node:assert/strict";
import { parseSearch } from "../src/lib/search.ts";
import { parseIntent } from "../src/lib/searchIntent.ts";
import { pageFromItems, toPage } from "../src/lib/searchPage.ts";
import { makeAsk, nothingFound, SearchRun, SEARCH_TIMEOUT_MS } from "../src/lib/searchRun.ts";

type Reply = { status: number; data: unknown };

const H = (i: number) => i.toString(16).padStart(32, "0");
const film = (i: number, title: string) => ({ kind: "film", source: "library", id: H(i), title, year: 2000 + i, tmdbId: i, score: 0.5 });
const answer = (q: string, titles: [number, string][], x: object = {}): Reply => ({ status: 200, data: { q, parsed: { text: q, filters: {} }, groups: [], canGet: false, best: null, sections: titles.length ? [{ type: "ready", items: titles.map(([i, t]) => film(i, t)) }] : [], ...x } });
const flush = async () => {
  for (let i = 0; i < 20; i++) await Promise.resolve();
};

/** `reply` answers a path at once, or returns a promise the test settles. */
function setup(t: TestContext, reply: (path: string) => Reply | Promise<Reply>) {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const calls: string[] = [];
  let jellyfin = 0;
  const run = new SearchRun({
    ask: makeAsk((method, path) => {
      calls.push(`${method} ${path}`);
      return Promise.resolve(reply(path));
    }, parseSearch),
    toPage: (r, words) => toPage(r, words, parseIntent(words), false),
    fallback: async (words) => {
      jellyfin++;
      return pageFromItems([{ Id: H(1), Name: "Harbour", Type: "Movie" }] as never, parseIntent(words));
    },
    onChange: () => undefined,
  });
  const tick = async (ms: number) => {
    t.mock.timers.tick(ms);
    await flush();
  };
  const titles = () => run.state.page?.groups.flatMap((g) => g.items.map((i) => (i.t === "title" ? i.e.title : "?"))) ?? null;
  return { run, calls, tick, titles, jellyfin: () => jellyfin };
}
const submits = (calls: string[]) => calls.filter((c) => c.includes("submit=1"));

test("typing asks /v1/search, then the same words once more with submit=1 after 600 ms of rest; no other route", async (t) => {
  const { run, calls, tick } = setup(t, () => answer("storm", [[1, "Storm Watch"]]));
  for (const w of ["s", "st", "sto", "stor", "storm"]) {
    run.setWords(w);
    await tick(100);
  }
  assert.deepEqual(calls, [], "nothing goes out while the letters are coming");
  await tick(150);
  assert.equal(calls.length, 1);
  assert.ok(calls[0].startsWith("GET v1/search?q=storm&") && !calls[0].includes("submit"));
  await tick(349);
  assert.equal(calls.length, 1, "599 ms after the last letter: not yet");
  await tick(1);
  assert.equal(calls.length, 2);
  assert.ok(calls[1].startsWith("GET v1/search?q=storm&") && calls[1].endsWith("&submit=1"));
  assert.equal(run.state.busy, false);
  await tick(60_000);
  run.setWords("storm ");
  await tick(60_000);
  assert.equal(calls.length, 2, "the same words are never asked again");
  assert.ok(calls.every((c) => /^GET v1\/search\?/.test(c)));
});

test("one letter asks nothing and an empty box clears the page", async (t) => {
  const { run, calls, tick } = setup(t, () => answer("storm", [[1, "Storm Watch"]]));
  run.setWords("storm");
  await tick(700);
  run.setWords("s");
  await tick(2000);
  assert.equal(calls.length, 2);
  assert.equal(run.state.page, null);
  assert.equal(run.state.busy, false);
});

test("the wider answer adds to the end; what was on screen stays in place", async (t) => {
  const { run, tick, titles } = setup(t, (p) => (p.includes("submit") ? answer("storm", [[9, "Early Storm"], [2, "Storm Riders"], [1, "Storm Watch"]]) : answer("storm", [[1, "Storm Watch"], [2, "Storm Riders"]])));
  run.setWords("storm");
  await tick(250);
  assert.deepEqual(titles(), ["Storm Watch", "Storm Riders"]);
  await tick(350);
  assert.deepEqual(titles(), ["Storm Watch", "Storm Riders", "Early Storm"]);
});

test("an answer for older words is dropped, however late", async (t) => {
  let old!: (r: Reply) => void;
  const { run, tick, titles } = setup(t, (p) => (p.includes("q=stor&") ? new Promise<Reply>((ok) => (old = ok)) : answer("storm", [[1, "Storm Watch"]])));
  run.setWords("stor");
  await tick(300);
  run.setWords("storm");
  await tick(600);
  old(answer("stor", [[5, "Old Story"]]));
  await flush();
  assert.deepEqual(titles(), ["Storm Watch"]);
  assert.equal(run.state.shown, "storm");
});

test("new words replace the old page only when they are answered", async (t) => {
  const { run, tick, titles } = setup(t, (p) => (p.includes("q=storm&") ? answer("storm", [[1, "Storm Watch"]]) : answer("harbour", [[2, "Harbour"]])));
  run.setWords("storm");
  await tick(600);
  run.setWords("harbour");
  assert.deepEqual(titles(), ["Storm Watch"]);
  await tick(250);
  assert.deepEqual(titles(), ["Harbour"]);
});

for (const [name, bad] of [["a server error", { status: 500, data: null }], ["503, it can't tell who is asking", { status: 503, data: null }], ["no connection", { status: 0, data: null }], ["an answer that is not one", { status: 200, data: "<html>" }]] as [string, Reply][])
  test(`failure (${name}): the last results stay, Try again asks the full search`, async (t) => {
    let down = false;
    const { run, calls, tick, titles, jellyfin } = setup(t, (p) => (down ? bad : answer("storm", [[1, p.includes("harbour") ? "Harbour" : "Storm Watch"]])));
    run.setWords("storm");
    await tick(600);
    assert.equal(run.state.failed, false);
    down = true;
    run.setWords("harbour");
    await tick(250);
    assert.equal(run.state.failed, false, "the full search is still to come");
    await tick(350);
    assert.equal(run.state.failed, true);
    assert.equal(run.state.busy, false);
    assert.deepEqual(titles(), ["Storm Watch"]);
    assert.equal(run.state.shown, "storm", "and the page can say whose results they are");
    assert.equal(jellyfin(), 0);
    down = false;
    const before = calls.length;
    run.retry();
    await flush();
    assert.deepEqual(submits(calls.slice(before)).length, 1);
    assert.equal(run.state.failed, false);
    assert.deepEqual(titles(), ["Harbour"]);
  });

test("a search that never answers has failed after 10 seconds", async (t) => {
  const { run, tick } = setup(t, () => new Promise<Reply>(() => undefined));
  run.setWords("storm");
  await tick(600);
  await tick(SEARCH_TIMEOUT_MS - 1);
  assert.equal(run.state.failed, false);
  await tick(1);
  assert.equal(run.state.failed, true);
});

const DOWN: Reply = { status: 500, data: null };
const isSubmit = (p: string) => p.includes("submit=1");

test("the full search failing never puts the failure over the quick answer, whichever comes first", async (t) => {
  let quick: ((r: Reply) => void) | null = null;
  let slow = false;
  const { run, tick, titles } = setup(t, (p) => (isSubmit(p) ? DOWN : slow ? new Promise<Reply>((ok) => (quick = ok)) : answer("storm", [[1, "Storm Watch"]])));
  run.setWords("storm");
  await tick(600);
  assert.deepEqual([run.state.failed, run.state.partial, run.state.busy, titles()], [false, true, false, ["Storm Watch"]]);
  slow = true;
  run.setWords("storm watch");
  await tick(600);
  assert.deepEqual([run.state.failed, run.state.partial, run.state.busy], [false, false, true], "the quick answer may still come");
  quick!(answer("storm watch", [[2, "Storm Riders"]]));
  await flush();
  assert.deepEqual([run.state.failed, run.state.partial, run.state.busy, titles()], [false, true, false, ["Storm Riders"]]);
});

test("the full search failing after a quick answer with nothing in it is a failure, not nothing found", async (t) => {
  const { run, tick } = setup(t, (p) => (isSubmit(p) ? DOWN : answer("storm", [])));
  run.setWords("storm");
  await tick(600);
  assert.deepEqual([run.state.failed, run.state.partial, nothingFound(run.state)], [true, false, false]);
});

test("pending live: asked for once more with its channels, and nothing found is not said before", async (t) => {
  const prog = { kind: "programme", title: "Harbour v Rovers", start: 1000, stop: 9000, channel: { id: "p1:11", name: "Sport One" } };
  const { run, calls, tick } = setup(t, (p) => (p.includes("types=live,channels") ? answer("rovers", [], { sections: [{ type: "live", items: [prog] }] }) : answer("rovers", [], { pending: ["live"] })));
  run.setWords("rovers");
  await tick(250);
  await tick(350);
  assert.deepEqual([calls.length, run.state.busy, nothingFound(run.state)], [2, true, false]);
  await tick(1499);
  assert.equal(calls.length, 2);
  await tick(1);
  assert.equal(calls.length, 3);
  assert.equal(run.state.page?.groups[0]?.type, "live");
  assert.equal(run.state.busy, false);
  await tick(60_000);
  assert.equal(calls.length, 3);
});

for (const [name, first, extra] of [["named only by a quick answer that lands after the full one", answer("storm", [[1, "Storm Watch"]], { pending: ["iptv"] }), ["Late Storm"]], ["never named because the quick call failed", DOWN, ["Late Storm"]]] as [string, Reply, string[]][])
  test(`the IPTV part ${name}: asked for once`, async (t) => {
    let quick!: (r: Reply) => void;
    const { run, calls, tick, titles } = setup(t, (p) => (p.includes("types=iptv") && !p.includes("types=films") ? answer("storm", [[7, "Late Storm"]]) : isSubmit(p) ? answer("storm", [[1, "Storm Watch"]]) : new Promise<Reply>((ok) => (quick = ok))));
    run.setWords("storm");
    await tick(250);
    await tick(350);
    assert.equal(run.state.busy, true, "the quick answer is still out");
    quick(first);
    await flush();
    assert.equal(run.state.busy, true);
    await tick(1000);
    assert.deepEqual(titles(), ["Storm Watch", ...extra]);
    assert.equal(run.state.busy, false);
    await tick(60_000);
    assert.equal(calls.length, 3);
  });

test("a part the server is still fetching is asked for once more, alone, and joins the end", async (t) => {
  const { run, calls, tick, titles } = setup(t, (p) => (p.includes("types=iptv&") || p.endsWith("types=iptv") ? answer("storm", [[7, "Late Storm"]], { pending: ["iptv"] }) : answer("storm", [[1, "Storm Watch"]], { pending: ["iptv"] })));
  run.setWords("storm");
  await tick(600);
  assert.equal(run.state.busy, true);
  await tick(1000);
  assert.deepEqual(titles(), ["Storm Watch", "Late Storm"]);
  assert.equal(run.state.busy, false);
  await tick(60_000);
  assert.equal(calls.length, 3);
});

test("pending wider: the same submit=1 call once more after 1.5 s, and never a third time", async (t) => {
  let submits_ = 0;
  const { run, calls, tick, titles } = setup(t, (p) => (p.includes("submit=1") && ++submits_ > 1 ? answer("storm", [[7, "Late Storm"], [1, "Storm Watch"]], { pending: ["wider"] }) : answer("storm", [[1, "Storm Watch"]], { pending: p.includes("submit=1") ? ["wider"] : [] })));
  run.setWords("storm");
  await tick(250);
  await tick(350);
  assert.equal(calls.length, 2);
  assert.equal(run.state.busy, true, "not finished: nothing found must not be said yet");
  await tick(1499);
  assert.equal(calls.length, 2);
  await tick(1);
  assert.equal(calls.length, 3);
  assert.equal(calls[2], calls[1]);
  assert.deepEqual(titles(), ["Storm Watch", "Late Storm"]);
  assert.equal(run.state.busy, false);
  await tick(60_000);
  assert.equal(calls.length, 3);
});

test("pending wider: other words end it, and its failure changes nothing", async (t) => {
  let n = 0;
  const { run, calls, tick, titles } = setup(t, (p) => (p.includes("q=storm&") && p.includes("submit=1") ? (++n > 1 ? { status: 500, data: null } : answer("storm", [[1, "Storm Watch"]], { pending: ["wider"] })) : p.includes("q=storm&") ? answer("storm", [[1, "Storm Watch"]]) : answer("harbour", [[2, "Harbour"]])));
  run.setWords("storm");
  await tick(600);
  await tick(1500);
  assert.deepEqual([n, titles(), run.state.failed, run.state.busy], [2, ["Storm Watch"], false, false]);
  run.setWords("harbour");
  await tick(600);
  n = 0;
  run.setWords("storm");
  await tick(600);
  run.setWords("harbour");
  await tick(5000);
  assert.equal(submits(calls).filter((c) => c.includes("q=storm&")).length, 3);
  assert.deepEqual(titles(), ["Harbour"]);
});

test("a server without the route: Jellyfin's own search, once, and the miss is remembered", async (t) => {
  const { run, calls, tick, titles, jellyfin } = setup(t, () => ({ status: 404, data: null }));
  run.setWords("storm");
  await tick(250);
  await tick(350);
  assert.deepEqual([titles(), jellyfin(), calls.length, run.state.failed, run.state.busy], [["Harbour"], 1, 1, false, false]);
  run.setWords("harbour");
  await tick(250);
  await tick(350);
  assert.deepEqual([jellyfin(), calls.length], [2, 1]);
});

test("nothing found is said only when the wider search has answered too", async (t) => {
  const { run, tick } = setup(t, () => answer("zzqx", []));
  run.setWords("zzqx");
  await tick(250);
  assert.equal(nothingFound(run.state), false);
  await tick(350);
  assert.equal(nothingFound(run.state), true);
});

test("leaving stops everything; Back to a finished page asks nothing", async (t) => {
  const { run, calls, tick } = setup(t, () => answer("storm", [[1, "Storm Watch"]]));
  run.setWords("storm");
  run.stop();
  await tick(5000);
  assert.equal(calls.length, 0);
  run.setWords("storm"); // Back to a page left too early: it is asked now
  await tick(600);
  assert.equal(calls.length, 2);
  run.setWords("storm");
  await tick(5000);
  assert.equal(calls.length, 2);
});
