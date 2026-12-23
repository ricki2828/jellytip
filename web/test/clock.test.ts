// One clock format in the whole app.
import test from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { clock, clockS, dayClockS } from "../src/lib/clock.ts";

test("7:40 pm: no leading zero, lower case, 12 at noon and midnight", () => {
  const at = (h: number, m: number) => clock(new Date(2026, 11, 26, h, m).getTime());
  assert.deepEqual([at(19, 40), at(7, 5), at(0, 0), at(12, 0), at(23, 59)], ["7:40 pm", "7:05 am", "12:00 am", "12:00 pm", "11:59 pm"]);
  const s = new Date(2026, 11, 26, 19, 40).getTime() / 1000;
  assert.equal(clockS(s), "7:40 pm");
  assert.equal(dayClockS(s), "Sat 26 Dec, 7:40 pm");
});

test("no screen formats a time of day by itself", () => {
  const root = new URL("../src/", import.meta.url);
  const bad = (readdirSync(root, { recursive: true }) as string[])
    .filter((f) => /\.tsx?$/.test(f) && f !== "lib/clock.ts" && f !== "lib/buildInfo.ts") // buildInfo: the build stamp in Settings, for support
    .filter((f) => /toLocaleTimeString|hour: "(numeric|2-digit)"|getHours\(\)\)\.padStart/.test(readFileSync(new URL(f, root), "utf8")));
  assert.deepEqual(bad, []);
});
