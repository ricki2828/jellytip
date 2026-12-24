import assert from "node:assert/strict";
import { test } from "node:test";
import { parseCredits } from "../src/lib/iptvVod.ts";
import { missingCount, parseMissing } from "../src/lib/personMissing.ts";
import { getButton } from "../src/lib/searchPage.ts";

const item = (tmdbId: unknown, title = "Harbour Nights", more = {}) => ({ kind: "film", tmdbId, title, year: 2004, posterUrl: null, role: "Actor", requested: null, ...more });
const body = (more = {}) => ({ pending: false, canGet: true, missing: { total: 2, items: [item(1), item(2, "The Long Pier", { kind: "series" })] }, ...more });

test("the list, the total and who may use Get it come from the server", () => {
  const m = parseMissing(body())!;
  assert.deepEqual(m.items.map((e) => [e.key, e.source, e.title]), [["missing:film:1", "discover", "Harbour Nights"], ["missing:series:2", "discover", "The Long Pier"]]);
  assert.equal(m.canGet, true);
  assert.equal(parseMissing(body({ canGet: false }))!.canGet, false);
  assert.equal(parseMissing(body({ canGet: undefined }))!.canGet, false);
  assert.equal(parseMissing(body({ canGet: "true" }))!.canGet, false);
});

test("nothing is called not available while the server is still looking, by an older server, or for a kids profile", () => {
  assert.equal(parseMissing(body({ pending: true })), null);
  assert.equal(parseMissing({ iptv: { iptvItems: [] }, missingCount: 9, pending: false }), null);
  assert.equal(parseMissing(body({ missing: { total: 0, items: [] } })), null);
  for (const junk of [null, 3, "x", [], { missing: [] }, { missing: { items: {} } }]) assert.equal(parseMissing(junk), null);
});

test("a title that can't be asked for, a person, or the same title twice is left out", () => {
  const m = parseMissing(body({ missing: { total: 1, items: [item(1), item(1), item("x"), item(null), item(5, ""), item(6, "Someone", { kind: "person" }), null, 4, item(1, "Same number, a show", { kind: "series" })] } }))!;
  assert.deepEqual(m.items.map((e) => e.key), ["missing:film:1", "missing:series:1"]);
  assert.equal(m.total, 2); // never fewer than what is on screen
});

test("the count says when the list is only the best known", () => {
  const m = parseMissing(body())!;
  assert.equal(missingCount(m), "2 titles");
  assert.equal(missingCount({ ...m, total: 74 }), "The 2 best known of 74");
  assert.equal(missingCount({ ...m, items: m.items.slice(0, 1), total: 1 }), "1 title");
});

test("the button shows where a request is", () => {
  const at = (requested: unknown, more = {}) => getButton(parseMissing(body({ missing: { total: 1, items: [item(1, "Harbour Nights", { requested, ...more })] } }))!.items[0], false);
  assert.deepEqual([at(null).word, at(null).done], ["Get it", false]);
  assert.deepEqual([at({ state: "downloading", progress: 40 }).word, at({ state: "downloading", progress: 40 }).done], ["Downloading 40%", true]);
  assert.equal(at(null, { original: true }).word, "Get the original"); // only a foreign dub plays here
  assert.equal(at({ state: "requested" }, { kind: "series" }).done, false); // more seasons can still be asked for
});

test("their shows on IPTV join the films there", () => {
  const c = parseCredits({ iptv: { iptvItems: [{ id: "3:m:9", title: "Harbour Nights" }], moreItems: [{ id: "3:s:4", kind: "series", title: "The Long Pier" }] } });
  assert.deepEqual(c.iptvItems.map((v) => [v.id, v.kind]), [["3:m:9", "movie"], ["3:s:4", "series"]]);
});
