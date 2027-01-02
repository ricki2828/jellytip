import assert from "node:assert/strict";
import { test } from "node:test";
import { feedIn, feedName, plainName } from "../src/lib/channelName.ts";
import { livePath } from "../src/lib/iptvPlay.ts";

// The shapes of a real provider's list, with invented names (the same table as the TV's ChannelNameTest)
const bar = (c: string, rest: string) => `|${c}|` + rest;
const shapes: [string, string][] = [
  [bar("NZ", " ORB SPORTS 1"), "ORB SPORTS 1"],
  ["|" + bar("AU", "  Orb Nine"), "Orb Nine"],
  [bar("GENERAL", " ORB TV"), "ORB TV"],
  ["US-P| ORB SPORTS FHD", "ORB SPORTS FHD"],
  ["CA EN: ORB ONE 4K", "ORB ONE 4K"],
  ["(AU) ORB PLAY 100", "ORB PLAY 100"],
  ["VIP: ORB SPORT 2 ᴿᴬᵂ", "ORB SPORT 2 RAW"],
  ["ORB SPORTS ᵁᴴᴰ", "ORB SPORTS UHD"],
  ["ORB | HARBOUR ROCKETS", "ORB · HARBOUR ROCKETS"],
  ["NY | Elmview |  ORB 18", "Elmview · ORB 18"],
  ["ORB: ORB TV HD", "ORB TV HD"],
  ["ORB US 17|  Herons vs. Rockets (2027-01-02 01:28:00)", "ORB US 17 · Herons vs. Rockets"],
  ["Harbour Herons vs Salt Rockets @ Jan 1 8:00 PM :ORB  04", "Harbour Herons vs Salt Rockets · ORB 04"],
  [":Orb Sports  02", "Orb Sports 02"],
  ["####### ORB PPV ⱽᴵᴾ #######", "ORB PPV VIP"],
];

test("the name without the provider's marks, and cleaning twice changes nothing", () => {
  for (const [sent, shown] of shapes) {
    assert.equal(plainName(sent), shown, sent);
    assert.equal(plainName(shown), shown);
  }
  for (const n of ["Orb One", "ORB SPORTS 24/7", "F1: Orb Grand Prix", "Orb 7:30 News", "Ōrb Māori", "Orb+1", ""]) assert.equal(plainName(n), n);
});

test("a game's sheet names the feed, not the game again; the player's title is clean too", () => {
  assert.equal(feedName("ORB US 17|  Herons vs. Rockets (2027-01-02 01:28:00)"), "ORB US 17");
  assert.equal(feedName("Harbour Herons vs Salt Rockets @ Jan 1 8:00 PM :ORB  04"), "ORB 04");
  assert.equal(feedName("ORB | News at Six"), "ORB · News at Six");
  const two = [{ name: "US-P| ORB HD" }, { name: "CA-F| ORB HD" }, { name: "US-P| QIX" }];
  assert.deepEqual(two.map((c) => feedIn(c.name, two)), ["ORB HD (US-P)", "ORB HD (CA-F)", "QIX"]);
  const same = [{ name: "ORB | HERONS" }, { name: "ORB| HERONS" }];
  assert.deepEqual(same.map((c) => feedIn(c.name, same)), ["ORB · HERONS", "ORB · HERONS"]);
  assert.equal(feedName("Herons v Rockets"), "Herons v Rockets");
  assert.ok(livePath("p:1", "ORB | ROCKETS").includes(`&t=${encodeURIComponent("ORB · ROCKETS")}`));
});
