// Phone native IPTV subtitle bridge tests: openId binding, old APK without support, stale openId events ignored,
// non-VOD exclusion, search/pick/get/timing flows, WebView-safe flushTiming, and save-on-leaving.
// Made-up titles, names, and ids only.
import { test, type TestContext } from "node:test";
import assert from "node:assert/strict";
import { NUDGE_DEBOUNCE_MS, type IptvSubTransport } from "../src/lib/iptvSubtitles.ts";
import {
  cuesToNative,
  NativeIptvSubBridge,
  probeNativeSubtitleSupport,
  type NativeSubtitlePluginLike,
} from "../src/lib/nativeSubtitles.ts";
import type { NativeSubtitleSearchState, NativeSubtitleState } from "../src/lib/native.ts";

const FILM = { vod: "a1b2c3d4:m:301" };
const EP1 = { series: "a1b2c3d4:s:88", episode: "a1b2c3d4:e:401" };
const EP2 = { series: "a1b2c3d4:s:88", episode: "a1b2c3d4:e:402" };
const SUB1 = "1122334455667788";
const SUB2 = "8877665544332211";

const SAMPLE_VTT = `WEBVTT

00:00:04.500 --> 00:00:08.000
Harbour lights are on

00:10:12.000 --> 00:10:16.250
<i>Signal from the pier</i>
`;

const flush = async () => {
  for (let i = 0; i < 20; i++) await Promise.resolve();
};

const timerContexts = new WeakSet<TestContext>();

function makeBridgeHarness(
  t: TestContext,
  opts: {
    target?: Parameters<typeof NativeIptvSubBridge.prototype.setTarget>[0];
    plugin?: Partial<NativeSubtitlePluginLike>;
    transport?: Partial<IptvSubTransport>;
    subtitleLangs?: string[];
    shownOnPush?: boolean;
  } = {},
) {
  if (!timerContexts.has(t)) {
    timerContexts.add(t);
    t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  }
  const setCalls: NativeSubtitleState[] = [];
  const searchCalls: NativeSubtitleSearchState[] = [];
  const notices: string[] = [];
  const apiCalls: Array<{ kind: "search" | "get" | "vtt" | "state"; path?: string; body?: Record<string, unknown>; keepalive?: boolean }> = [];
  let shown = opts.shownOnPush ?? true;
  let unavailableNotified = 0;

  const plugin: NativeSubtitlePluginLike = {
    setSubtitles:
      opts.plugin && "setSubtitles" in opts.plugin
        ? opts.plugin.setSubtitles
        : async (o) => {
            if (!o.openId) return { shown: false }; // probe call
            setCalls.push(o);
            return { shown };
          },
    subtitleSearchResults:
      opts.plugin && "subtitleSearchResults" in opts.plugin
        ? opts.plugin.subtitleSearchResults
        : async (o) => {
            searchCalls.push(o);
            return { shown: true };
          },
    notice:
      opts.plugin && "notice" in opts.plugin
        ? opts.plugin.notice
        : async (o) => {
            notices.push(o.text);
            return { shown: true };
          },
  };

  const transport: IptvSubTransport = {
    search: async (path, signal) => {
      apiCalls.push({ kind: "search", path });
      if (opts.transport?.search) return opts.transport.search(path, signal);
      return {
        status: 200,
        data: {
          item: FILM.vod,
          language: "eng",
          results: [
            {
              id: "rem-harbour-1",
              name: "Harbour.Fog.2024.WEB-DL",
              provider: "MockSubs",
              format: "srt",
              downloads: 940,
              rating: 8.7,
              hearingImpaired: false,
              forced: false,
            },
          ],
        },
      };
    },
    get: async (body, signal) => {
      apiCalls.push({ kind: "get", body });
      if (opts.transport?.get) return opts.transport.get(body, signal);
      return {
        status: 200,
        data: {
          subId: SUB1,
          language: String(body.language ?? "eng"),
          label: "Harbour.Fog.2024.WEB-DL",
          url: `v1/iptv/subs/file/${SUB1}`,
        },
      };
    },
    fetchVtt: async (path, signal) => {
      apiCalls.push({ kind: "vtt", path });
      if (opts.transport?.fetchVtt) return opts.transport.fetchVtt(path, signal);
      return { status: 200, text: SAMPLE_VTT };
    },
    saveState: async (body, keepalive) => {
      apiCalls.push({ kind: "state", body, keepalive });
      if (opts.transport?.saveState) return opts.transport.saveState(body, keepalive);
      return { status: 200, data: { ...body } };
    },
  };

  const bridge = new NativeIptvSubBridge(plugin, transport, {
    target: opts.target ?? FILM,
    getSubtitleLangs: () => opts.subtitleLangs ?? ["en"],
    onUnavailable: () => {
      unavailableNotified++;
    },
  });

  return {
    bridge,
    setCalls,
    searchCalls,
    notices,
    apiCalls,
    setShown: (v: boolean) => {
      shown = v;
    },
    unavailableNotified: () => unavailableNotified,
    tick: async (ms: number) => {
      t.mock.timers.tick(ms);
      await flush();
    },
  };
}

// ---------- 1. Right calls with openId ----------

test("prepareOpen restores remembered subtitle and pushes cues once with openId, omitting cues on later shifts", async (t) => {
  const h = makeBridgeHarness(t, { target: FILM });
  const openOpts = await h.bridge.prepareOpen(
    "o1",
    { subId: SUB1, label: "Harbour.Fog.2024", language: "eng", offsetMs: 1500, url: `v1/iptv/subs/file/${SUB1}` },
    600_000,
  );
  assert.deepEqual(openOpts, { subtitlesSupported: true, extSubRestoring: true, startOffsetMs: 600_000 });
  await flush();

  // First push carries openId, shiftMs, active, and integer-ms cues
  assert.equal(h.setCalls.length, 1);
  assert.equal(h.setCalls[0].openId, "o1");
  assert.equal(h.setCalls[0].subId, SUB1);
  assert.equal(h.setCalls[0].label, "Harbour.Fog.2024");
  assert.equal(h.setCalls[0].active, true);
  assert.equal(h.setCalls[0].restoring, false);
  assert.equal(h.setCalls[0].shiftMs, 1500);
  assert.deepEqual(h.setCalls[0].cues, [
    { startMs: 4500, endMs: 8000, text: "Harbour lights are on" },
    { startMs: 612000, endMs: 616250, text: "<i>Signal from the pier</i>" },
  ]);

  // Nudge +0.5 s sends updated shiftMs with openId and omits cues (native keeps its parsed index)
  h.bridge.handleAction({ openId: "o1", action: "nudge", delta: 1 });
  await flush();
  assert.equal(h.setCalls.length, 2);
  assert.equal(h.setCalls[1].openId, "o1");
  assert.equal(h.setCalls[1].shiftMs, 2000);
  assert.equal(h.setCalls[1].cues, undefined);

  // Reset sets shiftMs back to 0 without resending cues
  h.bridge.handleAction({ openId: "o1", action: "reset" });
  await flush();
  assert.equal(h.setCalls[2].shiftMs, 0);
  assert.equal(h.setCalls[2].cues, undefined);

  // Ready event re-pushes full cues (e.g. if activity finished onCreate after restore)
  h.bridge.handleAction({ openId: "o1", action: "ready" });
  await flush();
  assert.equal(h.setCalls[3].openId, "o1");
  assert.equal(h.setCalls[3].cues?.length, 2);
});

test("setSubtitles retries while activity is still starting ({shown: false}) until accepted", async (t) => {
  const h = makeBridgeHarness(t, { target: FILM, shownOnPush: false });
  await h.bridge.prepareOpen("o2", { subId: SUB1, label: "Harbour.Fog", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  await flush();
  assert.equal(h.setCalls.length, 1);
  assert.equal(h.setCalls[0].cues?.length, 2);

  // Activity becomes ready before next retry
  h.setShown(true);
  await h.tick(500);
  assert.equal(h.setCalls.length, 2);
  assert.equal(h.setCalls[1].openId, "o2");
  assert.equal(h.setCalls[1].cues?.length, 2);

  // No further retries once shown: true
  await h.tick(2000);
  assert.equal(h.setCalls.length, 2);
});

test("failed restore from /play clears restoring flag on native so embedded tracks are not held off forever", async (t) => {
  const h = makeBridgeHarness(t, {
    target: FILM,
    transport: { fetchVtt: async () => ({ status: 404, text: null }) },
  });
  const opts = await h.bridge.prepareOpen("oFail", {
    subId: SUB1,
    label: "Harbour.Fog",
    language: "eng",
    offsetMs: 0,
    url: `v1/iptv/subs/file/${SUB1}`,
  });
  assert.equal(opts.extSubRestoring, true);
  await flush();
  assert.equal(h.setCalls.length, 1);
  assert.equal(h.setCalls[0].openId, "oFail");
  assert.equal(h.setCalls[0].active, false);
  assert.equal(h.setCalls[0].restoring, false);
});

test("get, search, pick, off, embedded, and external actions send right calls bound to openId", async (t) => {
  const h = makeBridgeHarness(t, { target: EP1, subtitleLangs: ["en", "fr"] });
  await h.bridge.prepareOpen("o3", null);
  await flush();

  // One-press Get subtitles
  h.bridge.handleAction({ openId: "o3", action: "get" });
  await flush();
  assert.equal(h.notices[0], "Searching for subtitles…");
  assert.match(h.notices[1], /Added "Harbour\.Fog\.2024\.WEB-DL"/);
  const lastSet = h.setCalls[h.setCalls.length - 1];
  assert.equal(lastSet.openId, "o3");
  assert.equal(lastSet.active, true);
  assert.equal(lastSet.busy, false);
  assert.equal(lastSet.cues?.length, 2);

  // Find subtitles… search -> results fed back to native dialog with openId & seq
  h.bridge.handleAction({ openId: "o3", action: "search" });
  await flush();
  assert.equal(h.searchCalls.length, 2);
  assert.equal(h.searchCalls[0].openId, "o3");
  assert.equal(h.searchCalls[0].status, "searching");
  assert.equal(h.searchCalls[0].language, "eng");
  assert.equal(h.searchCalls[1].openId, "o3");
  assert.equal(h.searchCalls[1].status, "results");
  assert.equal(h.searchCalls[1].results?.length, 1);
  assert.equal(h.searchCalls[1].results?.[0].id, "rem-harbour-1");
  assert.match(h.searchCalls[1].results?.[0].meta ?? "", /MockSubs · SRT · rating 8\.7/);

  // Pick from list sends downloading state then activates subtitle
  h.bridge.handleAction({ openId: "o3", action: "pick", remoteId: "rem-harbour-1", language: "eng" });
  await flush();
  assert.equal(h.searchCalls[2].status, "downloading");
  assert.deepEqual(h.apiCalls.filter((c) => c.kind === "get")[1].body, {
    item: EP1.episode,
    series: EP1.series,
    language: "eng",
    remoteId: "rem-harbour-1",
  });

  // Off saves subId: null
  h.bridge.handleAction({ openId: "o3", action: "off" });
  await flush();
  const states = h.apiCalls.filter((c) => c.kind === "state");
  assert.deepEqual(states[states.length - 1].body, { item: EP1.episode, series: EP1.series, subId: null, offsetMs: 0 });
  assert.equal(h.setCalls[h.setCalls.length - 1].active, false);

  // Re-pick external turns it back on and saves it
  h.bridge.handleAction({ openId: "o3", action: "external" });
  await flush();
  assert.equal(h.setCalls[h.setCalls.length - 1].active, true);

  // Pick embedded turns external off and clears saved subId
  h.bridge.handleAction({ openId: "o3", action: "embedded" });
  await flush();
  const statesAfterEmb = h.apiCalls.filter((c) => c.kind === "state");
  assert.deepEqual(statesAfterEmb[statesAfterEmb.length - 1].body, { item: EP1.episode, series: EP1.series, subId: null, offsetMs: 0 });
});

test("live channels, catch-up, and recordings never enable native subtitles or call setSubtitles", async (t) => {
  for (const target of [
    { channel: "a1b2c3d4:ch1" },
    { channel: "a1b2c3d4:ch1", start: 1700000000, stop: 1700003600 },
    { recording: "99" },
  ]) {
    const h = makeBridgeHarness(t, { target });
    const opts = await h.bridge.prepareOpen("oLive", { subId: SUB1, label: "Ignored", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
    await flush();
    assert.deepEqual(opts, { subtitlesSupported: false, extSubRestoring: false, startOffsetMs: 0 });
    assert.equal(h.setCalls.length, 0);
    assert.equal(h.apiCalls.length, 0);
  }
});

// ---------- 2. Old app without support ----------

test("old APK without setSubtitles (Capacitor UNIMPLEMENTED or missing method) degrades cleanly with zero errors", async (t) => {
  // Case A: Capacitor proxy rejects with UNIMPLEMENTED
  const unimplPlugin: NativeSubtitlePluginLike = {
    setSubtitles: async () => {
      const err = new Error('"JellytipPlayer.setSubtitles()" is not implemented on android') as Error & { code?: string };
      err.code = "UNIMPLEMENTED";
      throw err;
    },
  };
  assert.equal(await probeNativeSubtitleSupport(unimplPlugin), false);

  const h1 = makeBridgeHarness(t, { target: FILM, plugin: unimplPlugin });
  const opts1 = await h1.bridge.prepareOpen("oOld1", { subId: SUB1, label: "Harbour.Fog", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  await flush();
  assert.deepEqual(opts1, { subtitlesSupported: false, extSubRestoring: false, startOffsetMs: 0 });
  assert.equal(h1.apiCalls.length, 0, "must not fetch VTT when old APK cannot draw external subtitles");

  // Stray events do nothing on unsupported old APK
  h1.bridge.handleAction({ openId: "oOld1", action: "get" });
  h1.bridge.handleAction({ openId: "oOld1", action: "search" });
  await flush();
  assert.equal(h1.apiCalls.length, 0);

  // Case B: setSubtitles property absent completely
  const missingPlugin: NativeSubtitlePluginLike = { setSubtitles: undefined, subtitleSearchResults: undefined };
  assert.equal(await probeNativeSubtitleSupport(missingPlugin), false);
  const h2 = makeBridgeHarness(t, { target: FILM, plugin: missingPlugin });
  const opts2 = await h2.bridge.prepareOpen("oOld2", null);
  assert.equal(opts2.subtitlesSupported, false);
});

// ---------- 3. Events of an old open ignored ----------

test("events carrying an old openId or unknown action are completely ignored", async (t) => {
  const h = makeBridgeHarness(t, { target: EP1 });
  await h.bridge.prepareOpen("o10", { subId: SUB1, label: "Pinewood.S02E01", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  await flush();
  assert.equal(h.bridge.session.snapshot.active, true);

  // Reopen as o11 (e.g. replaced or reopened player)
  h.bridge.onOpenFinished(true);
  await h.bridge.prepareOpen("o11", null);
  await flush();
  const callsBefore = h.apiCalls.length;
  const setsBefore = h.setCalls.length;
  const searchesBefore = h.searchCalls.length;

  // Late events from o10 must NOT touch o11
  h.bridge.handleAction({ openId: "o10", action: "off" });
  h.bridge.handleAction({ openId: "o10", action: "nudge", delta: 1 });
  h.bridge.handleAction({ openId: "o10", action: "reset" });
  h.bridge.handleAction({ openId: "o10", action: "get" });
  h.bridge.handleAction({ openId: "o10", action: "search" });
  h.bridge.handleAction({ openId: "o10", action: "pick", remoteId: "rem-harbour-1" });
  h.bridge.handleAction({ openId: "o10", action: "flushTiming" });
  // Unknown action on current openId is also ignored cleanly
  h.bridge.handleAction({ openId: "o11", action: "futureFeatureFromNewerApk" });
  await flush();

  assert.equal(h.bridge.session.snapshot.active, true, "o10 off must not disable o11");
  assert.equal(h.bridge.session.snapshot.delay, 0, "o10 nudge must not shift o11");
  assert.equal(h.apiCalls.length, callsBefore);
  assert.equal(h.setCalls.length, setsBefore);
  assert.equal(h.searchCalls.length, searchesBefore);
});

// ---------- 4. Save on leaving & WebView-safe 1.5 s flushTiming ----------

test("save on leaving flushes pending timing shift once with keepalive; flushTiming saves even if JS timer is frozen", async (t) => {
  // (a) Leaving before 1.5 s saves immediately with keepalive: true, at most once
  const h1 = makeBridgeHarness(t, { target: FILM });
  await h1.bridge.prepareOpen("o20", { subId: SUB1, label: "Harbour.Fog", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  await flush();
  h1.bridge.handleAction({ openId: "o20", action: "nudge", delta: 1 });
  h1.bridge.handleAction({ openId: "o20", action: "nudge", delta: 1 });
  assert.equal(h1.apiCalls.filter((c) => c.kind === "state").length, 0, "debounced before 1.5 s");

  h1.bridge.onOpenFinished(false);
  await flush();
  const states1 = h1.apiCalls.filter((c) => c.kind === "state");
  assert.equal(states1.length, 1, "pending nudge saved on leaving");
  assert.deepEqual(states1[0].body, { item: FILM.vod, subId: SUB1, language: "eng", label: "Harbour.Fog", offsetMs: 1000 });
  assert.equal(states1[0].keepalive, true);

  // Advancing timers after leaving must not duplicate the save
  await h1.tick(NUDGE_DEBOUNCE_MS * 2);
  assert.equal(h1.apiCalls.filter((c) => c.kind === "state").length, 1);

  // (b) Native flushTiming triggers the 1.5 s save even while JS timers haven't fired, and JS timer later is a no-op
  const h2 = makeBridgeHarness(t, { target: FILM });
  await h2.bridge.prepareOpen("o21", { subId: SUB1, label: "Harbour.Fog", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB1}` });
  await flush();
  h2.bridge.handleAction({ openId: "o21", action: "nudge", delta: -1 });
  assert.equal(h2.apiCalls.filter((c) => c.kind === "state").length, 0);

  h2.bridge.handleAction({ openId: "o21", action: "flushTiming" });
  await flush();
  const states2 = h2.apiCalls.filter((c) => c.kind === "state");
  assert.equal(states2.length, 1);
  assert.equal(states2[0].body?.offsetMs, -500);

  // When WebView resumes and its own 1.5 s timer runs (or leaving happens), no duplicate POST is sent
  await h2.tick(NUDGE_DEBOUNCE_MS * 2);
  h2.bridge.onOpenFinished(false);
  assert.equal(h2.apiCalls.filter((c) => c.kind === "state").length, 1);

  // (c) Retry on same title flushes pending nudge AND keeps loaded subtitle for the reopened player
  const h3 = makeBridgeHarness(t, { target: EP1 });
  await h3.bridge.prepareOpen("o22", { subId: SUB2, label: "Pinewood.S02E01", language: "eng", offsetMs: 0, url: `v1/iptv/subs/file/${SUB2}` });
  await flush();
  h3.bridge.handleAction({ openId: "o22", action: "nudge", delta: 1 });
  h3.bridge.onOpenFinished(true);
  assert.equal(h3.apiCalls.filter((c) => c.kind === "state").length, 1);
  assert.equal(h3.bridge.session.snapshot.active, true);
  assert.equal(h3.bridge.session.snapshot.delay, 0.5);

  await h3.bridge.prepareOpen("o23", null);
  h3.bridge.handleAction({ openId: "o23", action: "ready" });
  await flush();
  const latest = h3.setCalls[h3.setCalls.length - 1];
  assert.equal(latest.openId, "o23");
  assert.equal(latest.subId, SUB2);
  assert.equal(latest.shiftMs, 500);
  assert.equal(latest.cues?.length, 2);

  // (d) Episode change flushes old episode's pending nudge under EP1 before switching to EP2
  h3.bridge.handleAction({ openId: "o23", action: "nudge", delta: 1 });
  h3.bridge.setTarget(EP2);
  const epStates = h3.apiCalls.filter((c) => c.kind === "state");
  assert.equal(epStates.length, 2);
  assert.equal(epStates[1].body?.item, EP1.episode);
  assert.equal(epStates[1].body?.offsetMs, 1000);
  assert.equal(h3.bridge.session.snapshot.track, null);
});

test("cuesToNative filters invalid cues and converts seconds to integer ms", () => {
  assert.deepEqual(
    cuesToNative([
      { start: 1.234, end: 2.5, text: " Hello " },
      { start: 5, end: 5, text: "Zero length" },
      { start: Number.NaN, end: 2, text: "NaN" },
      { start: 3, end: 4, text: "   " },
    ]),
    [{ startMs: 1234, endMs: 2500, text: "Hello" }],
  );
});
