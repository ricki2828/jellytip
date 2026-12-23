import { test } from "node:test";
import assert from "node:assert/strict";
import { filmLabel, gameLabel, msToChange, partAt } from "../src/lib/dayPart.ts";

process.env.TZ = "Asia/Singapore";
const at = (hm: string, day = "2026-12-23") => Date.parse(`${day}T${hm}:00+08:00`);

test("the word for the time of day (same table as the TV)", () => {
  for (const [hm, want] of [["00:00", "Tonight"], ["04:59", "Tonight"], ["05:00", "Today"], ["10:42", "Today"], ["16:59", "Today"], ["17:00", "Tonight"], ["23:59", "Tonight"]])
    assert.equal(partAt(at(hm)), want, hm);
});

test("it changes at 5 am and 5 pm, across midnight too", () => {
  assert.equal(msToChange(at("16:59")), 60_000);
  assert.equal(msToChange(at("17:00")), 12 * 3600_000);
  assert.equal(msToChange(at("23:30")), 5.5 * 3600_000);
  assert.equal(msToChange(at("04:59")), 60_000);
  assert.equal(msToChange(at("05:00")), 12 * 3600_000);
});

test("a game is labelled by its own start, not by the clock now", () => {
  assert.equal(gameLabel(false, at("11:00")), "Later today");
  assert.equal(gameLabel(false, at("20:00")), "Later tonight");
  assert.equal(gameLabel(true, at("11:00")), "Live now");
  assert.equal(gameLabel(false, null), "Coming up");
});

test("films: no bedtime talk in the morning", () => {
  assert.deepEqual([filmLabel(true, at("10:42")), filmLabel(false, at("10:42"))], ["Time for a film", "Or this one"]);
  assert.deepEqual([filmLabel(true, at("20:00")), filmLabel(false, at("20:00"))], ["Fits tonight", "Before bed"]);
});
