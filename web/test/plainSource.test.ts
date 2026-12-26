import { test } from "node:test";
import assert from "node:assert/strict";
import { pictureWords, soundWords, sourceChoices } from "../src/lib/plainSource.ts";
import type { Way } from "../src/lib/availability.ts";
import type { MediaSource, MediaStream } from "../src/api/jellyfin.ts";

const way = (kind: Way["kind"], key: string): Way => ({ kind, key, title: key, quality: [], detail: null, badge: null });
const file = (...s: Partial<MediaStream>[]) => ({ Id: "x", MediaStreams: s.map((x, Index) => ({ Index, ...x })) }) as MediaSource;
const audio = (Language?: string) => ({ Type: "Audio", Language });
const sub = (Language?: string, IsTextSubtitleStream = true) => ({ Type: "Subtitle", Language, IsTextSubtitleStream });

test("one choice per place, best copy first, internet TV copies counted", () => {
  const c = sourceChoices([way("library", "l"), way("iptv", "a"), way("iptv", "b"), way("downloaded", "d")]);
  assert.deepEqual(c.map((x) => [x.key, x.way.key, x.copies]), [["library", "l", 1], ["iptv", "a", 2]]);
});

test("offline: the saved copy leads and is the library's", () => {
  const c = sourceChoices([way("downloaded", "d"), way("library", "l"), way("iptv", "a")]);
  assert.deepEqual(c.map((x) => x.way.key), ["d", "a"]);
});

test("a request or nothing at all is not a place to play from", () => {
  assert.deepEqual(sourceChoices([way("request", "r")]), []);
  assert.deepEqual(sourceChoices([way("unavailable", "u")]), []);
});

test("picture words; an unknown one says nothing", () => {
  assert.equal(pictureWords(["1080p", "HDR"]), "Sharp HD");
  assert.equal(pictureWords(["4K"]), "Ultra sharp");
  assert.equal(pictureWords(["Dolby Vision"]), null);
  assert.equal(pictureWords([]), null);
});

test("sound: English when the file has it, whatever comes first", () => {
  assert.equal(soundWords(file(audio("jpn"), audio("eng"), sub("fre"), sub("eng"))), "English audio and subtitles");
});

test("sound: never says more than the file does", () => {
  assert.equal(soundWords(file(audio("jpn"), sub("eng"))), "Japanese audio, English subtitles");
  assert.equal(soundWords(file(audio("fra"))), "French audio");
  assert.equal(soundWords(file(audio(undefined), sub("und"))), null);
  assert.equal(soundWords(file(audio("eng"), sub("eng", false))), "English audio"); // picture subtitles do not play here
  assert.equal(soundWords(undefined), null);
});
