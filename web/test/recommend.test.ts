import { test } from "node:test";
import assert from "node:assert/strict";
import { alreadySentText, availabilityText, badRequestText, clampNote, createSender, featureOf, NOTE_MAX, noteLeft, openTarget, parseFriends, parseInbox, parseOutbox, sendFailure, sentText, type SendBody } from "../src/lib/recommend.ts";

const B: SendBody = { to: "f1", media: "movie", tmdbId: 603, title: "The Matrix", year: 1999, note: "you'll love it" };
const rec = (over: object = {}) => ({ id: "ab12", from: { id: "u1", name: "Sam" }, media: "movie", tmdbId: 603, title: "The Matrix", year: 1999, note: "n", createdAt: 5, read: false, available: { library: "jf1", iptv: false }, ...over });

test("parsers drop malformed rows and keep sender text as text", () => {
  assert.deepEqual(parseFriends({ friends: [{ id: "a", name: "Sam" }, { name: "x" }, null, { id: "b" }] }), [{ id: "a", name: "Sam" }, { id: "b", name: "A friend" }]);
  assert.deepEqual(parseFriends(null), []);
  const r = parseInbox({ recommendations: [rec({ title: "<img src=x onerror=alert(1)>", note: "<b>hi</b>" }), { id: "bad" }, rec({ id: "c3", media: "tv", read: true })], unread: 9 });
  assert.equal(r.items.length, 2);
  assert.equal(r.items[0].title, "<img src=x onerror=alert(1)>"); // untouched string: React renders it as text
  assert.equal(r.items[1].media, "series");
  assert.equal(r.unread, 1); // counted from the rows, not trusted
  assert.equal(parseOutbox({ recommendations: [{ id: "o1", to: { id: "f", name: "Pat" }, media: "movie", tmdbId: 1, title: "T", createdAt: 1 }, { id: "x" }] }).length, 1);
});

test("available null says nothing; not available says so; available says so", () => {
  assert.equal(availabilityText(null), null);
  assert.equal(availabilityText({ library: "x", iptv: false }), "Available for you");
  assert.equal(availabilityText({ library: null, iptv: true }), "Available for you");
  assert.equal(availabilityText({ library: null, iptv: false }), "Not in your library yet");
  assert.equal(parseInbox({ recommendations: [rec({ available: null })] }).items[0].available, null);
});

test("the feature is off for kids (403) and an undeployed server (404), unknown for a network or server fault", () => {
  assert.deepEqual([200, 403, 404, 501, 0, 500, 401].map(featureOf), ["on", "off", "off", "off", "unknown", "unknown", "unknown"]);
});

test("note counter: 200 characters", () => {
  assert.equal(NOTE_MAX, 200);
  assert.equal(clampNote("a".repeat(250)).length, 200);
  assert.equal(noteLeft("abc"), 197);
  assert.equal(sentText("Pat"), "Sent to Pat");
});

test("failure wording: timeout and 5xx say 'may not have sent'; definite refusals do not", () => {
  for (const s of [0, 500, 503]) {
    const f = sendFailure(s);
    assert.equal(f.maybeSent, true);
    assert.match(f.text, /may not have sent/);
  }
  for (const s of [400, 429, 403]) assert.equal(sendFailure(s).maybeSent, false);
  assert.match(sendFailure(429).text, /tomorrow/);
});

test("opening: library item, an IPTV-only film, otherwise a search for the title", () => {
  assert.deepEqual(openTarget(parseInbox({ recommendations: [rec()] }).items[0]), { kind: "library", id: "jf1" });
  assert.deepEqual(openTarget(parseInbox({ recommendations: [rec({ available: { library: null, iptv: true } })] }).items[0]), { kind: "iptv" });
  assert.deepEqual(openTarget(parseInbox({ recommendations: [rec({ available: { library: null, iptv: true }, media: "series" })] }).items[0]), { kind: "search", q: "The Matrix" });
  assert.deepEqual(openTarget(parseInbox({ recommendations: [rec({ available: null })] }).items[0]), { kind: "search", q: "The Matrix" });
});

test("double tap while pending = one POST; after success a further tap makes none", async () => {
  let n = 0;
  const s = createSender(async () => (n++, await new Promise((r) => setTimeout(r, 5)), { status: 200, data: { existing: false } }));
  const [a, b] = await Promise.all([s.send(B), s.send(B)]);
  assert.equal(n, 1);
  assert.deepEqual(a, b);
  await s.send(B);
  assert.equal(n, 1);
  await s.send({ ...B, to: "f2" }); // another friend is another send
  assert.equal(n, 2);
  s.reset();
  await s.send(B);
  assert.equal(n, 3);
});

test("timeout: 'may not have sent', the retry reuses the SAME body even if the form changed", async () => {
  const seen: SendBody[] = [];
  let fail = true;
  const s = createSender(async (b) => (seen.push(b), fail ? { status: 0 } : { status: 200, data: { existing: true } }));
  const r1 = await s.send(B);
  assert.ok(!r1.ok && r1.maybeSent);
  assert.equal(s.pending(B), true);
  fail = false;
  const r2 = await s.send({ ...B, note: "edited" });
  assert.ok(r2.ok && r2.existing);
  assert.equal(seen.length, 2);
  assert.equal(seen[1], seen[0]); // identical object: the same request
});

test("a definite refusal clears the entry so a corrected send can go", async () => {
  let st = 429;
  const bodies: string[] = [];
  const s = createSender(async (b) => (bodies.push(b.note ?? ""), { status: st }));
  const r = await s.send(B);
  assert.ok(!r.ok && !r.maybeSent);
  assert.equal(s.pending(B), false);
  st = 200;
  await s.send({ ...B, note: "new" });
  assert.deepEqual(bodies, ["you'll love it", "new"]);
});

test("a thrown post is a maybe-sent failure, not a crash", async () => {
  const s = createSender(async () => {
    throw new Error("x");
  });
  const r = await s.send(B);
  assert.ok(!r.ok && r.maybeSent);
});

test("a repeat the server already had says so", () => {
  assert.equal(alreadySentText("Pat"), "You already sent this to Pat.");
});

test("400 wording follows the server's reason: friend, note, title, anything else neutral", () => {
  assert.equal(badRequestText("pick a friend"), "That friend can't be picked. Choose someone else.");
  assert.equal(badRequestText("note can be up to 200 characters of text"), "That note is too long.");
  assert.equal(badRequestText("title is required (up to 150 characters)"), "That title can't be sent.");
  for (const e of ["year must be a number", "send a JSON object", "", null, undefined]) assert.equal(badRequestText(e), "Couldn't send that.");
  assert.equal(sendFailure(400, "pick a friend").maybeSent, false);
});

test("a 400 through the sender carries the server reason", async () => {
  const s = createSender(async () => ({ status: 400, data: { error: "note can be up to 200 characters of text" } }));
  const r = await s.send(B);
  assert.ok(!r.ok && r.text === "That note is too long.");
});

test("every button in the picker and the inbox rows is a .btn or .chip (the phone block gives those 44 px)", async () => {
  const { readFileSync } = await import("node:fs");
  const css = readFileSync(new URL("../src/styles.css", import.meta.url), "utf8");
  assert.match(css, /\.btn,\s*\.btn\.small,\s*\.chip\s*\{[^}]*min-height:\s*44px/);
  for (const f of ["../src/components/RecommendSheet.tsx", "../src/components/RecommendInbox.tsx"]) {
    const src = readFileSync(new URL(f, import.meta.url), "utf8");
    const tags = src.match(/<button\b[^>]*>/g) ?? [];
    assert.ok(tags.length > 0);
    for (const t of tags) assert.match(t, /className=\{?[`"](btn|chip)\b/, t);
  }
});
