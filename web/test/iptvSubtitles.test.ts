// IPTV external subtitles (design.md step 4): routes & bodies, film clock with/without remux.off,
// untrusted cue rendering, episode change during pending answers, single-subtitle invariant,
// Off & mid-restore embedded picks, /play restore, 404/unconfigured vs server errors & timeouts,
// ±120 s offsets, live/catch-up/recording omission, debounced nudge, API transport, and UI components.
// Made-up titles, names, and ids only.
import { test, type TestContext } from "node:test";
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { rolldown } from "rolldown";
import { cuesAt, parseCueLines, parseVtt } from "../src/lib/vtt.ts";
import {
  applyIptvSubtitlePick,
  clampIptvDelay,
  classifyIptvSubError,
  extTrackLabel,
  flushIptvPlayerLeave,
  iptvOverlayKey,
  iptvSubFilePath,
  iptvSubGetBody,
  iptvSubSearchPath,
  IptvSubSession,
  iptvSubStateBody,
  iptvSubTarget,
  NUDGE_DEBOUNCE_MS,
  OFFSET_MAX_SEC,
  OFFSET_MIN_SEC,
  parseIptvGetResult,
  parseIptvSearchResults,
  parsePlaySubtitle,
  resolveEmbeddedSubtitle,
  stepIptvDelay,
  SUB_FILE_TIMEOUT_MS,
  SUB_TIMEOUT_MESSAGE,
  type IptvSubSnapshot,
  type IptvSubTransport,
} from "../src/lib/iptvSubtitles.ts";
import { dialogControls, DOWNLOAD_TIMEOUT_MS, errorMessage, SEARCH_TIMEOUT_MS, SubtitleError } from "../src/lib/remoteSubtitles.ts";
import { NUDGE_MAX } from "../src/lib/subSync.ts";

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

async function loadComponent(relPath: string): Promise<Record<string, any>> {
  const bundle = await rolldown({
    input: new URL(relPath, import.meta.url).pathname,
    external: ["react", "react/jsx-runtime"],
    transform: { jsx: { runtime: "automatic" } },
    plugins: [{ name: "no-css", load: (id) => (id.endsWith(".css") ? { code: "", moduleType: "js" } : null) }],
  });
  const out = await bundle.generate({ format: "cjs" });
  await bundle.close();
  const mod = { exports: {} as Record<string, any> };
  new Function("require", "module", "exports", out.output[0].code)(createRequire(import.meta.url), mod, mod.exports);
  return mod.exports;
}

async function loadIptvApi(): Promise<Record<string, any>> {
  const stubs: Record<string, string> = {
    "@capacitor/core": "export const CapacitorHttp = { get: async () => ({ status: 500, data: null }) };",
    "./jellyfin": "export const getSession = () => ({ token: 'tok-test', userId: 'u1' }); export const uid = () => 'u1';",
    "./companion": "export const COMPANION_BASE = 'http://localhost/jellytip-api';",
    "./companionCall": "export const companionCall = async () => ({ status: 404, data: null });",
    "./loginHealth": "export const noteLogin = () => {};",
    "../lib/native": "export const SERVER_ORIGIN = ''; export const isNative = false; export const nativeGetJson = async () => ({ status: 0, data: null }); export const nativePostJson = async () => ({ status: 0, data: null });",
  };
  const bundle = await rolldown({
    input: new URL("../src/api/iptv.ts", import.meta.url).pathname,
    plugins: [
      {
        name: "api-stubs",
        resolveId: (id) => (id in stubs ? `\0${id}` : null),
        load: (id) => (id.startsWith("\0") ? { code: stubs[id.slice(1)], moduleType: "js" } : null),
      },
    ],
  });
  const out = await bundle.generate({ format: "cjs" });
  await bundle.close();
  const mod = { exports: {} as Record<string, any> };
  const fakeWindow = { addEventListener: () => {}, dispatchEvent: () => true };
  new Function("require", "module", "exports", "window", out.output[0].code)(
    createRequire(import.meta.url),
    mod,
    mod.exports,
    fakeWindow,
  );
  return mod.exports;
}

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
        data: { subId: SUB1, language: String(body.language ?? "eng"), label: "Lantern.Bay.2024.WEB-DL", url: `v1/iptv/subs/file/${SUB1}` },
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
  assert.deepEqual(iptvSubGetBody({ item: "a1b2c3d4:m:101" }, "en"), { item: "a1b2c3d4:m:101", language: "eng" });
  assert.deepEqual(iptvSubGetBody({ item: "a1b2c3d4:e:201", series: "a1b2c3d4:s:55" }, "spa", "rem-9"), {
    item: "a1b2c3d4:e:201",
    series: "a1b2c3d4:s:55",
    language: "spa",
    remoteId: "rem-9",
  });
  assert.equal(iptvSubFilePath(`v1/iptv/subs/file/${SUB1}`), `v1/iptv/subs/file/${SUB1}?fmt=vtt`);
  assert.equal(iptvSubFilePath(SUB1), `v1/iptv/subs/file/${SUB1}?fmt=vtt`);
  assert.equal(iptvSubFilePath("https://evil.example/v1/iptv/subs/file/0123456789abcdef"), null);
  assert.equal(iptvSubFilePath("../etc/passwd"), null);
  assert.equal(iptvSubFilePath("v1/iptv/subs/file/not-hex"), null);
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

test("response parsers handle valid shapes, omit unused fields, and reject junk", () => {
  const results = parseIptvSearchResults({
    item: "a1b2c3d4:m:101",
    language: "eng",
    bestId: "rem-2",
    results: [
      { id: "rem-2", name: "Lantern.Bay.WEB-DL", provider: "MockSubs", format: "srt", downloads: 500, rating: 9.2, hearingImpaired: true, forced: false },
      { name: "missing-id" },
    ],
  });
  assert.equal(Array.isArray(results), true);
  assert.equal(results.length, 1);
  assert.equal(results[0].id, "rem-2");
  assert.equal(results[0].format, "SRT");
  assert.equal(results[0].hearingImpaired, true);

  assert.equal(parsePlaySubtitle({ subId: SUB1, label: "Lantern", language: "eng", offsetMs: -500, url: `v1/iptv/subs/file/${SUB1}` })?.offsetMs, -500);
  assert.equal(parsePlaySubtitle({ subId: "bad", url: `v1/iptv/subs/file/${SUB1}` }), null);
  assert.equal(parsePlaySubtitle({ subId: SUB1, url: "https://evil.example/x.vtt" }), null);
  const got = parseIptvGetResult({ subId: SUB1, language: "eng", label: "Lantern", url: `v1/iptv/subs/file/${SUB1}`, cues: 12, cached: true });
  assert.deepEqual(got, { subId: SUB1, language: "eng", label: "Lantern", url: `v1/iptv/subs/file/${SUB1}` });
  assert.equal(parseIptvGetResult({ subId: "short" }), null);
  assert.equal(extTrackLabel({ label: "Lantern.2024", language: "eng" }), "Lantern.2024");
  assert.equal(extTrackLabel({ label: "", language: "fre" }), "French");
});

// ---------- 3. Clock with and without remux.off & real SubtitleOverlay rendering (Part B #8) ----------

test("SubtitleOverlay renders cues using timeOffset (remux.off), delay, and escapes untrusted HTML", async () => {
  const cues = parseVtt(SAMPLE_VTT);
  // Pure cuesAt checks
  assert.deepEqual(cuesAt(cues, 12, 0, 0).map((c) => c.text), ["Opening line"]);
  assert.deepEqual(cuesAt(cues, 13, 0, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
  assert.deepEqual(cuesAt(cues, 13, 2, 600), []);
  assert.deepEqual(cuesAt(cues, 15, 2, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);
  assert.deepEqual(cuesAt(cues, 11, -2, 600).map((c) => c.text), ["<i>Ten minutes in</i>"]);

  // Actual SubtitleOverlay component rendered via react-dom/server (catches Part B #8: timeOffset=0)
  const { SubtitleOverlay } = await loadComponent("../src/components/SubtitleOverlay.tsx");
  const at13Direct = renderToStaticMarkup(createElement(SubtitleOverlay, { videoRef: { current: { currentTime: 13 } }, cues, delay: 0, timeOffset: 0 }));
  assert.equal(at13Direct, '<div class="subs"><div>Opening line</div></div>');
  const at13Remux = renderToStaticMarkup(createElement(SubtitleOverlay, { videoRef: { current: { currentTime: 13 } }, cues, delay: 0, timeOffset: 600 }));
  assert.equal(at13Remux, '<div class="subs"><div><i>Ten minutes in</i></div></div>');
  const at13Delayed = renderToStaticMarkup(createElement(SubtitleOverlay, { videoRef: { current: { currentTime: 13 } }, cues, delay: 2, timeOffset: 600 }));
  assert.equal(at13Delayed, "");

  // XSS: raw <script> and attributes must render as escaped text, never HTML tags
  const xssCues = [{ start: 0, end: 10, text: "<script>alert(1)</script> & <i>ok</i>" }];
  const xssHtml = renderToStaticMarkup(createElement(SubtitleOverlay, { videoRef: { current: { currentTime: 5 } }, cues: xssCues, delay: 0, timeOffset: 0 }));
  assert.equal(xssHtml, '<div class="subs"><div>&lt;script&gt;alert(1)&lt;/script&gt; &amp; <i>ok</i></div></div>');
  assert.doesNotMatch(xssHtml, /<script>/i);

  assert.deepEqual(parseCueLines("<i onclick=bad>nope</i>"), [[{ text: "<i onclick=bad>nope", italic: false }]]);
  assert.deepEqual(parseCueLines("<i>Line one\nLine two</i>\nPlain"), [
    [{ text: "Line one", italic: true }],
    [{ text: "Line two", italic: true }],
    [{ text: "Plain", italic: false }],
  ]);
});

// ---------- 4. Single-subtitle invariant (P1 + Part B #4 & #5) ----------

test("P1 + Part B #4: resolveEmbeddedSubtitle enforces at most one subtitle in every arrival order and track-list change", async (t) => {
  // Rule checks
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: true, holdsSubtitles: true, embeddedShowing: true }),
    -1,
    "late-arriving or changed embedded track must be disabled while external is active",
  );
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: true, holdsSubtitles: true, embeddedShowing: false, autoPick: 0 }),
    null,
    "autoTracks must not enable embedded when external is active",
  );
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: false, holdsSubtitles: true, embeddedShowing: false, autoPick: 0 }),
    null,
    "autoTracks must not enable embedded while external restore is in flight (Part B #4)",
  );
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: false, holdsSubtitles: false, embeddedShowing: false, autoPick: 0 }),
    0,
    "autoTracks enables embedded normally when no external subtitle is held",
  );
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: false, holdsSubtitles: false, embeddedShowing: true }),
    null,
    "embedded track stays on when external is inactive",
  );

  // Arrival order A: fast VTT finishes BEFORE HLS DEFAULT=YES track list arrives, then track list changes again later
  let embeddedTrack = -1;
  const hFast = makeHarness(t, {}, { initialTarget: FILM });
  await hFast.session.restoreFromPlay({ subId: SUB1, label: "Fast.VTT", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  assert.equal(hFast.snap().active, true);
  assert.equal(embeddedTrack, -1);

  // Stream tracks arrive late with DEFAULT=YES -> embeddedTrack flips to 0; single rule disables it immediately
  embeddedTrack = 0;
  const actionOnLate = resolveEmbeddedSubtitle({ externalActive: hFast.snap().active, holdsSubtitles: hFast.session.holdsSubtitles, embeddedShowing: embeddedTrack >= 0 });
  if (actionOnLate != null) embeddedTrack = actionOnLate;
  assert.equal(embeddedTrack, -1, "late DEFAULT=YES track disabled");
  assert.equal(hFast.snap().active, true);

  // Track list changes mid-playback and enables track 1 -> single rule disables it again
  embeddedTrack = 1;
  const actionOnChange = resolveEmbeddedSubtitle({ externalActive: hFast.snap().active, holdsSubtitles: hFast.session.holdsSubtitles, embeddedShowing: embeddedTrack >= 0 });
  if (actionOnChange != null) embeddedTrack = actionOnChange;
  assert.equal(embeddedTrack, -1, "changed track list disabled while external active");

  // Arrival order B: HLS DEFAULT=YES arrives FIRST while VTT is slow; VTT arrives later and disables embedded
  let resolveSlowVtt!: (v: { status: number; text: string | null }) => void;
  embeddedTrack = -1;
  const hSlow = makeHarness(t, { fetchVtt: () => new Promise((r) => { resolveSlowVtt = r; }) }, { initialTarget: FILM });
  const slowRestore = hSlow.session.restoreFromPlay({ subId: SUB2, label: "Slow.VTT", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB2}` });
  // Stream tracks arrive while VTT is still pending: autoTracks is blocked, default-on embedded shows alone (count = 1)
  embeddedTrack = 0;
  assert.equal(hSlow.snap().active, false);
  assert.equal(
    resolveEmbeddedSubtitle({ externalActive: hSlow.snap().active, holdsSubtitles: hSlow.session.holdsSubtitles, embeddedShowing: true, autoPick: 1 }),
    null,
    "autoTracks blocked during restore",
  );
  // Slow VTT arrives -> onDisableEmbedded fires, embedded turns off, external turns on (count = 1)
  resolveSlowVtt({ status: 200, text: SAMPLE_VTT });
  await slowRestore;
  assert.equal(hSlow.disabledEmbedded(), 1);
  assert.equal(hSlow.snap().active, true);
});

test("Part B #5: applyIptvSubtitlePick switches cleanly between external, embedded, and Off (never two at once)", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: EP1 });
  const choices = [{ index: 0, label: "English · en", active: false, lang: "en", name: "English" }];
  let embedded = -1;
  const overlapSeen: boolean[] = [];
  const selectEmbedded = (idx: number) => {
    embedded = idx;
    if (idx >= 0 && h.snap().active) overlapSeen.push(true);
  };

  await h.session.quickGet("en");
  assert.equal(h.snap().active, true);
  assert.equal(h.disabledEmbedded(), 1);

  // Pick embedded track 0: external MUST be turned off before selectEmbedded(0) runs
  const embPick = applyIptvSubtitlePick("0", choices, h.session, selectEmbedded);
  assert.deepEqual(overlapSeen, [], "external must be off before embedded turns on");
  assert.equal(h.snap().active, false);
  assert.equal(embedded, 0);
  assert.deepEqual(embPick, { index: 0, lang: "en", name: "English" });

  // Pick external track back: disables embedded and activates external
  const extPick = applyIptvSubtitlePick(`ext:${SUB1}`, choices, h.session, selectEmbedded);
  assert.deepEqual(extPick, { off: true });
  assert.equal(h.snap().active, true);
  assert.equal(h.disabledEmbedded(), 2);

  // Pick Off: disables both
  const offPick = applyIptvSubtitlePick(null, choices, h.session, selectEmbedded);
  assert.deepEqual(offPick, { off: true });
  assert.equal(embedded, -1);
  assert.equal(h.snap().active, false);
});

// ---------- 5. P2: Picking embedded mid-restore clears saved external sub ----------

test("P2: picking embedded subtitle mid-restore aborts VTT and saves subId: null so reload does not bring external back", async (t) => {
  let resolveVtt!: (v: { status: number; text: string | null }) => void;
  let vttSignal: AbortSignal | undefined;
  const h = makeHarness(
    t,
    {
      fetchVtt: (_path, signal) => {
        vttSignal = signal;
        return new Promise((res) => { resolveVtt = res; });
      },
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
  assert.equal(h.snap().active, false);
  assert.equal(h.snap().track, null);

  // User picks embedded subtitle while restore is still fetching VTT
  h.session.pickEmbedded();
  assert.equal(vttSignal?.aborted, true, "in-flight VTT fetch aborted");
  assert.equal(h.session.holdsSubtitles, false);
  const stateCalls = h.calls.filter((c) => c.kind === "state");
  assert.equal(stateCalls.length, 1, "must persist subId: null even mid-restore");
  assert.deepEqual(stateCalls[0].body, { item: EP1.episode, series: EP1.series, subId: null, offsetMs: 0 });

  // Late VTT answer must be ignored
  resolveVtt({ status: 200, text: SAMPLE_VTT });
  await restoring;
  assert.equal(h.snap().active, false);
  assert.equal(h.snap().track, null);
});

// ---------- 6. P2: "Get subtitles" immediate feedback, busy state in TrackMenu, and success note ----------

test("P2: quickGet emits immediate note, prevents duplicate press while busy, and names the turned-on subtitle", async (t) => {
  let resolveGet!: (v: { status: number; data: unknown }) => void;
  const h = makeHarness(
    t,
    { get: () => new Promise((r) => { resolveGet = r; }) },
    { initialTarget: EP1 },
  );

  const p1 = h.session.quickGet("en");
  assert.equal(h.snap().busy, true);
  assert.deepEqual(h.notes, ["Searching for subtitles…"], "immediate note when Get subtitles starts");

  // Second press while busy is ignored (no second request or duplicate note)
  await h.session.quickGet("en");
  assert.equal(h.calls.filter((c) => c.kind === "get").length, 1);
  assert.equal(h.notes.length, 1);

  resolveGet({
    status: 200,
    data: { subId: SUB1, language: "eng", label: "Lantern.Bay.2024.WEB-DL", url: `v1/iptv/subs/file/${SUB1}` },
  });
  await p1;

  assert.equal(h.snap().busy, false);
  assert.equal(h.snap().active, true);
  assert.equal(h.disabledEmbedded(), 1);
  assert.equal(h.notes[1], 'Added "Lantern.Bay.2024.WEB-DL" and turned it on.');
  assert.deepEqual(h.calls.map((c) => c.kind), ["get", "vtt", "state"]);
  assert.deepEqual(h.calls[0].body, { item: EP1.episode, series: EP1.series, language: "eng" });
});

test("P2: TrackMenu reflects getSubtitlesBusy with busy label and disabled button", async () => {
  const { TrackMenu } = await loadComponent("../src/components/TrackMenu.tsx");
  const baseProps = {
    open: true,
    onOpenChange: () => {},
    audio: [],
    subtitles: [],
    subtitlesOff: true,
    onPickAudio: () => {},
    onPickSubtitle: () => {},
    prefs: { size: "M", background: "shadow", offset: 0 },
    onPrefs: () => {},
    barClassName: "bar",
    menuClassName: "menu",
    getSubtitles: () => {},
  };

  const idleHtml = renderToStaticMarkup(createElement(TrackMenu, { ...baseProps, getSubtitlesBusy: false }));
  assert.match(idleHtml, />Get subtitles<\/button>/);
  assert.doesNotMatch(idleHtml, /disabled=""[^>]*>Get subtitles/);

  const busyHtml = renderToStaticMarkup(createElement(TrackMenu, { ...baseProps, getSubtitlesBusy: true }));
  assert.match(busyHtml, /disabled=""[^>]*aria-busy="true"[^>]*>Searching for subtitles…<\/button>/);
  assert.doesNotMatch(busyHtml, />Get subtitles<\/button>/);
});

// ---------- 7. Find subtitles dialog & Part B #7 (dialogControls) ----------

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

test("Part B #7: dialogControls hides languages, list, and Try again on unavailable errors, keeps them on retryable errors", () => {
  const unavailSearch = dialogControls({
    phase: "error",
    seq: 1,
    language: "eng",
    action: "search",
    error: new SubtitleError("notfound", 404, "Subtitles for IPTV aren't available on this server yet.", true),
    results: [],
  });
  assert.equal(unavailSearch.unavailableError, true);
  assert.equal(unavailSearch.showLanguages, false);
  assert.equal(unavailSearch.showRetry, false);
  assert.equal(unavailSearch.showList, false);

  const unavailDownload = dialogControls({
    phase: "error",
    seq: 2,
    language: "eng",
    action: "download",
    error: new SubtitleError("server", 503, "Subtitles for IPTV aren't set up yet.", true),
    results: [{ id: "1", name: "x", provider: "p", format: "SRT", author: "", language: "eng", rating: null, downloads: null, perfectMatch: false, hearingImpaired: false, forced: false, aiTranslated: false, machineTranslated: false }],
  });
  assert.equal(unavailDownload.unavailableError, true);
  assert.equal(unavailDownload.showLanguages, false);
  assert.equal(unavailDownload.showRetry, false);
  assert.equal(unavailDownload.showList, false);

  const rateLimited = dialogControls({
    phase: "error",
    seq: 3,
    language: "eng",
    action: "search",
    error: new SubtitleError("server", 429, "Too many searches.", false),
    results: [],
  });
  assert.equal(rateLimited.unavailableError, false);
  assert.equal(rateLimited.showLanguages, true);
  assert.equal(rateLimited.showRetry, true);
  assert.equal(rateLimited.retryLabel, "Try again");
});

// ---------- 8. P2 + Part B #1 & #2: API transport keepalive, signal forwarding, and timeouts ----------

test("Part B #1 & #2 + P2 timeouts: iptv.ts keeps keepalive, forwards AbortSignal, enforces 15 s VTT timeout, and marks timer aborts as timeout", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  const api = await loadIptvApi();
  const origFetch = globalThis.fetch;
  const requests: Array<{ url: string; init: RequestInit }> = [];

  try {
    // (a) iptvSubsSaveState forwards keepalive: true (Part B #1)
    globalThis.fetch = (async (url: string | URL | Request, init: RequestInit = {}) => {
      requests.push({ url: String(url), init });
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }) as typeof fetch;

    await api.iptvSubsSaveState({ item: FILM.vod, subId: SUB1, offsetMs: 1500 }, true);
    assert.equal(requests[0].init.keepalive, true, "keepalive must be forwarded on leave");
    await api.iptvSubsSaveState({ item: FILM.vod, subId: SUB1, offsetMs: 1500 }, false);
    assert.equal(requests[1].init.keepalive, undefined, "keepalive omitted when false");

    // (b) iptvSubsSearch forwards caller AbortSignal (Part B #2)
    let capturedSignal: AbortSignal | null | undefined;
    globalThis.fetch = ((_url: string | URL | Request, init: RequestInit = {}) => {
      capturedSignal = init.signal;
      return new Promise<Response>((_res, rej) => {
        init.signal?.addEventListener("abort", () => rej(new DOMException("Aborted", "AbortError")), { once: true });
      });
    }) as typeof fetch;

    const searchCtl = new AbortController();
    const searchPending = api.iptvSubsSearch("v1/iptv/subs/search?item=x&lang=eng", searchCtl.signal);
    assert.ok(capturedSignal, "fetch must receive a signal");
    assert.equal(capturedSignal!.aborted, false);
    searchCtl.abort();
    assert.equal(capturedSignal!.aborted, true, "outer abort must cancel search fetch");
    const cancelledSearch = await searchPending;
    assert.equal(cancelledSearch.status, 0);
    assert.notEqual(cancelledSearch.data?.code, "timeout", "user cancel must not be reported as timeout");

    // (c) iptvSubsSearch / iptvSubsGet timer abort returns code: "timeout" (not "network")
    const timedSearchP = api.iptvSubsSearch("v1/iptv/subs/search?item=x&lang=eng");
    t.mock.timers.tick(SEARCH_TIMEOUT_MS);
    const timedSearch = await timedSearchP;
    assert.equal(timedSearch.status, 0);
    assert.equal(timedSearch.data?.code, "timeout");

    const timedGetP = api.iptvSubsGet({ item: FILM.vod, language: "eng" });
    t.mock.timers.tick(DOWNLOAD_TIMEOUT_MS);
    const timedGet = await timedGetP;
    assert.equal(timedGet.status, 0);
    assert.equal(timedGet.data?.code, "timeout");

    // (d) iptvSubsFile enforces 15 s web timeout and returns code: "timeout" (not wedged)
    let fileSignal: AbortSignal | null | undefined;
    globalThis.fetch = ((_url: string | URL | Request, init: RequestInit = {}) => {
      fileSignal = init.signal;
      return new Promise<Response>((_res, rej) => {
        init.signal?.addEventListener("abort", () => rej(new DOMException("Aborted", "AbortError")), { once: true });
      });
    }) as typeof fetch;

    const fileP = api.iptvSubsFile(`v1/iptv/subs/file/${SUB1}?fmt=vtt`);
    t.mock.timers.tick(SUB_FILE_TIMEOUT_MS - 1);
    assert.equal(fileSignal?.aborted, false, "must not time out before 15 s");
    t.mock.timers.tick(1);
    assert.equal(fileSignal?.aborted, true, "must abort at 15 s");
    const timedFile = await fileP;
    assert.deepEqual(timedFile, { status: 0, text: null, code: "timeout" });

    // (e) iptvSubsFile outer cancel aborts immediately and does NOT claim timeout
    const fileCtl = new AbortController();
    const cancelFileP = api.iptvSubsFile(`v1/iptv/subs/file/${SUB1}?fmt=vtt`, fileCtl.signal);
    fileCtl.abort();
    const cancelledFile = await cancelFileP;
    assert.equal(cancelledFile.status, 0);
    assert.equal(cancelledFile.code, "network");
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("P2 timeouts: timeout reports taking too long, not lost connection, and clears busy", async (t) => {
  const info = classifyIptvSubError(0, { code: "timeout", error: "Timed out" });
  assert.equal(info.kind, "timeout");
  assert.equal(info.unavailable, false);
  assert.equal(info.message, SUB_TIMEOUT_MESSAGE);
  assert.match(info.message, /took too long/i);
  assert.doesNotMatch(info.message, /connection|offline/i);

  // quickGet with timed-out VTT fetch clears busy and shows timeout message
  const hVttTimeout = makeHarness(
    t,
    { fetchVtt: async () => ({ status: 0, text: null, code: "timeout" }) },
    { initialTarget: FILM },
  );
  await hVttTimeout.session.quickGet("eng");
  assert.equal(hVttTimeout.snap().busy, false);
  assert.equal(hVttTimeout.notes[1], SUB_TIMEOUT_MESSAGE);

  // quickGet with timed-out /get clears busy and shows timeout message
  const hGetTimeout = makeHarness(
    t,
    { get: async () => ({ status: 0, data: { code: "timeout", error: "Timed out" } }) },
    { initialTarget: FILM },
  );
  await hGetTimeout.session.quickGet("eng");
  assert.equal(hGetTimeout.snap().busy, false);
  assert.equal(hGetTimeout.notes[1], SUB_TIMEOUT_MESSAGE);

  // search & pickRemote with timeout reject with kind="timeout" and "took too long"
  const hSearchTimeout = makeHarness(
    t,
    { search: async () => ({ status: 0, data: { code: "timeout", error: "Timed out" } }) },
    { initialTarget: FILM },
  );
  await assert.rejects(
    hSearchTimeout.session.search("eng"),
    (e: unknown) => e instanceof SubtitleError && e.kind === "timeout" && !e.unavailable && /took too long/i.test(errorMessage(e)),
  );

  const hPickTimeout = makeHarness(
    t,
    { fetchVtt: async () => ({ status: 0, text: null, code: "timeout" }) },
    { initialTarget: FILM },
  );
  const [rem] = await hPickTimeout.session.search("eng");
  await assert.rejects(
    hPickTimeout.session.pickRemote(rem, "eng"),
    (e: unknown) => e instanceof SubtitleError && e.kind === "timeout" && !e.unavailable && /took too long/i.test(errorMessage(e)),
  );
});

// ---------- 9. Part B #3 & #6: Overlay key priority & pagehide/unmount cleanup ----------

test("Part B #3: iptvOverlayKey keeps Find subtitles dialog owning Escape and Backspace (never exits player)", () => {
  assert.equal(iptvOverlayKey("Escape", { findSubs: true, delay: false, tracks: false, others: false, panel: false }), "dialog");
  assert.equal(iptvOverlayKey("Backspace", { findSubs: true, delay: true, tracks: true, others: true, panel: false }), "dialog");
  assert.equal(iptvOverlayKey(" ", { findSubs: true, delay: false, tracks: false, others: false, panel: false }), "dialog");
  assert.equal(iptvOverlayKey("Escape", { findSubs: false, delay: true, tracks: true, others: false, panel: false }), "close-delay");
  assert.equal(iptvOverlayKey("Escape", { findSubs: false, delay: false, tracks: true, others: false, panel: false }), "close-tracks");
  assert.equal(iptvOverlayKey("Escape", { findSubs: false, delay: false, tracks: false, others: true, panel: false }), "close-others");
  assert.equal(iptvOverlayKey("Escape", { findSubs: false, delay: false, tracks: false, others: true, panel: true }), "pass");
  assert.equal(iptvOverlayKey("Escape", { findSubs: false, delay: false, tracks: false, others: false, panel: false }), "pass");
});

test("Part B #6: flushIptvPlayerLeave reports before teardown and flushes pending nudge with keepalive once", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.nudge(1);
  const order: string[] = [];
  const callbacks = {
    report: (leaving: boolean) => order.push(`report:${leaving}`),
    finishBuffer: () => order.push("finishBuffer"),
    teardown: () => order.push("teardown"),
  };

  // pagehide followed by unmount: report runs before teardown, nudge flushes once with keepalive: true
  flushIptvPlayerLeave(h.session, callbacks, true);
  flushIptvPlayerLeave(h.session, callbacks, false);
  await h.tick(5000);

  assert.deepEqual(order, [
    "report:true",
    "finishBuffer",
    "teardown",
    "report:false",
    "finishBuffer",
    "teardown",
  ]);
  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, baseStates + 1, "pending nudge saved once");
  assert.equal(states[states.length - 1].body?.offsetMs, 500);
  assert.equal(states[states.length - 1].keepalive, true);
});

// ---------- 10. Off remembered ----------

test("Off switches external off, cancels pending nudge, and persists subId: null", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  h.session.nudge(1);
  h.session.pickOff();
  assert.equal(h.snap().active, false);
  const stateCalls = h.calls.filter((c) => c.kind === "state");
  assert.equal(stateCalls.length, 2);
  assert.deepEqual(stateCalls[1].body, { item: FILM.vod, subId: null, offsetMs: 0 });
  await h.tick(5000);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, 2);

  const h2 = makeHarness(t, {}, { initialTarget: FILM });
  await h2.session.restoreFromPlay(null);
  assert.equal(h2.snap().active, false);
  assert.equal(h2.snap().track, null);
  assert.equal(h2.calls.length, 0);
});

// ---------- 11. Restore from /v1/iptv/play & P3 ±120 s offsets ----------

test("P3 offsets: IPTV uses -120..+120 s (matching server) while library subSync stays ±60 s", async (t) => {
  assert.equal(OFFSET_MIN_SEC, -120);
  assert.equal(OFFSET_MAX_SEC, 120);
  assert.equal(NUDGE_MAX, 60, "library player range stays ±60 s");
  assert.equal(clampIptvDelay(95.5), 95.5);
  assert.equal(clampIptvDelay(200), 120);
  assert.equal(clampIptvDelay(-200), -120);
  assert.equal(stepIptvDelay(60, 1), 60.5);
  assert.equal(stepIptvDelay(120, 1), 120);
  assert.equal(stepIptvDelay(-120, -1), -120);

  // Server-saved 90 s offset must survive restoreFromPlay without clamping to 60 s
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.restoreFromPlay({
    subId: SUB2,
    label: "Lantern.Bay.2024.BluRay",
    language: "eng",
    offsetMs: 90_000,
    url: `v1/iptv/subs/file/${SUB2}`,
  });
  assert.equal(h.snap().active, true);
  assert.equal(h.snap().delay, 90);
  assert.equal(h.disabledEmbedded(), 1);

  // Nudging +0.5 s from 90 s goes to 90.5 s and saves 90500 ms; remux seek reconnect must not overwrite
  h.session.nudge(1);
  assert.equal(h.snap().delay, 90.5);
  h.session.setTarget({ vod: FILM.vod });
  await h.session.restoreFromPlay({
    subId: SUB2,
    label: "Lantern.Bay.2024.BluRay",
    language: "eng",
    offsetMs: 90_000,
    url: `v1/iptv/subs/file/${SUB2}`,
  });
  assert.equal(h.snap().delay, 90.5, "remux seek must not overwrite in-session delay");
  assert.equal(h.calls.filter((c) => c.kind === "vtt").length, 1);

  await h.tick(NUDGE_DEBOUNCE_MS);
  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, 1);
  assert.equal(states[0].body?.offsetMs, 90_500);

  // Negative extreme (-120 s) also preserved
  const hNeg = makeHarness(t, {}, { initialTarget: FILM });
  await hNeg.session.restoreFromPlay({
    subId: SUB2,
    label: "Lantern.Bay.2024.BluRay",
    language: "eng",
    offsetMs: -120_000,
    url: `v1/iptv/subs/file/${SUB2}`,
  });
  assert.equal(hNeg.snap().delay, -120);
  hNeg.session.nudge(-1);
  assert.equal(hNeg.snap().delay, -120);
});

// ---------- 12. Episode change during a pending answer ----------

test("changing episode while quickGet or restore is pending never shows the old episode's subtitle", async (t) => {
  let resolveGet!: (v: { status: number; data: unknown }) => void;
  const h = makeHarness(
    t,
    { get: () => new Promise((res) => { resolveGet = res; }) },
    { initialTarget: EP1 },
  );
  const pending = h.session.quickGet("eng");
  assert.equal(h.snap().busy, true);
  assert.deepEqual(h.notes, ["Searching for subtitles…"]);

  h.session.setTarget(EP2);
  assert.equal(h.snap().busy, false);

  resolveGet({
    status: 200,
    data: { subId: SUB1, language: "eng", label: "Harbour.S01E01", url: `v1/iptv/subs/file/${SUB1}` },
  });
  await pending;
  await flush();

  assert.equal(h.snap().active, false, "old episode subtitle must not activate");
  assert.equal(h.snap().track, null, "old episode track must not appear");
  assert.equal(h.disabledEmbedded(), 0);
  assert.equal(h.calls.filter((c) => c.kind === "vtt").length, 0);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, 0);
  assert.deepEqual(h.notes, ["Searching for subtitles…"], "no late note from old episode");
});

test("changing episode while VTT fetch is pending drops the old episode's cues", async (t) => {
  let resolveVtt!: (v: { status: number; text: string | null }) => void;
  const h = makeHarness(
    t,
    { fetchVtt: () => new Promise((res) => { resolveVtt = res; }) },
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

  h.session.setTarget(EP2);
  assert.equal(h.session.holdsSubtitles, false);

  resolveVtt({ status: 200, text: SAMPLE_VTT });
  await restoring;
  await flush();

  assert.equal(h.snap().active, false);
  assert.equal(h.snap().track, null);
  assert.equal(h.disabledEmbedded(), 0);
});

// ---------- 13. 404 / unconfigured vs real server errors ----------

test("404 (no routes) and code 'unconfigured' hide search buttons with a plain sentence; other errors show server sentence", async (t) => {
  assert.deepEqual(classifyIptvSubError(404, null), {
    unavailable: true,
    message: "Subtitles for IPTV aren't available on this server yet.",
    kind: "notfound",
  });
  assert.equal(classifyIptvSubError(404, { error: "not found" }).unavailable, true);

  assert.deepEqual(classifyIptvSubError(503, { error: "Subtitles for IPTV aren't set up yet", code: "unconfigured" }), {
    unavailable: true,
    message: "Subtitles for IPTV aren't set up yet",
    kind: "server",
  });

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

  const h404 = makeHarness(t, { get: async () => ({ status: 404, data: null }) }, { initialTarget: FILM });
  await h404.session.quickGet("eng");
  assert.equal(h404.snap().unavailable, true);
  assert.equal(h404.unavailableCount(), 1);
  assert.equal(h404.notes[0], "Searching for subtitles…");
  assert.match(h404.notes[1], /aren't available on this server/);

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

  const hErr = makeHarness(
    t,
    { get: async () => ({ status: 422, data: { error: "no TMDB id for this title", code: "no_tmdb" } }) },
    { initialTarget: FILM },
  );
  await hErr.session.quickGet("eng");
  assert.equal(hErr.snap().unavailable, false);
  assert.equal(hErr.notes[0], "Searching for subtitles…");
  assert.equal(hErr.notes[1], "no TMDB id for this title");
});

// ---------- 14. Nudge debounced 1.5 s and saved once (including on leave & episode change) ----------

test("nudge waits 1.5 s after the last press and saves once with the final offsetMs", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.nudge(1);
  await h.tick(800);
  h.session.nudge(1);
  await h.tick(800);
  h.session.nudge(1);
  await h.tick(800);
  h.session.nudge(-1);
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

  h.session.nudge(-1);
  await h.tick(400);
  assert.equal(h.calls.filter((c) => c.kind === "state").length, baseStates);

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

  h.session.nudge(1);
  await h.tick(300);
  h.session.setTarget(EP2);
  await h.tick(5000);

  const states = h.calls.filter((c) => c.kind === "state");
  assert.equal(states.length, baseStates + 1);
  assert.equal(states[states.length - 1].body?.item, EP1.episode);
  assert.equal(states[states.length - 1].body?.series, EP1.series);
  assert.equal(states[states.length - 1].body?.offsetMs, 500);
});

// ---------- 15. Auto-match timing save + hand adjustment + TrackMenu row + overlay keys ----------

test("setMatchedOffset saves found timing like hand-made and remains adjustable by hand", async (t) => {
  const h = makeHarness(t, {}, { initialTarget: FILM });
  await h.session.quickGet("eng");
  const baseStates = h.calls.filter((c) => c.kind === "state").length;

  h.session.setMatchedOffset(1200);
  assert.equal(h.snap().delay, 1.2);
  const afterMatch = h.calls.filter((c) => c.kind === "state");
  assert.equal(afterMatch.length, baseStates + 1);
  assert.deepEqual(afterMatch[afterMatch.length - 1].body, {
    item: FILM.vod,
    subId: SUB1,
    language: "eng",
    label: "Lantern.Bay.2024.WEB-DL",
    offsetMs: 1200,
  });

  // Still editable by hand afterwards
  h.session.nudge(1);
  assert.equal(h.snap().delay, 1.7);
  await h.tick(NUDGE_DEBOUNCE_MS);
  const afterHand = h.calls.filter((c) => c.kind === "state");
  assert.equal(afterHand.length, baseStates + 2);
  assert.equal(afterHand[afterHand.length - 1].body?.offsetMs, 1700);
});

test("TrackMenu renders Auto-match timing row with small hint line and hides it when canMatch is false", async () => {
  const { TrackMenu } = await loadComponent("../src/components/TrackMenu.tsx");
  const baseProps = {
    open: true,
    onOpenChange: () => undefined,
    audio: [],
    subtitles: [{ id: `ext:${SUB1}`, label: "Lantern.Bay.2024", active: true }],
    subtitlesOff: false,
    onPickAudio: () => undefined,
    onPickSubtitle: () => undefined,
    prefs: { size: "M" as const, background: "shadow" as const, offset: 0 },
    onPrefs: () => undefined,
    barClassName: "iptv-tracks-button",
    menuClassName: "iptv-track-menu",
  };
  const withRow = renderToStaticMarkup(
    createElement(TrackMenu, {
      ...baseProps,
      timing: {
        canMatch: true,
        matchHint: "Pauses the film for up to a minute",
        closeOnMatch: true,
        onMatch: () => undefined,
        nudge: 0,
        onNudge: () => undefined,
      },
    }),
  );
  assert.match(withRow, /Auto-match timing/);
  assert.match(withRow, /Pauses the film for up to a minute/);

  const hiddenRow = renderToStaticMarkup(
    createElement(TrackMenu, {
      ...baseProps,
      timing: {
        canMatch: false,
        matchHint: "Pauses the film for up to a minute",
        onMatch: () => undefined,
        nudge: 0,
        onNudge: () => undefined,
      },
    }),
  );
  assert.doesNotMatch(hiddenRow, /Auto-match timing/);
});

test("iptvOverlayKey cancels on Escape/Backspace while cancellable, exits when Cancel is disabled, and swallows playback keys", () => {
  const open = { autoMatch: true, autoMatchCanCancel: true, findSubs: false, delay: false, tracks: false, others: false, panel: false };
  assert.equal(iptvOverlayKey("Escape", open), "auto-match-cancel");
  assert.equal(iptvOverlayKey("Backspace", open), "auto-match-cancel");
  assert.equal(iptvOverlayKey(" ", open), "auto-match-swallow");
  assert.equal(iptvOverlayKey("ArrowLeft", open), "auto-match-swallow");
  assert.equal(iptvOverlayKey("Enter", open), "auto-match-swallow");

  // During settling_reopen / cancelling / reopening (canCancel: false), Back/Escape must let the viewer leave immediately.
  const nonCancel = { ...open, autoMatchCanCancel: false };
  assert.equal(iptvOverlayKey("Escape", nonCancel), "auto-match-exit");
  assert.equal(iptvOverlayKey("Backspace", nonCancel), "auto-match-exit");
  assert.equal(iptvOverlayKey(" ", nonCancel), "auto-match-swallow");
  assert.equal(iptvOverlayKey("Enter", nonCancel), "auto-match-swallow");
});
