import { test } from "node:test";
import assert from "node:assert/strict";
import { BUSY_TEXT, busyDelayMs, escalationFor, fixedLine, MAX_BUSY_RETRIES, parseEscalate, parseRelaxedYears, relaxedYearsText, TYPEAHEAD_DEBOUNCE_MS } from "../src/lib/searchFix.ts";
import { applyBusy, applyResponse, emptyState, parseResponse, retry, submitText } from "../src/lib/askChat.ts";
import { autoEscalate, decided, emptyFind, findOutcome, parseFind, submit } from "../src/lib/oneBox.ts";
import { parseSearch, searchHasHits } from "../src/lib/search.ts";
import { latestGuard } from "../src/lib/searchRank.ts";

const empty = (o: Record<string, unknown> = {}) => ({ q: "oscars contenders 2026", groups: [], parsed: { text: "oscars contenders 2026", filters: {} }, ...o });
const ESC = { to: "ask", q: "oscars contenders 2026" };

test("typeahead debounce is at least 250 ms", () => assert.ok(TYPEAHEAD_DEBOUNCE_MS >= 250));

test("request-id guard: a stale answer never lands", () => {
  const g = latestGuard();
  const a = g.next();
  const b = g.next();
  let landed = "";
  g.apply(b, () => (landed = "b"));
  g.apply(a, () => (landed = "a")); // the late answer for the older request
  assert.equal(landed, "b");
});

test("parseSearch: qFixed + escalate read; absent from an older server = null", () => {
  const r = parseSearch(empty({ qFixed: "oscar contenders 2026", escalate: ESC }))!;
  assert.equal(r.qFixed, "oscar contenders 2026");
  assert.deepEqual(r.escalate, ESC);
  const old = parseSearch(empty())!;
  assert.deepEqual([old.qFixed, old.escalate], [null, null]);
  assert.equal(parseSearch(empty({ escalate: { to: "x", q: "a" } }))!.escalate, null);
  assert.equal(parseSearch(empty({ escalate: null, qFixed: null }))!.escalate, null);
});

test("parseFind: top-level escalate read, absent = null", () => {
  const ps = (raw: unknown) => parseSearch(raw);
  const d = parseFind({ v: 1, id: "f", mode: "search", p: 0.1, why: "x", search: empty(), ask: null, escalate: ESC }, ps)!;
  assert.deepEqual(d.escalate, ESC);
  assert.equal(parseFind({ v: 1, id: "f", mode: "search", search: empty(), ask: null }, ps)!.escalate, null);
});

test("escalationFor: only with an escalate and no hits, once per text", () => {
  const e = parseEscalate(ESC);
  assert.equal(escalationFor(e, false, null), "oscars contenders 2026");
  assert.equal(escalationFor(e, true, null), null);
  assert.equal(escalationFor(null, false, null), null);
  assert.equal(escalationFor(e, false, "oscars contenders 2026"), null);
  assert.equal(parseEscalate({ to: "ask", q: "  " }), null);
});

test("searchHasHits: empty groups = no hits", () => {
  assert.equal(searchHasHits(parseSearch(empty())!), false);
  const withFilm = parseSearch(empty({ groups: [{ type: "films", items: [{ id: "a".repeat(32), name: "Heat", year: 1995, kind: "film" }] }] }))!;
  assert.equal(searchHasHits(withFilm), true);
});

test("autoEscalate: chat view, asks the escalate text, no router feedback", () => {
  const a = submit(emptyFind(), "oscars contenders 2026", 1_000);
  const out = findOutcome(200, { v: 1, id: "f_1", mode: "search", search: empty(), ask: null, escalate: ESC }, parseSearch);
  const d = decided(a.state, a.state.seq, out, 1_000);
  const e = autoEscalate(d.state, "oscars contenders 2026");
  assert.equal(e.state.view, "chat");
  assert.equal(e.fx.chat, "oscars contenders 2026");
  assert.equal(e.fx.feedback, undefined);
  assert.equal(e.fx.resetChat, true);
  assert.deepEqual(autoEscalate(d.state, "   ").fx, {});
});

const busyBody = { v: 1, rev: 1, busy: true, retryAfterMs: 2000, cards: [], note_codes: ["llm_busy"] };

test("parseResponse: busy answer without reading fields still parses; cards empty", () => {
  const r = parseResponse(busyBody)!;
  assert.equal(r.busy, true);
  assert.equal(r.retryAfterMs, 2000);
  assert.deepEqual(r.cards, []);
  assert.equal(parseResponse({ v: 1, mode: "llm", reply: "x" }), null); // no rev: still not an answer
});

test("busy: 3 automatic re-sends then a clean busy error, never cards; Retry re-sends", () => {
  const first = submitText(emptyState(), "oscars contenders")!;
  let s = first.state;
  const r = parseResponse({ ...busyBody, rev: s.rev })!;
  for (let i = 0; i < MAX_BUSY_RETRIES; i++) {
    const b = applyBusy(s, r);
    assert.equal(b.retryMs, 2000);
    assert.ok(b.state.pending);
    assert.deepEqual(b.state.cards, []);
    s = b.state;
  }
  const end = applyBusy(s, r);
  assert.equal(end.retryMs, null);
  assert.equal(end.state.error, "busy");
  assert.equal(end.state.pending, null);
  assert.deepEqual(end.state.cards, []);
  const again = retry(end.state)!;
  assert.equal(again.body.rev, first.body.rev);
  assert.equal(again.state.busyTry, 0);
  assert.equal(BUSY_TEXT, "Chat is busy, try again");
});

test("busy: a stale rev is ignored; a good answer after a busy retry clears the counter", () => {
  const s = submitText(emptyState(), "heat")!.state;
  assert.equal(applyBusy(s, parseResponse({ ...busyBody, rev: s.rev + 5 })!).retryMs, null);
  const b = applyBusy(s, parseResponse({ ...busyBody, rev: s.rev })!).state;
  assert.equal(b.busyTry, 1);
  const ok = parseResponse({ v: 1, rev: s.rev, mode: "llm", reply: "Here", chips: [], cards: [], notes: [], sources: ["library"], matched: 0 })!;
  const done = applyResponse(b, ok);
  assert.equal(done.busyTry, 0);
  assert.equal(done.relaxedYears, null);
});

test("relaxedYears: parsed, shown, and an older server (absent) = null", () => {
  const ry = { from: [2026, 2026], to: [2025, 2027] };
  const body = { v: 1, rev: 1, mode: "llm", reply: "r", chips: [], cards: [], notes: [], sources: [], matched: 0 };
  assert.deepEqual(parseResponse({ ...body, relaxedYears: ry })!.relaxedYears, ry);
  assert.equal(parseResponse(body)!.relaxedYears, undefined);
  assert.equal(parseRelaxedYears({ from: [1], to: [2, 3] }), null);
  assert.equal(relaxedYearsText(parseRelaxedYears(ry)!), "Showing 2025\u20132027 (you asked for 2026)");
  const s = submitText(emptyState(), "x")!.state;
  assert.deepEqual(applyResponse(s, parseResponse({ ...body, rev: s.rev, relaxedYears: ry })!).relaxedYears, ry);
});

test("busyDelayMs clamps; fixedLine only when different", () => {
  assert.equal(busyDelayMs(undefined), 2000);
  assert.equal(busyDelayMs(10), 500);
  assert.equal(busyDelayMs(99_999), 10_000);
  assert.equal(fixedLine("20-26", "2026"), "Showing results for \u201c2026\u201d");
  assert.equal(fixedLine("Heat", "heat"), null);
  assert.equal(fixedLine("x", null), null);
});

// ---- review 1 fixes ----
import { applyError, tapChip } from "../src/lib/askChat.ts";

test("a new turn / chip tap / error clears busyTry and relaxedYears (no leak across turns)", () => {
  const dirty = { ...submitText(emptyState(), "a")!.state, busyTry: 3, relaxedYears: { from: [2026, 2026], to: [2025, 2027] } as { from: [number, number]; to: [number, number] } };
  const settled = { ...dirty, pending: null };
  assert.equal(submitText(settled, "b")!.state.busyTry, 0);
  assert.equal(submitText(settled, "b")!.state.relaxedYears, null);
  const tapped = tapChip(settled, { remove: "x" })!.state;
  assert.deepEqual([tapped.busyTry, tapped.relaxedYears], [0, null]);
  for (const status of [0, 500, 404, 401, 400]) {
    const e = applyError(dirty, dirty.rev, status).state;
    assert.deepEqual([e.busyTry, e.relaxedYears], [0, null], `status ${status}`);
  }
  // after 3 busy replies + a timeout, the next turn gets its full 3 retries again
  const next = submitText(applyError(dirty, dirty.rev, 0).state, "again")!.state;
  assert.equal(applyBusy(next, parseResponse({ v: 1, rev: next.rev, busy: true })!).retryMs, 2000);
});

test("escalation while typing keeps the box; submit path empties it; same text only once", () => {
  const s = emptyFind();
  assert.equal(autoEscalate(s, "oscars contenders 2026", true).fx.keepBox, true);
  assert.equal(autoEscalate(s, "oscars contenders 2026").fx.keepBox, undefined);
  const e = parseEscalate(ESC);
  assert.equal(escalationFor(e, false, null), "oscars contenders 2026");
  assert.equal(escalationFor(e, false, "oscars contenders 2026"), null);
});

test("/find top-level qFixed is read; absent = null", () => {
  const d = parseFind({ v: 1, id: "f", mode: "search", search: empty(), ask: null, qFixed: "oscar contenders 2026" }, parseSearch)!;
  assert.equal(d.qFixed, "oscar contenders 2026");
  assert.equal(parseFind({ v: 1, id: "f", mode: "search", search: empty(), ask: null }, parseSearch)!.qFixed, null);
});

// ---- review 2: explicit submit only ----
import { escalateGate, hasRelaxedNote } from "../src/lib/searchFix.ts";
const gate = (o: Partial<Parameters<typeof escalateGate>[0]> = {}) =>
  escalateGate({ escalate: parseEscalate(ESC), hasHits: false, explicit: true, already: null, chatOff: false, view: "search", chatPending: false, ...o });

test("escalateGate: explicit submit escalates; a typeahead pause never does", () => {
  assert.equal(gate(), "oscars contenders 2026");
  assert.equal(gate({ explicit: false }), null); // debounced typing: no LLM turn
});

test("escalateGate: 'Just search for this' (already = declined text) suppresses it; hits / chat off / chat view / pending also do", () => {
  assert.equal(gate({ already: "oscars contenders 2026" }), null);
  assert.equal(gate({ already: "something else" }), "oscars contenders 2026");
  assert.equal(gate({ hasHits: true }), null);
  assert.equal(gate({ chatOff: true }), null);
  assert.equal(gate({ view: "chat" }), null);
  assert.equal(gate({ chatPending: true }), null);
  assert.equal(gate({ escalate: null }), null);
});

test("autoEscalate empties the box (no stale follow-up text): keepBox is never set by the explicit path", () => {
  assert.equal(autoEscalate(emptyFind(), "oscars contenders 2026").fx.keepBox, undefined);
});

test("hasRelaxedNote matches code relaxed_years exactly and needs text", () => {
  assert.equal(hasRelaxedNote([{ code: "relaxed_years", text: "Widened" }]), true);
  assert.equal(hasRelaxedNote([{ code: "relaxed_years", text: " " }]), false);
  assert.equal(hasRelaxedNote([{ code: "not_relaxed_yearsish", text: "x" }]), false);
  assert.equal(hasRelaxedNote([{ code: "llm_knowledge_cutoff", text: "x" }]), false);
});
