import { test } from "node:test";
import assert from "node:assert/strict";
import { MODAL_SELECTOR, topmost } from "../src/lib/spatialScope.ts";

test("the topmost open sheet is the last one; none = the document", () => {
  assert.equal(topmost([]), null);
  assert.equal(topmost(["a"]), "a");
  assert.equal(topmost(["sheet", "confirm over it"]), "confirm over it");
});

test("the scope selector covers sheets and dialogs but not the player's side panels", () => {
  const parts = MODAL_SELECTOR.split(",").map((x) => x.trim());
  assert.ok(parts.includes("[data-modal]"));
  assert.ok(MODAL_SELECTOR.includes('[role="dialog"]'));
  for (const c of [".live-drawer", ".delay-pop", ".cu-wrap"]) assert.ok(MODAL_SELECTOR.includes(`:not(${c})`), c);
});
