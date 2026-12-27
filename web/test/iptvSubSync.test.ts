// Unit tests for the pure IPTV subtitle auto-match state machine (web/src/lib/iptvSubSync.ts).
// Covers every one-connection, reopen, cancel, error, lost-network, 75 s timeout, close-during-match,
// starting-something-else, and availability rule. Made-up titles, names, and ids only.
import { test } from "node:test";
import assert from "node:assert/strict";
import {
  canOfferAutoMatch,
  formatAutoMatchEta,
  formatAutoMatchResultNote,
  IptvSubSyncController,
  SUBSYNC_ERROR_RETRY_MS,
  SUBSYNC_GIVE_UP_MS,
  SUBSYNC_POLL_MS,
  SUBSYNC_SAFE_FALLBACK_MS,
  SubSyncReleaseGate,
  type AutoMatchOutcome,
  type AutoMatchSnapshot,
  type IptvSubSyncTransport,
} from "../src/lib/iptvSubSync.ts";

const FILM = { vod: "c0ffee12:m:901" };
const EPISODE = { series: "c0ffee12:s:44", episode: "c0ffee12:e:502" };
const SUB_ID = "aabbccdd11223344";
const JOB_ID = "abcdef012345";

// Same validation as server/iptv_init.py _direct_target (CH_RE | VOD_RE | <pid>:e:<sid>).
const DIRECT_PID_RE = "[0-9a-f]{8}";
const DIRECT_SID_RE = "[0-9A-Za-z_-]{1,40}";
const DIRECT_CH_RE = new RegExp(`^(${DIRECT_PID_RE}):(${DIRECT_SID_RE})$`);
const DIRECT_VOD_RE = new RegExp(`^(${DIRECT_PID_RE}):([ms]):(${DIRECT_SID_RE})$`);
const DIRECT_EP_RE = new RegExp(`^(${DIRECT_PID_RE}):e:(${DIRECT_SID_RE})$`);

function serverCheckDirectStopBody(body: unknown): { status: number; data: Record<string, unknown> } {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return { status: 400, data: { error: "id must be a channel, film or episode id" } };
  }
  const id = String((body as Record<string, unknown>).id ?? "");
  if (!(DIRECT_CH_RE.test(id) || DIRECT_VOD_RE.test(id) || DIRECT_EP_RE.test(id))) {
    return { status: 400, data: { error: "id must be a channel, film or episode id" } };
  }
  return { status: 200, data: { ok: true, released: true } };
}

const flush = async () => {
  for (let i = 0; i < 25; i++) await Promise.resolve();
};

function makeFakeClock() {
  let nowMs = 10_000;
  let seq = 0;
  const tasks = new Map<number, { at: number; fn: () => void }>();
  return {
    now: () => nowMs,
    timers: {
      set: (fn: () => void, ms: number) => {
        const id = ++seq;
        tasks.set(id, { at: nowMs + Math.max(0, ms), fn });
        return id;
      },
      clear: (h: unknown) => {
        tasks.delete(h as number);
      },
    },
    advance: async (ms: number) => {
      const target = nowMs + ms;
      while (true) {
        let nextId: number | null = null;
        let nextAt = Infinity;
        for (const [id, t] of tasks) {
          if (t.at <= target && t.at < nextAt) {
            nextAt = t.at;
            nextId = id;
          }
        }
        if (nextId == null) break;
        const t = tasks.get(nextId)!;
        tasks.delete(nextId);
        nowMs = t.at;
        t.fn();
        await flush();
      }
      nowMs = target;
      await flush();
    },
    // Advances wall clock WITHOUT running JS timers (simulates sleeping WebView timers on phone).
    advanceFrozen: (ms: number) => {
      nowMs += ms;
    },
  };
}

function makeHarness(
  transportOverrides: Partial<IptvSubSyncTransport> = {},
  opts: { closeAsync?: boolean; reopenAsync?: boolean; initialUnavailable?: boolean } = {},
) {
  const clock = makeFakeClock();
  const gate = new SubSyncReleaseGate();
  const events: string[] = [];
  const snapshots: AutoMatchSnapshot[] = [];
  const notes: string[] = [];
  const appliedOffsets: number[] = [];
  const reopenOutcomes: AutoMatchOutcome[] = [];
  const directStopBodies: Array<{ id: string }> = [];
  let unavailableCount = 0;
  let releaseClose: (() => void) | null = null;
  let releaseReopen: (() => void) | null = null;

  const transport: IptvSubSyncTransport = {
    directStop: async (id, keepalive) => {
      const body = { id };
      directStopBodies.push(body);
      events.push(`directStop:${id}:${keepalive ? "keepalive" : "normal"}`);
      const check = serverCheckDirectStopBody(body);
      assert.equal(check.status, 200, `server _direct_target rejected body: ${JSON.stringify(body)}`);
      if (transportOverrides.directStop) return transportOverrides.directStop(id, keepalive);
      return check;
    },
    start: async (body) => {
      events.push("syncStart");
      if (transportOverrides.start) return transportOverrides.start(body);
      return {
        status: 200,
        data: { ok: true, jobId: JOB_ID, state: "queued", canReopen: false, reopenAfterMs: null },
      };
    },
    status: async (jobId) => {
      events.push(`status:${jobId}`);
      if (transportOverrides.status) return transportOverrides.status(jobId);
      return {
        status: 200,
        data: {
          jobId,
          state: "done",
          ok: true,
          canReopen: true,
          reopenAfterMs: 0,
          result: { ok: true, offsetMs: 1200, confidence: 0.98, alreadySynced: false, label: "Moved +1.2 s", subId: SUB_ID, saved: false },
        },
      };
    },
    cancel: async (jobId, keepalive) => {
      events.push(`cancel:${jobId}:${keepalive ? "keepalive" : "normal"}`);
      if (transportOverrides.cancel) return transportOverrides.cancel(jobId, keepalive);
      return {
        status: 200,
        data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: true, reopenAfterMs: 0 },
      };
    },
  };

  const controller = new IptvSubSyncController(
    transport,
    {
      closeStream: async () => {
        events.push("closeStream:start");
        if (opts.closeAsync) {
          await new Promise<void>((r) => {
            releaseClose = r;
          });
        }
        events.push("closeStream:done");
      },
      reopenStream: (outcome) => {
        events.push(`reopenStream:${outcome.kind}`);
        reopenOutcomes.push(outcome);
        if (opts.reopenAsync) return new Promise<void>((r) => { releaseReopen = r; });
      },
      applyOffset: (offsetMs) => {
        events.push(`applyOffset:${offsetMs}`);
        appliedOffsets.push(offsetMs);
      },
      onChange: (snap) => snapshots.push(snap),
      onNote: (msg) => notes.push(msg),
      onUnavailable: () => {
        unavailableCount++;
      },
    },
    {
      timers: clock.timers,
      now: clock.now,
      gate,
      initialUnavailable: opts.initialUnavailable,
    },
  );

  return {
    clock,
    gate,
    events,
    snapshots,
    notes,
    appliedOffsets,
    reopenOutcomes,
    directStopBodies,
    unavailableCount: () => unavailableCount,
    finishClose: () => releaseClose?.(),
    finishReopen: () => releaseReopen?.(),
    controller,
  };
}

// ---------- 1. Eligibility & note formatting ----------

test("canOfferAutoMatch allows only films and episodes with an active found subtitle (never live, catch-up, recordings, PiP, or unavailable)", () => {
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: SUB_ID }), true);
  assert.equal(canOfferAutoMatch({ target: EPISODE, subActive: true, subId: SUB_ID }), true);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: false, subId: SUB_ID }), false);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: null }), false);
  assert.equal(canOfferAutoMatch({ target: { channel: "c0ffee12:c:1" }, subActive: true, subId: SUB_ID }), false);
  assert.equal(canOfferAutoMatch({ target: { channel: "c0ffee12:c:1", start: 1000, stop: 2000 }, subActive: true, subId: SUB_ID }), false);
  assert.equal(canOfferAutoMatch({ target: { recording: "77" }, subActive: true, subId: SUB_ID }), false);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: SUB_ID, inPip: true }), false);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: SUB_ID, syncUnavailable: true }), false);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: SUB_ID, subsUnavailable: true }), false);
  assert.equal(canOfferAutoMatch({ target: FILM, subActive: true, subId: SUB_ID, nativeSupported: false }), false);
});

test("formatAutoMatchResultNote produces later, earlier, and already in sync phrasing", () => {
  assert.equal(formatAutoMatchResultNote({ offsetMs: 1200, alreadySynced: false }), "Subtitles moved 1.2 s later");
  assert.equal(formatAutoMatchResultNote({ offsetMs: -800, alreadySynced: false }), "Subtitles moved 0.8 s earlier");
  assert.equal(formatAutoMatchResultNote({ offsetMs: 100, alreadySynced: true }), "Already in sync");
  assert.equal(formatAutoMatchResultNote({ offsetMs: -50, alreadySynced: false }), "Already in sync");
  assert.equal(formatAutoMatchEta(22, "matching", "running"), "About 22 seconds left");
  assert.equal(formatAutoMatchEta(1, "matching", "running"), "About 1 second left");
  assert.equal(formatAutoMatchEta(2, "matching", "settling"), "Finishing up...");
  assert.equal(formatAutoMatchEta(null, "cancelling", null), "Cancelling...");
});

// ---------- 2. Strict ordering: stream closed (+ directStop) BEFORE ask ----------

test("stream is completely closed and direct/stop awaited BEFORE POST /v1/iptv/subs/sync", async () => {
  const h = makeHarness({}, { closeAsync: true });
  const p = h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 92_000, direct: true });
  await flush();

  // While closeStream is still pending, neither directStop nor POST /sync may run.
  assert.deepEqual(h.events, ["closeStream:start"]);
  assert.equal(h.controller.snapshot.phase, "closing");

  h.finishClose();
  await p;
  assert.deepEqual(h.events, ["closeStream:start", "closeStream:done", `directStop:${FILM.vod}:normal`, "syncStart"]);
  assert.deepEqual(h.directStopBodies, [{ id: FILM.vod }]);
  assert.equal(h.controller.snapshot.phase, "matching");

  // Poll finishes -> applies offset, shows note, then reopens.
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.deepEqual(h.events, [
    "closeStream:start",
    "closeStream:done",
    `directStop:${FILM.vod}:normal`,
    "syncStart",
    `status:${JOB_ID}`,
    "applyOffset:1200",
    "reopenStream:matched",
  ]);
  assert.deepEqual(h.appliedOffsets, [1200]);
  assert.deepEqual(h.notes, ["Subtitles moved 1.2 s later"]);
  assert.equal(h.controller.snapshot.phase, "idle");

  // Episode direct stop sends the exact episode lease id (<pid>:e:<eid>), never series id or device.
  const hEp = makeHarness({});
  await hEp.controller.start({ target: EPISODE, subId: SUB_ID, positionMs: 30_000, direct: true });
  assert.deepEqual(hEp.directStopBodies, [{ id: EPISODE.episode }]);
  assert.equal(serverCheckDirectStopBody({ device: "abc" }).status, 400);
});

// ---------- 3. Strict ordering: canReopen && reopenAfterMs BEFORE reopen ----------

test("never reopens while canReopen is false, and waits full reopenAfterMs even when done", async () => {
  let polls = 0;
  const h = makeHarness({
    status: async (jobId) => {
      polls++;
      if (polls === 1) {
        return { status: 200, data: { jobId, state: "running", progress: 0.45, etaSec: 18, canReopen: false, reopenAfterMs: null } };
      }
      if (polls === 2) {
        // Terminal state, but server still says canReopen: false
        return {
          status: 200,
          data: {
            jobId,
            state: "done",
            ok: true,
            canReopen: false,
            reopenAfterMs: 900,
            result: { ok: true, offsetMs: -1500, confidence: 0.95, alreadySynced: false, label: "Moved -1.5 s", subId: SUB_ID, saved: false },
          },
        };
      }
      // Now canReopen: true, with an extra 600 ms settle delay
      return {
        status: 200,
        data: {
          jobId,
          state: "done",
          ok: true,
          canReopen: true,
          reopenAfterMs: 600,
          result: { ok: true, offsetMs: -1500, confidence: 0.95, alreadySynced: false, label: "Moved -1.5 s", subId: SUB_ID, saved: false },
        },
      };
    },
  });

  await h.controller.start({ target: EPISODE, subId: SUB_ID, positionMs: 120_000 });
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(h.controller.snapshot.progress, 0.45);
  assert.equal(h.controller.snapshot.etaSec, 18);
  assert.equal(h.reopenOutcomes.length, 0);

  // Poll 2: state=done but canReopen=false -> MUST NOT reopen!
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(h.reopenOutcomes.length, 0);
  assert.equal(h.appliedOffsets.length, 0);

  // Wait 900 ms -> poll 3 gets canReopen=true, reopenAfterMs=600 -> still MUST NOT reopen before 600 ms!
  await h.clock.advance(900);
  assert.equal(h.controller.snapshot.phase, "settling_reopen");
  assert.equal(h.reopenOutcomes.length, 0);

  await h.clock.advance(599);
  assert.equal(h.reopenOutcomes.length, 0);

  // Final 1 ms completes reopenAfterMs -> applies offset and reopens!
  await h.clock.advance(1);
  assert.deepEqual(h.appliedOffsets, [-1500]);
  assert.deepEqual(h.notes, ["Subtitles moved 1.5 s earlier"]);
  assert.equal(h.reopenOutcomes.length, 1);
  assert.equal(h.controller.snapshot.phase, "idle");
});

test("unsure/failed result leaves timing unchanged, shows server sentence, and reopens after canReopen", async () => {
  const serverMsg = "Couldn't match these subtitles confidently. Use subtitle timing instead.";
  const h = makeHarness({
    status: async (jobId) => ({
      status: 200,
      data: { jobId, state: "failed", ok: false, error: serverMsg, code: "low_confidence", canReopen: true, reopenAfterMs: 400 },
    }),
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 45_000 });
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(h.reopenOutcomes.length, 0);

  await h.clock.advance(400);
  assert.deepEqual(h.appliedOffsets, []);
  assert.deepEqual(h.notes, [serverMsg]);
  assert.equal(h.reopenOutcomes.length, 1);
  assert.equal(h.reopenOutcomes[0].kind, "unsure");
});

test("cancel respects canReopen: false + reopenAfterMs before reopening playback", async () => {
  let statusCalls = 0;
  const h = makeHarness({
    status: async (jobId) => {
      statusCalls++;
      if (statusCalls === 1) {
        return { status: 200, data: { jobId, state: "running", progress: 0.25, etaSec: 30, canReopen: false, reopenAfterMs: null } };
      }
      return {
        status: 200,
        data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: true, reopenAfterMs: 0 },
      };
    },
    cancel: async (jobId) => ({
      status: 200,
      data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: false, reopenAfterMs: 1150 },
    }),
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 30_000 });
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(h.controller.snapshot.phase, "matching");

  h.controller.cancel();
  await flush();
  assert.equal(h.controller.snapshot.phase, "cancelling");
  assert.equal(h.reopenOutcomes.length, 0);

  // Before 1150 ms elapses, MUST NOT reopen.
  await h.clock.advance(1149);
  assert.equal(h.reopenOutcomes.length, 0);

  // At 1150 ms polls status -> canReopen: true -> reopens without touching offset.
  await h.clock.advance(1);
  assert.deepEqual(h.appliedOffsets, []);
  assert.equal(h.reopenOutcomes.length, 1);
  assert.equal(h.reopenOutcomes[0].kind, "cancelled");
  assert.equal(h.controller.snapshot.phase, "idle");

  // Also when cancel directly answers canReopen: true with reopenAfterMs > 0, must still wait full reopenAfterMs.
  const h2 = makeHarness({
    cancel: async (jobId) => ({
      status: 200,
      data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: true, reopenAfterMs: 500 },
    }),
  });
  await h2.controller.start({ target: FILM, subId: SUB_ID, positionMs: 30_000 });
  h2.controller.cancel();
  await flush();
  assert.equal(h2.reopenOutcomes.length, 0);
  await h2.clock.advance(499);
  assert.equal(h2.reopenOutcomes.length, 0);
  await h2.clock.advance(1);
  assert.equal(h2.reopenOutcomes.length, 1);
});

// ---------- 4. Lost network during poll + 75 s hard safety give-up ----------

test("lost network during status polls waits safely, retries, and gives up and reopens after 75 s", async () => {
  let attempts = 0;
  const h = makeHarness({
    status: async () => {
      attempts++;
      return { status: 0, data: { code: "network", error: "Failed to fetch" } };
    },
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 60_000 });
  // After 10 s of failed polls, still retrying safely and NEVER reopened early.
  await h.clock.advance(10_000);
  assert.ok(attempts >= 4);
  assert.equal(h.reopenOutcomes.length, 0);
  assert.equal(h.controller.snapshot.phase, "matching");

  // Just before 75 s: still waiting safely.
  await h.clock.advance(SUBSYNC_GIVE_UP_MS - 10_001);
  assert.equal(h.reopenOutcomes.length, 0);

  // At 75 s: gives up and reopens cleanly.
  await h.clock.advance(1);
  assert.equal(h.reopenOutcomes.length, 1);
  assert.equal(h.reopenOutcomes[0].kind, "timeout");
  assert.equal(h.controller.snapshot.phase, "idle");
});

test("transient status failures recover when network returns without giving up", async () => {
  let attempts = 0;
  const h = makeHarness({
    status: async (jobId) => {
      attempts++;
      if (attempts <= 2) return { status: 0, data: { code: "network" } };
      return {
        status: 200,
        data: {
          jobId,
          state: "done",
          ok: true,
          canReopen: true,
          reopenAfterMs: 0,
          result: { ok: true, offsetMs: 0, confidence: 0.99, alreadySynced: true, label: "Already in sync", subId: SUB_ID, saved: false },
        },
      };
    },
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 10_000 });
  await h.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(h.reopenOutcomes.length, 0);
  await h.clock.advance(SUBSYNC_ERROR_RETRY_MS);
  assert.equal(h.reopenOutcomes.length, 0);
  await h.clock.advance(SUBSYNC_ERROR_RETRY_MS);
  assert.equal(h.reopenOutcomes.length, 1);
  assert.deepEqual(h.notes, ["Already in sync"]);
});

// ---------- 5. Closing the player during a match & starting something else ----------

test("closing player during a match cancels on server, never reopens old player, and blocks next title until canReopen + reopenAfterMs", async () => {
  const h = makeHarness({
    status: async (jobId) => ({
      status: 200,
      data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: true, reopenAfterMs: 300 },
    }),
    cancel: async (jobId) => ({
      status: 200,
      data: { jobId, state: "cancelled", ok: false, error: "Auto-match was cancelled.", code: "cancelled", canReopen: false, reopenAfterMs: 1200 },
    }),
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 50_000 });
  assert.equal(h.controller.snapshot.phase, "matching");

  // User leaves player during match: sends keepalive cancel, never reopens old player.
  const abandonP = h.controller.abandon(true);
  await flush();
  assert.ok(h.events.includes(`cancel:${JOB_ID}:keepalive`));
  assert.equal(h.reopenOutcomes.length, 0);

  // User immediately starts something else: gate must stay closed until canReopen + reopenAfterMs!
  let nextTitleOpened = false;
  void h.gate.wait().then(() => {
    nextTitleOpened = true;
  });
  await flush();
  assert.equal(nextTitleOpened, false);

  // Still settling after 1199 ms -> next title still blocked.
  await h.clock.advance(1199);
  assert.equal(nextTitleOpened, false);

  // At 1200 ms -> status poll gets canReopen: true, reopenAfterMs: 300 -> still blocked for 300 ms!
  await h.clock.advance(1);
  assert.equal(nextTitleOpened, false);
  await h.clock.advance(299);
  assert.equal(nextTitleOpened, false);

  // At +300 ms -> release gate opens for next title, old player NEVER reopened!
  await h.clock.advance(1);
  await abandonP;
  assert.equal(nextTitleOpened, true);
  assert.equal(h.reopenOutcomes.length, 0);
  assert.equal(h.controller.snapshot.phase, "idle");
});

// ---------- 6. Server 404 / 503 unavailable hides row for session; network start error waits safely ----------

test("404 route missing, 501, or 503 unavailable marks auto-match unavailable with plain sentence (never raw not found)", async () => {
  for (const resp of [
    { status: 404, data: { error: "not found" } },
    { status: 501, data: { error: "not implemented" } },
    { status: 503, data: { ok: false, error: "Auto-match isn't available on this server right now.", code: "unavailable" } },
  ]) {
    const h = makeHarness({ start: async () => resp });
    await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 20_000 });
    await flush();
    assert.equal(h.unavailableCount(), 1);
    assert.equal(h.controller.snapshot.unavailable, true);
    assert.deepEqual(h.notes, ["Auto-match isn't available on this server right now."]);
    assert.equal(h.reopenOutcomes.length, 1);
    assert.equal(h.reopenOutcomes[0].kind, "unavailable");
  }
});

test("404 with code not_available or not_found does NOT hide row permanently; network start error waits until 75 s before trying once", async () => {
  const hNotAvail = makeHarness({
    start: async () => ({ status: 404, data: { ok: false, error: "Stream not available for this title.", code: "not_available" } }),
  });
  await hNotAvail.controller.start({ target: EPISODE, subId: SUB_ID, positionMs: 20_000 });
  await flush();
  assert.equal(hNotAvail.unavailableCount(), 0);
  assert.equal(hNotAvail.controller.snapshot.unavailable, false);
  assert.deepEqual(hNotAvail.notes, ["Stream not available for this title."]);
  assert.equal(hNotAvail.reopenOutcomes.length, 1);

  const h404 = makeHarness({
    start: async () => ({ status: 404, data: { ok: false, error: "subtitle not found", code: "not_found" } }),
  });
  await h404.controller.start({ target: FILM, subId: SUB_ID, positionMs: 20_000 });
  await flush();
  assert.equal(h404.unavailableCount(), 0);
  assert.equal(h404.controller.snapshot.unavailable, false);
  assert.deepEqual(h404.notes, ["subtitle not found"]);
  assert.equal(h404.reopenOutcomes.length, 1);

  // status: 0 on start -> server release is unknown -> never reopens before 75 s, then tries once at 75 s.
  const hNet = makeHarness({ start: async () => ({ status: 0, data: null }) });
  await hNet.controller.start({ target: FILM, subId: SUB_ID, positionMs: 20_000 });
  await flush();
  assert.equal(hNet.reopenOutcomes.length, 0);
  await hNet.clock.advance(SUBSYNC_SAFE_FALLBACK_MS);
  assert.equal(hNet.reopenOutcomes.length, 0);
  await hNet.clock.advance(SUBSYNC_GIVE_UP_MS - SUBSYNC_SAFE_FALLBACK_MS - 1);
  assert.equal(hNet.reopenOutcomes.length, 0);
  await hNet.clock.advance(1);
  assert.equal(hNet.reopenOutcomes.length, 1);
});

test("tick() enforces 75 s safety cap even while a start or cancel POST is hung inFlight", async () => {
  let startCall = 0;
  let resolveHungStart: ((v: { status: number; data: unknown }) => void) | null = null;
  let resolveRun2Status: ((v: { status: number; data: unknown }) => void) | null = null;
  const hStart = makeHarness({
    start: () => {
      startCall++;
      if (startCall === 1) {
        return new Promise((r) => {
          resolveHungStart = r;
        });
      }
      return Promise.resolve({
        status: 200,
        data: { ok: true, jobId: JOB_ID, state: "queued", canReopen: false, reopenAfterMs: null },
      });
    },
    status: () =>
      new Promise((r) => {
        resolveRun2Status = r;
      }),
  });
  void hStart.controller.start({ target: FILM, subId: SUB_ID, positionMs: 40_000 });
  await flush();
  assert.equal(hStart.controller.snapshot.phase, "starting");

  // At 74.999 s: still waiting safely.
  hStart.clock.advanceFrozen(SUBSYNC_GIVE_UP_MS - 1);
  hStart.controller.tick();
  await flush();
  assert.equal(hStart.reopenOutcomes.length, 0);

  // At 75 s: gives up and reopens once even though POST /sync is still hung.
  hStart.clock.advanceFrozen(1);
  hStart.controller.tick();
  await flush();
  assert.equal(hStart.reopenOutcomes.length, 1);
  assert.equal(hStart.reopenOutcomes[0].kind, "timeout");
  assert.equal(hStart.controller.snapshot.phase, "idle");

  // Start a SECOND run while run 1's hung POST /sync is still pending; gate must stay closed until run 2 releases.
  await hStart.controller.start({ target: FILM, subId: SUB_ID, positionMs: 45_000 });
  assert.equal(hStart.controller.snapshot.phase, "matching");
  let run2GateOpened = false;
  void hStart.gate.wait().then(() => {
    run2GateOpened = true;
  });
  await flush();
  assert.equal(run2GateOpened, false);

  // Late response from run 1's hung POST MUST NOT open run 2's sharedSubSyncGate or disturb run 2.
  resolveHungStart?.({ status: 200, data: { ok: true, jobId: JOB_ID, state: "queued", canReopen: false, reopenAfterMs: null } });
  await flush();
  assert.equal(run2GateOpened, false);
  assert.equal(hStart.controller.snapshot.phase, "matching");
  assert.equal(hStart.reopenOutcomes.length, 1);

  // Run 2 polls and releases cleanly -> NOW gate opens.
  await hStart.clock.advance(SUBSYNC_POLL_MS);
  assert.equal(run2GateOpened, false);
  resolveRun2Status?.({
    status: 200,
    data: {
      jobId: JOB_ID,
      state: "done",
      ok: true,
      canReopen: true,
      reopenAfterMs: 0,
      result: { ok: true, offsetMs: 0, confidence: 0.99, alreadySynced: true, label: "Already in sync", subId: SUB_ID, saved: false },
    },
  });
  await flush();
  assert.equal(run2GateOpened, true);
  assert.equal(hStart.reopenOutcomes.length, 2);
  assert.equal(hStart.controller.snapshot.phase, "idle");

  // Same protection when run 1 hung in closeStream / directStop and settles after run 2 starts.
  let directStopCalls = 0;
  let resolveHungDirectStop: ((v: { status: number; data: unknown }) => void) | null = null;
  const hDirect = makeHarness({
    directStop: () => {
      directStopCalls++;
      if (directStopCalls === 1) {
        return new Promise((r) => {
          resolveHungDirectStop = r;
        });
      }
      return Promise.resolve({ status: 200, data: { ok: true, released: true } });
    },
  });
  void hDirect.controller.start({ target: FILM, subId: SUB_ID, positionMs: 50_000, direct: true });
  await flush();
  assert.equal(hDirect.controller.snapshot.phase, "closing");
  hDirect.clock.advanceFrozen(SUBSYNC_GIVE_UP_MS);
  hDirect.controller.tick();
  await flush();
  assert.equal(hDirect.controller.snapshot.phase, "idle");

  await hDirect.controller.start({ target: FILM, subId: SUB_ID, positionMs: 52_000, direct: true });
  assert.equal(hDirect.controller.snapshot.phase, "matching");
  let directGateOpened = false;
  void hDirect.gate.wait().then(() => {
    directGateOpened = true;
  });
  await flush();
  resolveHungDirectStop?.({ status: 200, data: { ok: true, released: true } });
  await flush();
  assert.equal(directGateOpened, false);
  assert.equal(hDirect.controller.snapshot.phase, "matching");

  // Hung closeStream settling after timeout must NOT fire a late directStop against a newer run.
  const hClose = makeHarness({}, { closeAsync: true });
  void hClose.controller.start({ target: FILM, subId: SUB_ID, positionMs: 55_000, direct: true });
  await flush();
  assert.equal(hClose.controller.snapshot.phase, "closing");
  hClose.clock.advanceFrozen(SUBSYNC_GIVE_UP_MS);
  hClose.controller.tick();
  await flush();
  assert.equal(hClose.controller.snapshot.phase, "idle");
  assert.equal(hClose.directStopBodies.length, 0);
  hClose.finishClose();
  await flush();
  assert.equal(hClose.directStopBodies.length, 0);

  // Same for a hung cancel POST.
  const hCancel = makeHarness({
    cancel: () => new Promise(() => undefined),
  });
  await hCancel.controller.start({ target: FILM, subId: SUB_ID, positionMs: 40_000 });
  hCancel.controller.cancel();
  await flush();
  assert.equal(hCancel.controller.snapshot.phase, "cancelling");

  hCancel.clock.advanceFrozen(SUBSYNC_GIVE_UP_MS - 1);
  hCancel.controller.tick();
  await flush();
  assert.equal(hCancel.reopenOutcomes.length, 0);

  hCancel.clock.advanceFrozen(1);
  hCancel.controller.tick();
  await flush();
  assert.equal(hCancel.reopenOutcomes.length, 1);
  assert.equal(hCancel.reopenOutcomes[0].kind, "timeout");
});

// ---------- 7. External tick() drives state machine even if JS timers are completely frozen (phone WebView) ----------

test("external tick() advances polling and reopenAfterMs even when JS setTimeout never fires", async () => {
  let polls = 0;
  const h = makeHarness({
    status: async (jobId) => {
      polls++;
      if (polls === 1) {
        return { status: 200, data: { jobId, state: "running", progress: 0.6, etaSec: 8, canReopen: false, reopenAfterMs: null } };
      }
      return {
        status: 200,
        data: {
          jobId,
          state: "done",
          ok: true,
          canReopen: true,
          reopenAfterMs: 1000,
          result: { ok: true, offsetMs: 2400, confidence: 0.97, alreadySynced: false, label: "Moved +2.4 s", subId: SUB_ID, saved: false },
        },
      };
    },
  });

  await h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 70_000 });
  // Advance wall clock WITHOUT firing JS timers (frozen WebView).
  h.clock.advanceFrozen(SUBSYNC_POLL_MS);
  h.controller.tick();
  await flush();
  assert.equal(polls, 1);
  assert.equal(h.controller.snapshot.progress, 0.6);

  h.clock.advanceFrozen(SUBSYNC_POLL_MS);
  h.controller.tick();
  await flush();
  assert.equal(polls, 2);
  assert.equal(h.controller.snapshot.phase, "settling_reopen");
  assert.equal(h.reopenOutcomes.length, 0);

  // Reopen settle wait driven purely by tick()
  h.clock.advanceFrozen(500);
  h.controller.tick();
  await flush();
  assert.equal(h.reopenOutcomes.length, 0);

  h.clock.advanceFrozen(500);
  h.controller.tick();
  await flush();
  assert.deepEqual(h.appliedOffsets, [2400]);
  assert.deepEqual(h.notes, ["Subtitles moved 2.4 s later"]);
  assert.equal(h.reopenOutcomes.length, 1);
});

test("leaving while the film is reopening lets go of the gate once the reopen has settled (no later title waits for ever)", async () => {
  const h = makeHarness({}, { reopenAsync: true });
  void h.controller.start({ target: FILM, subId: SUB_ID, positionMs: 60_000 });
  await flush();
  for (let i = 0; i < 20 && h.controller.snapshot.phase !== "reopening"; i++) await h.clock.advance(1_000);
  assert.equal(h.controller.snapshot.phase, "reopening");

  void h.controller.abandon(false);
  let nextTitleOpened = false;
  void h.gate.wait().then(() => { nextTitleOpened = true; });
  await flush();
  assert.equal(nextTitleOpened, false); // the old title's link request is still running

  h.finishReopen();
  await flush();
  assert.equal(h.controller.snapshot.phase, "idle");
  assert.equal(nextTitleOpened, true);
});
