// This repo is public: a channel or channel group in a test never carries a real provider's name for it. Every one is built
// from the made-up words below (same length, tags, quality marks and odd characters as the real thing, so the same rules are
// tested). This check knows only the made-up words, never the real ones. To add a fixture: swap each brand word for one of
// MADE_UP, or add a new invented word here. The TV app has the same check (MadeUpChannelNamesTest.kt).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";

const MADE_UP = new Set(
  "ORB QIX VOLA LUX JUNO BRINE ZUL PLO TRB GLD ELM MAPLE PORTHAVEN PIKE MARLOW PEBBLE HYPERSPORT OAK AYE MOORLAND LANTERN WQQL WQQU LOOP SPORTSLOOP NORTHSHIRE MEADOWBRIDGE HARLOW FEN QRTV HPS GRIDF ICQ ORBIT HQ LX KLO GRAPE ARRIVALS TOTS FABLES INVENTED WOB".split(" "),
);
const PLAIN = new Set(
  "SPORT SPORTS TV PPV HD SD UHD FPS USA US UK MAIN EVENT MIX NETWORK CRICKET FOOTBALL TENNIS NFL NRL ZONE WEST AFRICA AREA ALTERNATE DEPORTES DOLBY ATMOS VISION MOVIES NEW OLD ONE K Q AZ VS AM PM JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC GOLDEN STATE LOS ANGELES KIDS LIVE NEWS GENERAL CHANNEL CATEGORY TWO".split(" "),
);
const COUNTRY = /^\s*(NZ|AU|UK|US|USA|CA|IE|ZA)\s*[:|]/;
const words = (s: string) => (s.match(/[A-Za-z]+/g) ?? []).map((w) => w.toUpperCase());

/** Null = fine; else why the name is refused. `sides` = words of the games in the same file (a team's own feed is named after it). */
export function realLooking(name: string, sides: Set<string> = new Set()): string | null {
  const marked = /^\s*\|[A-Z]{2,4}\|/.test(name);
  const body = name.replace(/^\s*(\|[A-Z]{2,3}\|+|[A-Z]{2,3}\s*[:|])/, (m) => (/^\s*[A-Z]/.test(m) && !COUNTRY.test(m) ? m : "")); // the country mark
  const ws = words(body);
  if (!marked && ws.length > 0 && ws.every((w) => PLAIN.has(w))) return null; // "Movies", "Live TV", "Channel One": nobody's name
  if (![...ws, ...words(name)].some((w) => MADE_UP.has(w))) return "no made-up word in it";
  const odd = ws.filter((w) => !MADE_UP.has(w) && !PLAIN.has(w) && !sides.has(w));
  return odd.length ? `not a made-up word: ${odd.length} of ${ws.length}` : null;
}

/** The same for a guide id ("orbsports1.nz"): made-up and plain words run together, at least one of them made-up. */
export function realLookingId(id: string): string | null {
  const all = [...MADE_UP, ...PLAIN].filter((w) => w.length > 1);
  const parts = words(id.replace(/^x:/, "").replace(/\.[a-z]{2,3}$/i, ""));
  const fits = (s: string): boolean => s === "" || all.some((w) => s.startsWith(w) && fits(s.slice(w.length)));
  const invented = parts.some((p) => [...MADE_UP].some((w) => w.length > 2 && p.includes(w)));
  return invented && parts.every(fits) ? null : "not a made-up guide id";
}

type Found = { names: Set<string>; ids: Set<string>; sides: Set<string> };
/** The channel and channel group names of an answer, and the words of its games (sides and titles). */
export function channelNames(o: unknown, out: Found = { names: new Set(), ids: new Set(), sides: new Set() }): Found {
  if (Array.isArray(o)) for (const x of o) channelNames(x, out);
  else if (o && typeof o === "object") {
    for (const [k, v] of Object.entries(o)) {
      if (/^(channels|alternateChannels)$/.test(k) && Array.isArray(v)) for (const c of v) if (typeof c?.name === "string") out.names.add(c.name);
      if (k === "channel" && typeof (v as { name?: unknown })?.name === "string") out.names.add((v as { name: string }).name);
      if (k === "title" && typeof v === "string") for (const w of words(v)) out.sides.add(w);
      if (/^(category|groupName|category_name|channel|channelName)$/.test(k) && typeof v === "string") out.names.add(v);
      if (k === "inferredBy" && typeof v === "string") for (const m of v.matchAll(/'([^']+)'/g)) out.names.add(m[1]); // "broadcast x = channel '<name>'"
      if (/^(epgId|epg_id|tvgId|tvg_id)$/.test(k) && typeof v === "string") out.ids.add(v);
      if (/^(home|away)$/.test(k) && typeof (v as { name?: unknown })?.name === "string") for (const w of words((v as { name: string }).name)) out.sides.add(w);
      channelNames(v, out);
    }
  }
  return out;
}

// In test code and comments: a quoted text that starts with a country mark ("NZ: ..." too), or carries a small raised quality mark
const QUOTED = /"([^"\n]*)"|'([^'\n]*)'|`([^`\n]*)`/g;
const TAGGED = /^\s*\|[A-Z]{2,4}\|+\s*\S|^\s*(NZ|AU|UK|US|USA|CA|IE|ZA)\s*[:|]\s*[A-Z]|[ᴴˢ]ᴰ|✪/;
export const taggedTexts = (src: string) => [...src.matchAll(QUOTED)].map((m) => m[1] ?? m[2] ?? m[3]).filter((s) => TAGGED.test(s));

// Assembled here so this file holds no tagged literal itself
const tag = (c: string, rest: string) => `|${c}|` + rest;

test("no channel or group in a test fixture carries a real name", () => {
  const dir = new URL("./fixtures/", import.meta.url);
  let seen = 0;
  for (const f of readdirSync(dir, { recursive: true, encoding: "utf8" }).filter((x) => x.endsWith(".json"))) {
    const { names, ids, sides } = channelNames(JSON.parse(readFileSync(new URL(f, dir), "utf8")));
    [...names].forEach((n, i) => {
      seen++;
      const why = realLooking(n, sides);
      assert.equal(why, null, `${f}: channel name ${i + 1} (${n.length} characters) ${why}`); // the name itself stays out of the public log
    });
    [...ids].forEach((id, i) => assert.equal(realLookingId(id), null, `${f}: guide id ${i + 1} (${id.length} characters) is not made up`));
  }
  assert.ok(seen >= 20, `only ${seen} names found: did the fixtures' shape change?`);
});

test("no country-tagged or quality-marked name in web code or tests is a real one", () => {
  for (const d of ["./", "../src/"]) {
    const dir = new URL(d, import.meta.url);
    for (const f of readdirSync(dir, { recursive: true, encoding: "utf8" }).filter((x) => /\.tsx?$/.test(x) && x !== "madeUpNames.test.ts"))
      for (const s of taggedTexts(readFileSync(new URL(f, dir), "utf8"))) assert.equal(realLooking(s), null, `${f}: a tagged name of ${s.length} characters is not made up`);
  }
});

test("the check itself: made-up names pass, others do not", () => {
  const sides = new Set(["DENVER", "NUGGETS"]);
  for (const ok of [tag("NZ", " ORB SPORTS 1 ᵁᴴᴰ"), tag("AU", "| MAPLE PORTHAVEN"), "HPS | DENVER NUGGETS", "GRIDF 02: VOLA2", tag("QRTV", " VOLA Africa ᵁᴴᴰ"), tag("EN", " ✪ KLO"), "Movies", "Live TV", "NZ: Channel One", "NZ: Orb Sport 1"]) assert.equal(realLooking(ok, sides), null, ok);
  for (const bad of [tag("NZ", " SPORTS 1"), tag("NZ", " PLAINBRAND SPORTS 1 ᵁᴴᴰ"), tag("NZ", " ORB PLAINBRAND 1"), "XYZ | DENVER NUGGETS", "HPS | CHICAGO BULLS", "PLAINBRAND", "NZ: Plainbrand Sport 1"]) assert.notEqual(realLooking(bad, sides), null, bad);
  for (const ok of ["orbsports1.nz", "x:vola2.uk", "lanternsports.uk"]) assert.equal(realLookingId(ok), null, ok);
  for (const bad of ["plainbrand1.nz", "sports1.nz", "orbplainbrand.uk"]) assert.notEqual(realLookingId(bad), null, bad);
  assert.deepEqual(taggedTexts('c("NZ' + ': Plainbrand 1")'), ["NZ: Plainbrand 1"]);
  const inside = channelNames({ matchInfo: { inferredBy: "broadcast x = channel 'Plainbrand 1'; region nz" }, epgId: "plainbrand1.nz", channel: "four" });
  assert.deepEqual([[...inside.names], [...inside.ids]], [["Plainbrand 1", "four"], ["plainbrand1.nz"]]);
  assert.deepEqual(taggedTexts('a("' + tag("UK", " X") + '"); b("plain"); c("X ᴴᴰ")'), [tag("UK", " X"), "X ᴴᴰ"]);
  assert.deepEqual([...channelNames({ a: [{ channel: { name: "one" }, alternateChannels: [{ name: "two" }], home: { name: "Red Side" } }], category: "three" }).names].sort(), ["one", "three", "two"]);
});
