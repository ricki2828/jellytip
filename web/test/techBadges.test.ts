import { test } from "node:test";
import assert from "node:assert/strict";
import { detailBadges, fileBadges, parseTech, registerTechs, technicalBadges, techOf, tileBadges } from "../src/lib/techBadges.ts";

test("parse: known values only, upper-cased, once", () => {
  assert.deepEqual(parseTech(["4k", "DV", "dv", "imax", "3d", "junk", 3, null, "atmos"]), ["4K", "DV", "IMAX", "3D", "ATMOS"]);
  assert.deepEqual(parseTech("4K"), []);
  assert.deepEqual(parseTech(undefined), []);
});

test("tile: one video (4K folded in) + one object-audio badge", () => {
  assert.deepEqual(tileBadges(["4K", "DV", "HDR", "ATMOS", "TRUEHD"]), ["4K DV", "ATMOS"]);
  assert.deepEqual(tileBadges(["4K", "HDR", "DTSX"]), ["4K HDR", "DTS:X"]);
  assert.deepEqual(tileBadges(["HDR10+"]), ["HDR10+"]);
  assert.deepEqual(tileBadges(["4K"]), ["4K"]);
  assert.deepEqual(tileBadges(["TRUEHD", "DTSHDMA"]), []);
  assert.deepEqual(tileBadges(["4K", "3D", "IMAX"]), ["4K"]);
  assert.deepEqual(tileBadges([]), []);
});

test("details: picture formats and Atmos in contract order, no other sound format", () => {
  assert.deepEqual(detailBadges(["ATMOS", "4K", "TRUEHD", "DV"]), ["4K", "Dolby Vision", "Dolby Atmos"]);
  assert.deepEqual(detailBadges(["HDR", "HDR10+", "DTSX"]), ["HDR10+", "HDR"]);
  assert.deepEqual(detailBadges(["IMAX", "HDR", "3D", "4K", "ATMOS"]), ["4K", "3D", "HDR", "IMAX", "Dolby Atmos"]);
  assert.deepEqual(detailBadges(["3D"]), ["3D"]);
  assert.deepEqual(detailBadges(["DTSHDMA"]), []);
  assert.deepEqual(technicalBadges(["ATMOS", "4K", "TRUEHD", "DTSX", "DTSHDMA"]), ["DTS:X", "TrueHD", "DTS-HD MA"]);
});

test("file labels: picture size and range only, no codecs or sound", () => {
  const file = (video: object, audio: object = { Codec: "eac3", Channels: 6, IsDefault: true }) =>
    fileBadges({ MediaSources: [{ Id: "s", MediaStreams: [{ Type: "Video", Index: 0, ...video }, { Type: "Audio", Index: 1, ...audio }] }] } as unknown as Parameters<typeof fileBadges>[0]);
  assert.deepEqual(file({ Width: 3840, Codec: "hevc", VideoRangeType: "HDR10" }), ["4K", "HDR"]);
  assert.deepEqual(file({ Width: 3840, Codec: "hevc", VideoRangeType: "DOVIWithHDR10" }), ["4K", "Dolby Vision"]);
  assert.deepEqual(file({ Width: 1920, Codec: "h264", VideoRangeType: "SDR" }), ["1080p"]);
  assert.deepEqual(file({ Width: 1280, Codec: "av1" }), ["720p"]);
  assert.deepEqual(file({ Width: 720, Codec: "mpeg2video" }), ["SD"]);
  assert.deepEqual(file({ Codec: "hevc" }), []);
  assert.deepEqual(fileBadges({}), []);
});

test("registry: maps from payloads, junk ignored, empty list clears", () => {
  registerTechs({ a: ["4K", "ATMOS"], b: "nope", c: [] });
  registerTechs(null);
  registerTechs(["x"]);
  assert.deepEqual(techOf("a"), ["4K", "ATMOS"]);
  assert.deepEqual(techOf("b"), []);
  registerTechs({ a: [] });
  assert.deepEqual(techOf("a"), []);
  assert.deepEqual(techOf(null), []);
});
