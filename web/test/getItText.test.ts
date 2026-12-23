// The server's refusals (companion request.py, word for word) in plain words.
import { test } from "node:test";
import assert from "node:assert/strict";
import { refusalText } from "../src/lib/getItText.ts";

const why = (reason: string) => refusalText(200, { reason });
test("each refusal of the server in plain words", () => {
  assert.equal(why("you have used your 5 requests for today"), "You've added 5 titles today, which is the most for one person. Try again tomorrow.");
  assert.equal(why("daily request limit reached (15 a day across everyone), try tomorrow"), "15 titles have been added today, which is the most for everyone together. Try again tomorrow.");
  for (const left of ["12", "-4"]) assert.equal(why(`≈34 GB would leave ${left} GB free after downloads in progress (minimum 30 GB)`), "There isn't enough space for this. It needs about 34 GB, and 30 GB must stay free.");
  assert.equal(why("could not read free space"), "The server can't check how much space is left. Try again later.");
  assert.equal(why("already requested or in the library"), "Already in the library or on its way.");
});
test("no permission, no connection, a broken server", () => {
  assert.equal(refusalText(403, { error: "not available on this profile", code: "kids" }), "This profile can't add titles.");
  assert.equal(refusalText(403, { error: "admin only" }), "This profile can't add titles.");
  assert.match(refusalText(0, { error: "Failed to fetch" }), /^Can't reach the server/);
  assert.match(refusalText(502, { error: "arr failed: x" }), /^The server couldn't add it/);
  assert.match(refusalText(503, { error: "radarr/sonarr not configured" }), /^The server couldn't add it/);
});
test("a reason it doesn't know is shown as sent; none at all still says something", () => {
  assert.equal(why("closed for the holidays"), "closed for the holidays");
  assert.equal(refusalText(418, {}), "The server said no (418).");
});
