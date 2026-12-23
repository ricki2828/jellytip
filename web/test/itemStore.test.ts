// The library items behind Search's tiles belong to one person. Invented ids.
import { test } from "node:test";
import assert from "node:assert/strict";
import { ItemStore } from "../src/lib/itemStore.ts";

const it = (Id: string) => ({ Id });

test("fetches what is missing once; what the server doesn't give is gone", async () => {
  const asked: string[][] = [];
  const s = new ItemStore<{ Id: string }>(() => "ana");
  const fetch = async (ids: string[]) => (asked.push(ids), [it("AA-1")]);
  assert.equal(await s.load(["aa1", "bb2"], fetch), true);
  assert.deepEqual([s.get("aa1")?.Id, s.gone("aa1"), s.gone("bb2")], ["AA-1", false, true]);
  assert.equal(await s.load(["aa1", "bb2"], fetch), false);
  assert.deepEqual(asked, [["aa1", "bb2"]]);
});

test("an answer after a profile switch hides nothing from the new person and leaves nothing behind", async () => {
  let who = "ana";
  let answer!: (l: { Id: string }[]) => void;
  const s = new ItemStore<{ Id: string }>(() => who);
  const out = s.load(["aa1", "bb2"], () => new Promise((ok) => (answer = ok)));
  who = "ben";
  assert.equal(s.gone("bb2"), false);
  answer([it("aa1")]);
  assert.equal(await out, false);
  assert.deepEqual([s.get("aa1"), s.gone("aa1"), s.gone("bb2")], [undefined, false, false]);
  s.keep([it("aa1")], "ana");
  assert.equal(s.get("aa1"), undefined);
  s.keep([it("aa1")], "ben");
  assert.ok(s.get("aa1"));
});

test("a failed fetch loses nothing", async () => {
  const s = new ItemStore<{ Id: string }>(() => "ana");
  assert.equal(await s.load(["aa1"], async () => Promise.reject(new Error("offline"))), false);
  assert.equal(s.gone("aa1"), false);
});
