import { test } from "node:test";
import assert from "node:assert/strict";
import { dupLoginWarning } from "../src/lib/dupLogin.ts";

const A = { id: 1, name: "Main IPTV" };
const B = (extra: object = {}) => ({ id: 2, name: "Spare", ...extra });
const W = 'This source uses the same login as "Main IPTV", so they share one connection.';

test("a later row marked duplicateOf the earliest names it", () => {
  assert.equal(dupLoginWarning(B({ duplicateOf: 1 }), [A, B({ duplicateOf: 1 })]), W);
  assert.equal(dupLoginWarning(B({ duplicateOf: "1" }), [A, B()]), W); // string and number ids compare equal
});

test("the earliest row itself (no duplicateOf) shows nothing", () => {
  assert.equal(dupLoginWarning(A, [A, B({ duplicateOf: 1 })]), null);
});

test("field absent, null, empty or blank: nothing (the live server does not send it yet)", () => {
  for (const v of [undefined, null, "", "  "]) assert.equal(dupLoginWarning(B(v === undefined ? {} : { duplicateOf: v }), [A, B()]), null);
});

test("pointing at an id that is not in the list, or at itself: nothing", () => {
  assert.equal(dupLoginWarning(B({ duplicateOf: 99 }), [A, B()]), null);
  assert.equal(dupLoginWarning(B({ duplicateOf: 2 }), [A, B()]), null);
  assert.equal(dupLoginWarning(B({ duplicateOf: 1 }), []), null);
});

test("anything that is not a plain id (object, array, boolean) shows nothing, and nothing from it is printed", () => {
  for (const v of [{ host: "h.example", user: "bob", password: "x" }, [1], true, false, 0 as unknown as null]) {
    const w = dupLoginWarning(B({ duplicateOf: v }), [A, B()]);
    assert.ok(w === null || !/h\.example|bob|x$/.test(w));
  }
  assert.equal(dupLoginWarning(B({ duplicateOf: { id: 1 } }), [A, B()]), null);
});

test("only the other row's display name appears: never a host, login or url, even if the server sent them on the row", () => {
  const other = { id: 1, name: "Main IPTV", server: "secret.example:8080", username: "bob", password: "pw", url: "http://secret.example/get.php?u=bob" };
  const w = dupLoginWarning(B({ duplicateOf: 1 }), [other, B()])!;
  assert.equal(w, W);
  assert.ok(!/secret|bob|pw|http/.test(w));
});

test("the other row has no name: nothing rather than a placeholder", () => {
  assert.equal(dupLoginWarning(B({ duplicateOf: 1 }), [{ id: 1, name: "  " }, B()]), null);
});
