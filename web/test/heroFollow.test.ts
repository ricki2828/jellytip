// Home hero when a Continue tile it followed goes away (the settled Next Up replaced Jellyfin's pick).
import { test } from "node:test";
import assert from "node:assert/strict";
import { heroAfter } from "../src/lib/heroFollow.ts";

const it = (Id: string) => ({ Id });
const A = it("a"), B = it("b"), S = it("slide"), X = it("other-row");

test("nothing followed yet: the first Continue tile (a carousel title is the async fallback's job)", () => {
  assert.equal(heroAfter(null, new Set(), [A], S), A);
  assert.equal(heroAfter(null, new Set(), [], S), null);
});

test("the followed tile is still there: kept, whatever else changed", () => {
  assert.equal(heroAfter(B, new Set(["a", "b"]), [A, B], S), B);
});

test("the followed tile is another row's title (not a Continue tile): kept", () => {
  assert.equal(heroAfter(X, new Set(["a"]), [], S), X);
});

test("the followed Continue tile vanished: the new first tile, else a title already at hand, else nothing (never the vanished one)", () => {
  assert.equal(heroAfter(A, new Set(["a"]), [B], S), B);
  assert.equal(heroAfter(A, new Set(["a"]), [], S), S);
  assert.equal(heroAfter(A, new Set(["a"]), [], null), null);
});
