// IPTV external subtitles (design.md step 4): routes & bodies, film clock with/without remux.off,
// untrusted cue rendering, episode change during pending answers, one-at-a-time, Off remembered,
// /play restore, 404/unconfigured vs server errors, live/catch-up/recording omission, debounced nudge.
// Made-up titles, names, and ids only.
import { test, type TestContext } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { cuesAt, parseCueLines, parseVtt } from "../src/lib/vtt.ts";
import {
  classifyIptvSubError,
  extTrackLabel,
  iptvSubFilePath,
  iptvSubGetBody,
  iptvSubSearchPath,
  IptvSubSession,
  iptvSubStateBody,
  iptvSubTarget,
  NUDGE_DEBOUNCE_MS,
  parseIptvGetResult,
  parseIptvSearchResults,
  parsePlaySubtitle,
  type IptvSubSnapshot,
  type IptvSubTransport,
} from "../src/lib/iptvSubtitles.ts";
import { errorMessage, SubtitleError } from "../src/lib/remoteSubtitles.ts";

const FILM = { vod: "a1b2c3d4:m:101" };
const EP1 = { series: "a1b2c3d4:s:55", episode: "a1b2c3d4:e:201" };
const EP2 = { series: "a1b2c3d4:s:55", episode: "a1b2c3d4:e:202" };
const SUB1 = "0123456789abcdef";
const SUB2 = "fedcba9876543210";

const SAMPLE_VTT = `WEBVTT

00:00:10.000 --> 00:00:14.000
Opening line

00:10:12.000 --> 00:10:16.000
<i>Ten minutes in</i>
`;

const flush = async () => {
  for (let i = 0; i < 20; i++) await Promise.resolve();
};

interface RecordedCall {
  kind: "search" | "get" | "vtt" | "state";
  path?: string;
  body?: Record<string, unknown>;
  keepalive?: boolean;
}

const timerContexts = new WeakSet<TestContext>();

function makeHarness(
  t: TestContext,
  handlers: Partial<IptvSubTransport> = {},
  opts: { initialUnavailable?: boolean; initialTarget?: Parameters<typeof iptvSubTarget>[0] } = {},
) {
  if (!timerContexts.has(t)) {
    timerContexts.add(t);
    t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  }
  const calls: RecordedCall[] = [];
  const notes: string[] = [];
  let disabledEmbedded = 0;
  let unavailableCount = 0;
  let latest: IptvSubSnapshot | null = null;

  const transport: IptvSubTransport = {
    search: async (path, signal) => {
      calls.push({ kind: "search", path });
      if (handlers.search) return handlers.search(path, signal);
      return {
        status: 200,
        data: {
          item: FILM.vod,
          language: "eng",
          bestId: "rem-1",
          results: [
            { id: "rem-1", name: "Lantern.Bay.2024.WEB-DL", provider: "MockSubs", format: "SRT", downloads: 1200, rating: 8.5, hearingImpaired: false, forced: false },
          ],
        },
      };
    },
    get: async (body, signal) => {
      calls.push({ kind: "get", body });
      if (handlers.get) return handlers.get(body, signal);
      return {
        status: 200,
        data: { subId: SUB1, language: String(body.language ?? "eng"), label: "Lantern.Bay.2024.WEB-DL", url: `v1/iptv/subs/file/${SUB1}`, cues: 2, cached: false },
      };
    },
    fetchVtt: async (path, signal) => {
      calls.push({ kind: "vtt", path });
      if (handlers.fetchVtt) return handlers.fetchVtt(path, signal);
      return { status: 200, text: SAMPLE_VTT };
    },
    saveState: async (body, keepalive) => {
      calls.push({ kind: "state", body, keepalive });
      if (handlers.saveState) return handlers.saveState(body, keepalive);
      return { status: 200, data: { ...body } };
    },
  };

  const session = new IptvSubSession(
    transport,
    {
      onChange: (snap) => { latest = snap; },
      onDisableEmbedded: () => { disabledEmbedded++; },
      onNote: (msg) => { notes.push(msg); },
      onUnavailable: () => { unavailableCount++; },
    },
    opts,
  );
  latest = session.snapshot;

  const tick = async (ms: number) => {
    t.mock.timers.tick(ms);
    await flush();
  };

  return {
    session,
    calls,
    notes,
    tick,
    snap: () => latest!,
    disabledEmbedded: () => disabledEmbedded,
    unavailableCount: () => unavailableCount,
  };
}

// ---------- 1. Not shown for live, catch-up, recordings ----------

test("iptvSubTarget: only films and episodes, never live, catch-up, or recordings", () => {
  assert.deepEqual(iptvSubTarget(FILM), { item: "a1b2c3d4:m:101" });
  assert.deepEqual(iptvSubTarget(EP1), { item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55" });
  assert.deepEqual(iptvSubTarget({ episode: "a1b2c3d4:e:201" }), { item: "a1b2c3d4:e:201" });
  assert.equal(iptvSubTarget({ channel: "a1b2c3d4:ch9" }), null, "live channel");
  assert.equal(iptvSubTarget({ channel: "a1b2c3d4:ch9", start: 1700000000, stop: 1700003600 }), null, "catch-up");
  assert.equal(iptvSubTarget({ recording: "42" }), null, "recording");
  assert.equal(iptvSubTarget({ vod: "a1b2c3d4:m:101", start: 100 }), null, "catch-up start blocks vod");
  assert.equal(iptvSubTarget({}), null);
  assert.equal(iptvSubTarget(null), null);
});

// ---------- 2. Right routes and bodies ----------

test("routes and bodies match server-subs.py.txt for films and episodes", () => {
  assert.equal(iptvSubSearchPath({ item: "a1b2c3d4:m:101" }, "en"), "v1/iptv/subs/search?item=a1b2c3d4%3Am%3A101&lang=eng");
  assert.equal(
    iptvSubSearchPath({ item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55" }, "fr"),
    "v1/iptv/subs/search?item=a1b2c3d4%3Ae%3A201&series=a1b2c3d4%3As%3A55&lang=fre",
  );
  // One-press Get subtitles: no remoteId
  assert.deepEqual(iptvSubGetBody({ item: "a1b2c3d4:m:101" }, "en"), { item: "a1b2c3d4:m:101", language: "eng" });
  // Choose-from-a-list pick: carries remoteId and series for episodes
  assert.deepEqual(iptvSubGetBody({ item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55" }, "spa", "rem-9"), {
    item: "a1b2c3d4:e:201",
    series: "a1b2c3d4:s:55",
    language: "spa",
    remoteId: "rem-9",
  });
  // VTT file path validation
  assert.equal(iptvSubFilePath(`v1/iptv/subs/file/${SUB1}`), `v1/iptv/subs/file/${SUB1}?fmt=vtt`);
  assert.equal(iptvSubFilePath(SUB1), `v1/iptv/subs/file/${SUB1}?fmt=vtt`);
  assert.equal(iptvSubFilePath("https://evil.example/v1/iptv/subs/file/0123456789abcdef"), null);
  assert.equal(iptvSubFilePath("../etc/passwd"), null);
  assert.equal(iptvSubFilePath("v1/iptv/subs/file/not-hex"), null);
  // State body: strict integer offsetMs, clamped to server range, null subId resets offset to 0
  assert.deepEqual(
    iptvSubStateBody({ item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55" }, { subId: SUB1, language: "eng", label: "Harbour.S01E01", offsetMs: 1499.6 }),
    { item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55", subId: SUB1, language: "eng", label: "Harbour.S01E01", offsetMs: 1500 },
  );
  assert.deepEqual(
    iptvSubStateBody({ item: "a1b2c3d4:m:101" }, { subId: null, offsetMs: 2500 }),
    { item: "a1b2c3d4:m:101", subId: null, offsetMs: 0 },
  );
  assert.equal(iptvSubStateBody({ item: "a1b2c3d4:m:101" }, { subId: SUB1, offsetMs: 999_999 }).offsetMs, 120_000);
  assert.equal(iptvSubStateBody({ item: "a1b2c3d4:m:101" }, { subId: SUB1, offsetMs: -999_999 }).offsetMs, -120_000);
});

test("response parsers handle valid shapes and reject junk", () => {
  const parsedSearch = parseIptvSearchResults({
    item: "a1b2c3d4:m:101",
    language: "eng",
    bestId: "rem-2",
    results: [
      { id: "rem-2", name: "Lantern.Bay.WEB-DL", provider: "MockSubs", format: "srt", downloads: 500, rating: 9.2, hearingImpaired: true, forced: false },
      { name: "missing-id" },
    ],
  });
  assert.equal(parsedSearch.bestId, "rem-2");
  assert.equal(parsedSearch.results.length, 1);
  assert.equal(parsedSearch.results[0].id, "rem-2");
  assert.equal(parsedSearch.results[0].format, "SRT");
  assert.equal(parsedSearch.results[0].hearingImpaired, true);

  assert.equal(parsePlaySubtitle({ subId: SUB1, label: "Lantern", language: "eng", offsetMs: -500, url: `v1/iptv/subs/file/${SUB1}` })?.offsetMs, -500);
  assert.equal(parsePlaySubtitle({ subId: "bad", url: `v1/iptv/subs/file/${SUB1}` }), null);
  assert.equal(parsePlaySubtitle({ subId: SUB1, url: "https://evil.example/x.vtt" }), null);
  assert.equal(parseIptvGetResult({ subId: SUB1, language: "eng", label: "Lantern", url: `v1/iptv/subs/file/${SUB1}`, cues: 12, cached: true })?.cached, true);
  assert.equal(parseIptvGetResult({ subId: "short" }), null);
  assert.equal(extTrackLabel({ label: "Lantern.2024", language: "eng" }), "Lantern.2024");
  assert.equal(extTrackLabel({ label: "", language: "fre" }), "French");
});

// ---------- 3. Clock with and without remux.off ----------

test("subtitle clock follows the film timeline with and without remux.off and delay", () => {
  const cues = parseVtt(SAMPLE_VTT);
  // Direct file (remux.off = 0): element time 12 s shows opening line
  assert.deepEqual(cuesAt(cues, 12, 0, 0).map((c) => c.text), ["Opening line"]);
  // Repackaged stream starting at 600 s (remux.off = 600): element time 13 s = film time 613 s
  assert.deepEqual(cuesAt(cues, 13, 0, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
  // Element time 12 s with remux.off = 600 must NOT show the 10..14 s opening line
  assert.deepEqual(cuesAt(cues, 12, 0, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
  // Positive delay (+2 s = subtitles later): cue 612..616 appears at film time 614..618, so at element 13 + 600 = 613 it is not shown yet
  assert.deepEqual(cuesAt(cues, 13, 2, 600), []);
  assert.deepEqual(cuesAt(cues, 15, 2, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
  // Negative delay (-2 s = subtitles earlier): cue 612..616 appears at film time 610..614, so at element 11 + 600 = 611 it IS shown
  assert.deepEqual(cuesAt(cues, 11, -2, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
});

// ---------- 4. Untrusted subtitle text rendered safely without innerHTML ----------

test("parseCueLines keeps raw HTML/scripts as plain text and only toggles bare <i> italics", () => {
  assert.deepEqual(parseCueLines("<script>alert(1)</script> & <img src=x onerror=y>"), [
    [{ text: "<script>alert(1)</script> & <img src=x onerror=y>", italic: false }],
  ]);
  assert.deepEqual(parseCueLines("<i onclick=bad>nope</i>"), [
    [{ text: "<i onclick=bad>nope", italic: false }],
  ]);
  assert.deepEqual(parseCueLines("Hello <i>world</i>!"), [
    [
      { text: "Hello ", italic: false },
      { text: "world", italic: true },
      { text: "!", italic: false },
    ],
  ]);
  assert.deepEqual(parseCueLines("<i>Line one\nLine two</i>\nPlain"), [
    [{ text: "Line one", italic: true }],
    [{ text: "Line two", italic: true }],
    [{ text: "Plain", italic: false }],
  ]);
  const overlaySrc = readFileSync(new URL("../src/components/SubtitleOverlay.tsx", import.meta.url), "utf8");
  const overlayCode = overlaySrc.replace(/\/\/[^\n]*/g, "").replace(/\/\*[\s\S]*?\*\//g, "");
  assert.doesNotMatch(overlayCode, /dangerouslySetInnerHTML|innerHTML/);
});

// ---------- 5. One-at-a-time & quickGet / pickRemote ----------

test("one-at-a-time: choosing a found subtitle turns embedded off; choosing embedded turns external off", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: EP1 });
  // One-press Get subtitles: sends POST /v1/iptv/subs/get without remoteId, fetches VTT, disables embedded, saves state
  await h.session.quickGet("en");
  assert.equal(h.snap().active, true);
  assert.equal(h.snap().track?.subId, SUB1);
  assert.equal(h.snap().track?.cues.length, 2);
  assert.equal(h.disabledEmbedded(), 1);
  assert.deepEqual(h.calls.map((c) => c.kind), ["get", "vtt", "state"]);
  assert.deepEqual(h.calls[0].body, { item: EP1.episode, series: EP1.series, language: "eng" });
  assert.equal(h.calls[1].path, `v1/iptv/subs/file/${SUB1}?fmt=vtt`);
  assert.deepEqual(h.calls[2].body, { item: EP1.episode, series: EP1.series, subId: SUB1, language: "eng", label: "Lantern.Bay.2024.WEB-DL", offsetMs: 0 });

  // Switching to an embedded stream subtitle turns external off and clears remembered external sub on server
  h.session.pickEmbedded();
  assert.equal(h.snap().active, false);
  assert.equal(h.calls[3].kind, "state");
  assert.deepEqual(h.calls[3].body, { item: EP1.episode, series: EP1.series, subId: null, offsetMs: 0 });

  // Re-picking the loaded external subtitle turns embedded back off and saves state
  h.session.pickExternal();
  assert.equal(h.snap().active, true);
  assert.equal(h.disabledEmbedded(), 2);
  assert.equal(h.calls[4].kind, "state");
  assert.equal(h.calls[4].body?.subId, SUB1);
});

test("Find subtitles dialog search + pick sends remoteId and turns subtitle on", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: EP1 });
  const results = await h.session.search("en");
  assert.equal(results.length, 1);
  assert.equal(h.calls[0].kind, "search");
  assert.equal(h.calls[0].path, "v1/iptv/subs/search?item=a1b2c3d4%3Ae%3A201&series=a1b2c3d4%3As%3A55&lang=eng");

  const picked = await h.session.pickRemote(results[0], "eng");
  assert.deepEqual(picked, { listed: true, turnedOn: true });
  assert.equal(h.snap().active, true);
  assert.equal(h.disabledEmbedded(), 1);
  assert.deepEqual(h.calls[1].body, { item: EP1.episode, series: EP1.series, language: "eng", remoteId: "rem-1" });
});

// ---------- 6. Off remembered ----------

test("Off switches external off, cancels pending nudge, and persists subId: null", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  h.session.nudge(1);
  h.session.pickOff();
  assert.equal(h.snap().active, false);
  const stateCalls = h.calls.filter((c) => c.kind === "state");
  assert.equal(stateCalls.length, 2);
  assert.deepEqual(stateCalls[1].body, { item: FILM.vod, subId: null, offsetMs: 0 });
  // Advance past debounce: the cancelled nudge must NEVER overwrite Off
  await h.tick(5000);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, 2);

  // Reopening when /play returns no subtitle (because Off was saved) keeps subtitles off with zero VTT fetch
  const h2 = makeHarness(t, {}, { initialTarget: FILM });
  await h2.session.restoreFromPlay(null);
  assert.equal(h2.snap().active, false);
  assert.equal(h2.snap().track, null);
  assert.equal(h2.calls.length, 0);
});

// ---------- 7. Restore from /v1/iptv/play ----------

test("restore loads VTT, applies offsetMs, disables embedded, and is not clobbered by remux seek reconnect", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.restoreFromPlay({
    subId: SUB2,
    label: "Lantern.Bay.2024.BluRay",
    language: "eng",
    offsetMs: 1500,
    url: `v1/iptv/subs/file/${SUB2}`,
  });
  assert.equal(h.snap().active, true);
  assert.equal(h.snap().track?.subId, SUB2);
  assert.equal(h.snap().delay, 1.5);
  assert.equal(h.disabledEmbedded(), 1);
  assert.deepEqual(h.calls.map((c) => c.kind), ["vtt"]);
  assert.equal(h.calls[0].path, `v1/iptv/subs/file/${SUB2}?fmt=vtt`);

  // User nudges +0.5 s -> 2.0 s, then a remux seek calls setTarget(same film) and restoreFromPlay(old server 1500 ms)
  h.session.nudge(1);
  assert.equal(h.snap().delay, 2.0);
  h.session.setTarget({ vod: FILM.vod }); // same film, new object
  await h.session.restoreFromPlay({
    subId: SUB2,
    label: "Lantern.Bay.2024.BluRay",
    language: "eng",
    offsetMs: 1500,
    url: `v1/iptv/subs/file/${SUB2}`,
  });
  assert.equal(h.snap().delay, 2.0, "remux seek must not overwrite in-session delay");
  assert.equal(h.calls.filter((c) => c.kind === "vtt").length, 1, "remux seek must not refetch VTT");
});

// ---------- 8. Episode change during a pending answer ----------

test("changing episode while quickGet or restore is pending never shows the old episode's subtitle", async (t) => {
  let resolveGet!: (v: { status: number; data: unknown }) => void;
  const h = makeHarness(
    t,
    {
      get: () => new Promise((res) => { resolveGet = res; }),
    },
    { initialTarget: EP1 },
  );
  const pending = h.session.quickGet("eng");
  assert.equal(h.snap().busy, true);

  // Switch to episode 2 while episode 1's POST /get is still in flight
  h.session.setTarget(EP2);
  assert.equal(h.snap().busy, false);
  assert.equal(h.snap().target?.item, EP2.episode);

  // Old episode 1 answer arrives late
  resolveGet({
    status: 200,
    data: { subId: SUB1, language: "eng", label: "Harbour.S01E01", url: `v1/iptv/subs/file/${SUB1}`, cues: 2, cached: false },
  });
  await pending;
  await flush();

  assert.equal(h.snap().active, false, "old episode subtitle must not activate");
  assert.equal(h.snap().track, null, "old episode track must not appear");
  assert.equal(h.disabledEmbedded(), 0);
  assert.equal(h.calls.filter((c) => c.kind === "vtt").length, 0);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, 0);
  assert.deepEqual(h.notes, []);
});

test("changing episode while VTT fetch is pending drops the old episode's cues", async (t) => {
  let resolveVtt!: (v: { status: number; text: string | null }) => void;
  const h = makeHarness(
    t,
    {
      fetchVtt: () => new Promise((res) => { resolveVtt = res; }),
    },
    { initialTarget: EP1 },
  );
  const restoring = h.session.restoreFromPlay({
    subId: SUB1,
    label: "Harbour.S01E01",
    language: "eng",
    offsetMs: 500,
    url: `v1/iptv/subs/file/${SUB1}`,
  });
  assert.equal(h.session.holdsSubtitles, true);

  // Switch to episode 2 before episode 1's VTT finishes
  h.session.setTarget(EP2);
  assert.equal(h.session.holdsSubtitles, false);

  resolveVtt({ status: 200, text: SAMPLE_VTT });
  await restoring;
  await flush();

  assert.equal(h.snap().active, false);
  assert.equal(h.snap().track, null);
  assert.equal(h.disabledEmbedded(), 0);
});

// ---------- 9. 404 / unconfigured vs real server errors ----------

test("404 (no routes) and code 'unconfigured' hide search buttons with a plain sentence; other errors show server sentence", async (t) => {
  // Missing routes (404 without code:"not_found")
  assert.deepEqual(classifyIptvSubError(404, null), {
    unavailable: true,
    message: "Subtitles for IPTV aren't available on this server yet.",
    kind: "notfound",
  });
  assert.equal(classifyIptvSubError(404, { error: "not found" }).unavailable, true);

  // Unconfigured provider (503 code:"unconfigured")
  assert.deepEqual(classifyIptvSubError(503, { error: "Subtitles for IPTV aren't set up yet", code: "unconfigured" }), {
    unavailable: true,
    message: "Subtitles for IPTV aren't set up yet",
    kind: "server",
  });

  // Real server errors keep search available and show server's exact sentence
  for (const [status, data] of [
    [404, { error: "No subtitles found for this title", code: "not_found" }],
    [422, { error: "no TMDB id for this title", code: "no_tmdb" }],
    [429, { error: "Too many subtitle searches. Try again in an hour.", code: "rate_limited" }],
    [502, { error: "Subtitle file from provider could not be used.", code: "bad_subtitle" }],
  ] as const) {
    const info = classifyIptvSubError(status, data);
    assert.equal(info.unavailable, false, `status ${status} ${data.code}`);
    assert.equal(info.message, data.error);
  }

  // On press with 404: marks unavailable and shows plain sentence
  const h404 = makeHarness(t, { get: async () => ({ status: 404, data: null }) }, { initialTarget: FILM });
  await h404.session.quickGet("eng");
  assert.equal(h404.snap().unavailable, true);
  assert.equal(h404.unavailableCount(), 1);
  assert.match(h404.notes[0], /aren't available on this server/);

  // On dialog search with code:"unconfigured": marks unavailable and throws SubtitleError with server's sentence + unavailable=true
  const hUnconf = makeHarness(
    t,
    { search: async () => ({ status: 503, data: { error: "Subtitles for IPTV aren't set up yet", code: "unconfigured" } }) },
    { initialTarget: FILM },
  );
  await assert.rejects(
    hUnconf.session.search("eng"),
    (e: unknown) => e instanceof SubtitleError && e.unavailable === true && errorMessage(e) === "Subtitles for IPTV aren't set up yet",
  );
  assert.equal(hUnconf.snap().unavailable, true);
  assert.equal(hUnconf.unavailableCount(), 1);

  // Real error (422 no_tmdb): keeps search available and surfaces the server's sentence
  const hErr = makeHarness(
    t,
    { get: async () => ({ status: 422, data: { error: "no TMDB id for this title", code: "no_tmdb" } }) },
    { initialTarget: FILM },
  );
  await hErr.session.quickGet("eng");
  assert.equal(hErr.snap().unavailable, false);
  assert.equal(hErr.notes[0], "no TMDB id for this title");
});

// ---------- 10. Nudge debounced 1.5 s and saved once (including on leave & episode change) ----------

test("nudge waits 1.5 s after the last press and saves once with the final offsetMs", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.nudge(1); // +0.5 s
  await h.tick(800);
  h.session.nudge(1); // +1.0 s
  await h.tick(800);
  h.session.nudge(1); // +1.5 s
  await h.tick(800);
  h.session.nudge(-1); // +1.0 s
  assert.equal(h.snap().delay, 1.0);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, baseStates, "nothing saved before 1.5 s of quiet");

  await h.tick(NUDGE_DEBOUNCE_MS - 1);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, baseStates, "1499 ms: not yet");

  await h.tick(1);
  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, baseStates + 1, "saved exactly once");
  assert.deepEqual(states[states.length - 1].body, {
    item: FILM.vod,
    subId: SUB1,
    language: "eng",
    label: "Lantern.Bay.2024.WEB-DL",
    offsetMs: 1000,
  });

  // Reset delay back to 0 saves once after 1.5 s
  h.session.resetDelay();
  assert.equal(h.snap().delay, 0);
  await h.tick(NUDGE_DEBOUNCE_MS);
  const afterReset = h.calls.filter((c) => c.kind === "state");
  assert.equal(afterReset.length, baseStates + 2);
  assert.equal(afterReset[afterReset.length - 1].body?.offsetMs, 0);
});

test("leaving the player flushes a pending nudge once with keepalive and cancels the timer", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.nudge(-1); // -0.5 s
  await h.tick(400);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, baseStates);

  // pagehide + unmount: both call flush/leave, must only post once
  h.session.flushNudge(true);
  h.session.leave(true);
  await h.tick(5000);

  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, baseStates + 1);
  assert.equal(states[states.length - 1].body?.offsetMs, -500);
  assert.equal(states[states.length - 1].keepalive, true);
});

test("switching episodes flushes any pending nudge under the OLD episode id, never the new one", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: EP1 });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.nudge(1); // +0.5 s on EP1
  await h.tick(300);
  h.session.setTarget(EP2);
  await h.tick(5000);

  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, baseStates + 1);
  assert.equal(states[states.length - 1].body?.item, EP1.episode);
  assert.equal(states[states.length - 1].body?.series, EP1.series);
  assert.equal(states[states.length - 1].body?.offsetMs, 500);
});

// ---------- 11. Structural guards in IptvPlayer.tsx ----------

test("IptvPlayer wires SubtitleOverlay with remux.off, hides auto-match, and leaves NativeIptvPlayer untouched", () => {
  const src = readFileSync(new URL("../src/screens/iptv/IptvPlayer.tsx", import.meta.url), "utf8");
  const splitAt = src.indexOf("function NativeIptvPlayer(");
  assert.ok(splitAt > 0);
  const webPart = src.slice(0, splitAt);
  const nativePart = src.slice(splitAt);

  // Web player passes remux?.off ?? 0 into SubtitleOverlay
  assert.match(webPart, /<SubtitleOverlay[^>]*timeOffset=\{remux\?\.off \?\? 0\}/);
  // Auto-match timing is NOT shown in step 4
  assert.match(webPart, /canMatch:\s*false/);
  // Search options and timing are gated on subTarget (films & episodes only)
  assert.match(webPart, /getSubtitles=\{subTarget && !subSnap\.unavailable/);
  assert.match(webPart, /findSubtitles=\{subTarget && !subSnap\.unavailable/);
  assert.match(webPart, /timing=\{subTarget && subSnap\.active/);
  assert.match(webPart, /Reset delay \(\{subSnap\.delay\.toFixed\(1\)\} s\)/);
  // Phone native player does not show broken subtitle UI options
  assert.doesNotMatch(nativePart, /SubtitleSearchDialog|SubtitleOverlay|getSubtitles|findSubtitles/);
});
