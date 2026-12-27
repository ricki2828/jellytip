// IPTV external subtitle auto-match (pause-and-listen) state machine.
// Pure TypeScript (zero React/DOM/Capacitor imports); single owner of auto-match state for both web and phone players.
// Enforces the one-connection invariant:
//   1. The player stream is closed (including POST /v1/iptv/direct/stop when direct) BEFORE POST /v1/iptv/subs/sync.
//   2. Playback reopens ONLY after canReopen === true AND reopenAfterMs has elapsed (or the 75 s hard safety cap).
//   3. Closing the player or starting something else during a match cancels on the server and holds the shared release gate.
import type { PlayTarget } from "./iptvPlay.ts";
import { clampOffsetMs, iptvSubTarget, type IptvSubTarget } from "./iptvSubtitles.ts";

export const SUBSYNC_POLL_MS = 1_000;
export const SUBSYNC_ERROR_RETRY_MS = 2_000;
export const SUBSYNC_SETTLE_POLL_MIN_MS = 250;
export const SUBSYNC_SAFE_FALLBACK_MS = 1_500;
export const SUBSYNC_GIVE_UP_MS = 75_000;
export const SUBSYNC_MAX_POS_MS = 86_400_000;
export const SUBSYNC_ALREADY_SYNCED_MS = 150;

export const AUTO_MATCH_ROW_TITLE = "Auto-match timing";
export const AUTO_MATCH_ROW_HINT = "Pauses the film for up to a minute";
export const AUTO_MATCH_PANEL_TITLE = "Matching subtitles to the sound...";

const JOB_ID_RE = /^[0-9a-f]{12}$/;
const SUB_ID_RE = /^[0-9a-f]{16}$/;

export type AutoMatchPhase =
  | "idle"
  | "closing"
  | "starting"
  | "matching"
  | "cancelling"
  | "settling_reopen"
  | "reopening";

export type AutoMatchServerState =
  | "queued"
  | "waiting"
  | "running"
  | "settling"
  | "done"
  | "failed"
  | "cancelled";

export interface AutoMatchResult {
  offsetMs: number;
  confidence: number;
  alreadySynced: boolean;
  label: string;
  subId: string;
}

export interface AutoMatchJobView {
  jobId: string;
  state: AutoMatchServerState;
  progress: number | null;
  etaSec: number | null;
  canReopen: boolean;
  reopenAfterMs: number | null;
  ok: boolean;
  result: AutoMatchResult | null;
  error: string | null;
  code: string | null;
}

export interface AutoMatchStartError {
  unavailable: boolean;
  message: string;
  canReopen: boolean;
  reopenAfterMs: number | null;
}

export interface AutoMatchSnapshot {
  phase: AutoMatchPhase;
  active: boolean;
  jobId: string | null;
  serverState: AutoMatchServerState | null;
  progress: number;
  etaSec: number | null;
  etaText: string;
  canCancel: boolean;
  cancelling: boolean;
  unavailable: boolean;
}

export interface AutoMatchRequest {
  target: PlayTarget | null | undefined;
  subId: string;
  positionMs: number;
  direct?: boolean;
}

export interface AutoMatchOutcome {
  kind: "matched" | "unsure" | "cancelled" | "error" | "unavailable" | "timeout";
  offsetMs?: number;
  note: string;
}

export interface IptvSubSyncTransport {
  directStop?: (id: string, keepalive?: boolean) => Promise<{ status: number; data: unknown }>;
  start: (body: Record<string, unknown>) => Promise<{ status: number; data: unknown }>;
  status: (jobId: string) => Promise<{ status: number; data: unknown }>;
  cancel: (jobId: string, keepalive?: boolean) => Promise<{ status: number; data: unknown }>;
}

export interface IptvSubSyncAdapter {
  // Must save watching position and genuinely close the stream connection before resolving.
  closeStream: () => Promise<void> | void;
  // Reopens playback at the saved position/state. Called ONLY after canReopen && reopenAfterMs.
  reopenStream: (outcome: AutoMatchOutcome) => Promise<void> | void;
  // Applies and persists the matched offset (like a hand-made timing adjustment).
  applyOffset: (offsetMs: number) => void;
  onChange: (snap: AutoMatchSnapshot) => void;
  onNote: (msg: string) => void;
  onUnavailable?: () => void;
}

export interface SubSyncTimers {
  set: (fn: () => void, ms: number) => unknown;
  clear: (handle: unknown) => void;
}

const defaultTimers: SubSyncTimers = {
  set: (fn, ms) => setTimeout(fn, ms),
  clear: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
};

const rec = (v: unknown): Record<string, unknown> =>
  v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {};
const str = (v: unknown): string => (typeof v === "string" ? v.trim() : "");
const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);

// ---------- Pure helpers & parsers ----------

export function canOfferAutoMatch(opts: {
  target: PlayTarget | null | undefined;
  subActive: boolean;
  subId: string | null | undefined;
  subsUnavailable?: boolean;
  syncUnavailable?: boolean;
  inPip?: boolean;
  nativeSupported?: boolean;
}): boolean {
  if (opts.subsUnavailable || opts.syncUnavailable || opts.inPip) return false;
  if (opts.nativeSupported === false) return false;
  if (!opts.subActive || !opts.subId || !SUB_ID_RE.test(opts.subId)) return false;
  return iptvSubTarget(opts.target) != null;
}

export function iptvSubSyncStartBody(
  target: IptvSubTarget,
  subId: string,
  positionMs: number,
): Record<string, unknown> {
  const pos = Number.isFinite(positionMs) ? Math.max(0, Math.min(SUBSYNC_MAX_POS_MS, Math.round(positionMs))) : 0;
  return {
    item: target.item,
    ...(target.series ? { series: target.series } : {}),
    subId,
    positionMs: pos,
  };
}

export function iptvSubSyncStatusPath(jobId: string): string | null {
  return JOB_ID_RE.test(jobId) ? `v1/iptv/subs/sync/${jobId}` : null;
}

export function iptvSubSyncCancelPath(jobId: string): string | null {
  return JOB_ID_RE.test(jobId) ? `v1/iptv/subs/sync/${jobId}/cancel` : null;
}

export function formatAutoMatchResultNote(result: { offsetMs: number; alreadySynced?: boolean }): string {
  const off = clampOffsetMs(result.offsetMs);
  if (result.alreadySynced || Math.abs(off) < SUBSYNC_ALREADY_SYNCED_MS) {
    return "Already in sync";
  }
  const sec = (Math.abs(off) / 1000).toFixed(1);
  return off > 0 ? `Subtitles moved ${sec} s later` : `Subtitles moved ${sec} s earlier`;
}

export function formatAutoMatchEta(
  etaSec: number | null,
  phase: AutoMatchPhase,
  serverState: AutoMatchServerState | null = null,
): string {
  if (phase === "cancelling") return "Cancelling...";
  if (phase === "closing" || phase === "starting") return "Starting...";
  if (phase === "settling_reopen" || phase === "reopening") return "Resuming playback...";
  if (serverState === "settling") return "Finishing up...";
  if (etaSec != null && Number.isFinite(etaSec) && etaSec > 0) {
    const s = Math.max(1, Math.round(etaSec));
    return s === 1 ? "About 1 second left" : `About ${s} seconds left`;
  }
  return "Up to a minute";
}

export function classifySyncStartError(status: number, data: unknown): AutoMatchStartError {
  const o = rec(data);
  const code = str(o.code);
  const err = str(o.error);
  const reopenAfterMs = num(o.reopenAfterMs);
  const routeMissing = (status === 404 && !code) || status === 501;
  const matcherUnavailable = status === 503 && code === "unavailable";
  if (routeMissing || matcherUnavailable) {
    return {
      unavailable: true,
      message: matcherUnavailable && err ? err : "Auto-match isn't available on this server right now.",
      canReopen: typeof o.canReopen === "boolean" ? o.canReopen : true,
      reopenAfterMs: reopenAfterMs != null ? Math.max(0, Math.round(reopenAfterMs)) : 0,
    };
  }
  if (status === 0) {
    return {
      unavailable: false,
      message: "Couldn't reach the server for auto-match. Resuming playback.",
      canReopen: typeof o.canReopen === "boolean" ? o.canReopen : false,
      reopenAfterMs: reopenAfterMs != null ? Math.max(0, Math.round(reopenAfterMs)) : null,
    };
  }
  const serverUnknown = status >= 500 && typeof o.canReopen !== "boolean";
  const canReopen = typeof o.canReopen === "boolean" ? o.canReopen : !serverUnknown;
  const fallback =
    status === 409
      ? "Another stream is active on this account right now."
      : status === 429
        ? "Auto-match is busy right now. Try again in a minute."
        : "Couldn't auto-match these subtitles right now.";
  return {
    unavailable: false,
    message: err || fallback,
    canReopen,
    reopenAfterMs: reopenAfterMs != null ? Math.max(0, Math.round(reopenAfterMs)) : canReopen ? 0 : null,
  };
}

const VALID_STATES = new Set<string>(["queued", "waiting", "running", "settling", "done", "failed", "cancelled"]);

export function parseSyncJobView(status: number, data: unknown): AutoMatchJobView | null {
  if (status !== 200) return null;
  const o = rec(data);
  const stateRaw = str(o.state);
  if (!VALID_STATES.has(stateRaw)) return null;
  const state = stateRaw as AutoMatchServerState;
  const jobId = str(o.jobId);
  const rawProgress = num(o.progress);
  const progress = rawProgress != null ? Math.max(0, Math.min(1, rawProgress)) : null;
  const rawEta = num(o.etaSec);
  const etaSec = rawEta != null && rawEta >= 0 ? rawEta : null;
  const canReopen = o.canReopen === true;
  const rawReopen = num(o.reopenAfterMs);
  const reopenAfterMs = rawReopen != null ? Math.max(0, Math.round(rawReopen)) : null;
  const ok = o.ok === true;
  const error = str(o.error) || null;
  const code = str(o.code) || null;

  let result: AutoMatchResult | null = null;
  if (state === "done" && ok) {
    const r = rec(o.result);
    const off = num(r.offsetMs);
    if (r.ok === true && off != null) {
      result = {
        offsetMs: clampOffsetMs(off),
        confidence: num(r.confidence) ?? 0,
        alreadySynced: r.alreadySynced === true || Math.abs(off) < SUBSYNC_ALREADY_SYNCED_MS,
        label: str(r.label),
        subId: str(r.subId),
      };
    }
  }
  return { jobId, state, progress, etaSec, canReopen, reopenAfterMs, ok, result, error, code };
}

// ---------- Shared release gate across player closes / starting something else ----------

export class SubSyncReleaseGate {
  private pending: Promise<void> = Promise.resolve();

  track(p: Promise<void>): void {
    const safe = p.catch(() => undefined);
    this.pending = this.pending.then(() => safe);
  }

  wait(): Promise<void> {
    return this.pending;
  }
}

export const sharedSubSyncGate = new SubSyncReleaseGate();

// ---------- Single-owner state machine controller ----------

export interface IptvSubSyncOptions {
  initialUnavailable?: boolean;
  timers?: SubSyncTimers;
  now?: () => number;
  gate?: SubSyncReleaseGate;
  pollMs?: number;
  errorRetryMs?: number;
  giveUpMs?: number;
}

export class IptvSubSyncController {
  private readonly transport: IptvSubSyncTransport;
  private readonly adapter: IptvSubSyncAdapter;
  private readonly timers: SubSyncTimers;
  private readonly now: () => number;
  private readonly gate: SubSyncReleaseGate;
  private readonly pollMs: number;
  private readonly errorRetryMs: number;
  private readonly giveUpMs: number;

  private phase: AutoMatchPhase = "idle";
  private jobId: string | null = null;
  private serverState: AutoMatchServerState | null = null;
  private progress = 0;
  private etaSec: number | null = null;
  private unavailable: boolean;

  private runId = 0;
  private startedAt = 0;
  private inFlight = false;
  private cancelInFlight = false;
  private cancelRequested = false;
  private abandoned = false;
  private timerHandle: unknown = null;
  private scheduledAtMs: number | null = null;
  private scheduledAction: (() => void) | null = null;
  private releaseResolver: (() => void) | null = null;
  private releasePromise: Promise<void> | null = null;
  private pendingOutcome: AutoMatchOutcome | null = null;

  constructor(
    transport: IptvSubSyncTransport,
    adapter: IptvSubSyncAdapter,
    opts: IptvSubSyncOptions = {},
  ) {
    this.transport = transport;
    this.adapter = adapter;
    this.timers = opts.timers ?? defaultTimers;
    this.now = opts.now ?? (() => Date.now());
    this.gate = opts.gate ?? sharedSubSyncGate;
    this.pollMs = opts.pollMs ?? SUBSYNC_POLL_MS;
    this.errorRetryMs = opts.errorRetryMs ?? SUBSYNC_ERROR_RETRY_MS;
    this.giveUpMs = opts.giveUpMs ?? SUBSYNC_GIVE_UP_MS;
    this.unavailable = !!opts.initialUnavailable;
  }

  get snapshot(): AutoMatchSnapshot {
    return {
      phase: this.phase,
      active: this.phase !== "idle",
      jobId: this.jobId,
      serverState: this.serverState,
      progress: this.progress,
      etaSec: this.etaSec,
      etaText: formatAutoMatchEta(this.etaSec, this.phase, this.serverState),
      canCancel: this.phase === "closing" || this.phase === "starting" || this.phase === "matching",
      cancelling: this.phase === "cancelling",
      unavailable: this.unavailable,
    };
  }

  private emit() {
    this.adapter.onChange(this.snapshot);
  }

  private clearScheduled() {
    if (this.timerHandle !== null) {
      this.timers.clear(this.timerHandle);
      this.timerHandle = null;
    }
    this.scheduledAtMs = null;
    this.scheduledAction = null;
  }

  private schedule(delayMs: number, fn: () => void) {
    this.clearScheduled();
    const wait = Math.max(0, Math.round(delayMs));
    this.scheduledAtMs = this.now() + wait;
    this.scheduledAction = fn;
    this.timerHandle = this.timers.set(() => {
      this.timerHandle = null;
      this.scheduledAtMs = null;
      const action = this.scheduledAction;
      this.scheduledAction = null;
      action?.();
    }, wait);
  }

  // Called by native foreground Handler every ~1 s so sleeping WebView timers never stall polling or reopen waits.
  tick(): void {
    if (this.phase === "idle") return;
    if (
      (this.phase === "closing" || this.phase === "starting" || this.phase === "matching" || this.phase === "cancelling") &&
      this.startedAt > 0 &&
      this.now() - this.startedAt >= this.giveUpMs
    ) {
      this.handleGiveUp(this.runId);
      return;
    }
    if (this.inFlight || this.cancelInFlight) return;
    if (this.scheduledAction != null && this.scheduledAtMs != null && this.now() >= this.scheduledAtMs) {
      const action = this.scheduledAction;
      this.clearScheduled();
      action();
    }
  }

  private openReleaseGate(): Promise<void> {
    if (!this.releasePromise) {
      this.releasePromise = new Promise<void>((resolve) => {
        this.releaseResolver = resolve;
      });
      this.gate.track(this.releasePromise);
    }
    return this.releasePromise;
  }

  private resolveReleaseGate() {
    const r = this.releaseResolver;
    this.releaseResolver = null;
    this.releasePromise = null;
    r?.();
  }

  private markUnavailable() {
    if (!this.unavailable) {
      this.unavailable = true;
      this.adapter.onUnavailable?.();
    }
  }

  // Start an auto-match run. Guarantees closeStream (+ directStop) completes BEFORE POST /v1/iptv/subs/sync.
  async start(req: AutoMatchRequest): Promise<void> {
    if (this.phase !== "idle" || this.unavailable) return;
    const subTarget = iptvSubTarget(req.target);
    if (!subTarget || !SUB_ID_RE.test(req.subId)) return;

    const myRun = ++this.runId;
    this.clearScheduled();
    this.jobId = null;
    this.serverState = null;
    this.progress = 0;
    this.etaSec = null;
    this.inFlight = true;
    this.cancelInFlight = false;
    this.cancelRequested = false;
    this.abandoned = false;
    this.pendingOutcome = null;
    this.startedAt = this.now();
    this.openReleaseGate();

    this.phase = "closing";
    this.emit();

    try {
      await this.adapter.closeStream();
    } catch {
      // Even if teardown threw, still respect directStop / abort state below.
    }
    if (myRun !== this.runId) return;
    if (req.direct && typeof this.transport.directStop === "function") {
      try {
        await this.transport.directStop(subTarget.item, false);
      } catch {
        // Best-effort direct stop; still awaited before POST /sync.
      }
    }

    if (myRun !== this.runId) return;

    if (this.abandoned) {
      this.finishAbandoned(myRun);
      return;
    }
    if (this.cancelRequested) {
      this.inFlight = false;
      this.enterSettlingReopen(myRun, 0, { kind: "cancelled", note: "Auto-match was cancelled." });
      return;
    }

    // Stream is closed; now ask the server to start matching.
    this.phase = "starting";
    this.emit();

    let res: { status: number; data: unknown };
    try {
      res = await this.transport.start(iptvSubSyncStartBody(subTarget, req.subId, req.positionMs));
    } catch {
      res = { status: 0, data: null };
    }

    if (myRun !== this.runId) return;

    const view = parseSyncJobView(res.status, res.data);
    if (res.status === 200 && view && JOB_ID_RE.test(view.jobId)) {
      this.jobId = view.jobId;
      this.serverState = view.state;
      this.startedAt = this.now();
      if (view.progress != null) this.progress = view.progress;
      if (view.etaSec != null) this.etaSec = view.etaSec;
      this.inFlight = false;

      if (this.abandoned || this.cancelRequested) {
        this.beginCancel(myRun, this.abandoned);
        return;
      }

      if (view.state === "done" || view.state === "failed" || view.state === "cancelled") {
        this.handleTerminalView(myRun, view);
        return;
      }

      this.phase = "matching";
      this.emit();
      this.schedule(this.pollMs, () => void this.runPoll(myRun));
      return;
    }

    // Start failed (400/403/404/409/429/503/network): no jobId started.
    this.inFlight = false;
    const err = classifySyncStartError(res.status, res.data);
    if (err.unavailable) {
      this.markUnavailable();
    }
    const remainingToCap = Math.max(0, this.giveUpMs - (this.now() - this.startedAt));
    // Never open a stream before server release is known; when unknown (e.g. dropped POST), wait until 75 s after start.
    const waitMs = err.canReopen ? Math.max(0, err.reopenAfterMs ?? 0) : remainingToCap;
    if (this.abandoned) {
      this.scheduleAbandonedRelease(myRun, waitMs);
      return;
    }
    const outcome: AutoMatchOutcome = {
      kind: err.unavailable ? "unavailable" : "error",
      note: err.message,
    };
    this.enterSettlingReopen(myRun, waitMs, outcome);
  }

  // User tapped Cancel (or pressed Back/Escape on the calm panel). Film will resume once canReopen && reopenAfterMs.
  cancel(): void {
    if (this.phase === "idle" || this.phase === "settling_reopen" || this.phase === "reopening") return;
    if (this.cancelRequested) return;
    this.cancelRequested = true;
    const myRun = this.runId;

    if (this.phase === "closing" || this.phase === "starting") {
      // In-flight closeStream or start will observe cancelRequested as soon as it resolves.
      this.phase = "cancelling";
      this.emit();
      return;
    }

    if (this.phase === "matching" && this.jobId) {
      this.clearScheduled();
      this.beginCancel(myRun, false);
    }
  }

  // Player closed or switched to another title during a match: cancel on server, never reopen old player, hold release gate.
  abandon(keepalive = true): Promise<void> {
    if (this.phase === "idle") return this.gate.wait();
    const myRun = this.runId;
    const wasAbandoned = this.abandoned;
    this.abandoned = true;
    this.cancelRequested = true;
    const gateP = this.openReleaseGate();

    if (wasAbandoned) return gateP;

    if (this.phase === "closing" || this.phase === "starting") {
      this.phase = "cancelling";
      this.emit();
      return gateP;
    }

    if (this.phase === "matching" && this.jobId) {
      this.clearScheduled();
      this.beginCancel(myRun, keepalive);
      return gateP;
    }

    if (this.phase === "cancelling") {
      // Already cancelling; if keepalive is needed (pagehide), fire a best-effort keepalive cancel too.
      if (keepalive && this.jobId) {
        void this.transport.cancel(this.jobId, true).catch(() => undefined);
      }
      return gateP;
    }

    if (this.phase === "settling_reopen") {
      // Keep waiting out reopenAfterMs before releasing the gate, but never reopen the old player.
      return gateP;
    }

    // phase === "reopening": release gate once done.
    return gateP;
  }

  private beginCancel(myRun: number, keepalive: boolean) {
    if (myRun !== this.runId || !this.jobId) return;
    this.phase = "cancelling";
    this.emit();
    void this.runCancelRequest(myRun, keepalive);
  }

  private async runCancelRequest(myRun: number, keepalive: boolean) {
    if (myRun !== this.runId || !this.jobId || this.phase !== "cancelling") return;
    if (this.now() - this.startedAt >= this.giveUpMs) {
      this.handleGiveUp(myRun);
      return;
    }
    this.cancelInFlight = true;
    const jid = this.jobId;
    let res: { status: number; data: unknown };
    try {
      res = await this.transport.cancel(jid, keepalive);
    } catch {
      res = { status: 0, data: null };
    }
    if (myRun !== this.runId) return;
    this.cancelInFlight = false;
    if (this.phase !== "cancelling") return;

    if (res.status === 404) {
      this.onJobMissing(myRun, true);
      return;
    }

    const view = parseSyncJobView(res.status, res.data);
    if (view) {
      this.serverState = view.state;
      if (view.canReopen) {
        const waitMs = Math.max(0, view.reopenAfterMs ?? 0);
        if (this.abandoned) {
          this.scheduleAbandonedRelease(myRun, waitMs);
        } else {
          this.enterSettlingReopen(myRun, waitMs, {
            kind: "cancelled",
            note: view.error || "Auto-match was cancelled.",
          });
        }
        return;
      }
      // Server says canReopen: false (still settling): wait reopenAfterMs (bounded) and poll status until canReopen: true.
      const waitMs = Math.max(SUBSYNC_SETTLE_POLL_MIN_MS, view.reopenAfterMs ?? this.pollMs);
      this.schedulePollOrGiveUp(myRun, waitMs, false);
      return;
    }

    // Cancel call failed (network/5xx): wait safely and retry cancel until canReopen or 75 s cap.
    this.schedulePollOrGiveUp(myRun, this.errorRetryMs, true);
  }

  private async runPoll(myRun: number) {
    if (myRun !== this.runId || !this.jobId) return;
    if (this.phase !== "matching" && this.phase !== "cancelling") return;
    if (this.now() - this.startedAt >= this.giveUpMs) {
      this.handleGiveUp(myRun);
      return;
    }
    this.inFlight = true;
    const jid = this.jobId;
    let res: { status: number; data: unknown };
    try {
      res = await this.transport.status(jid);
    } catch {
      res = { status: 0, data: null };
    }
    if (myRun !== this.runId) return;
    this.inFlight = false;
    if (this.phase !== "matching" && this.phase !== "cancelling") return;
    if (this.cancelInFlight) return;

    if (res.status === 404) {
      this.onJobMissing(myRun, this.cancelRequested);
      return;
    }

    const view = parseSyncJobView(res.status, res.data);
    if (!view) {
      // Status call failed: wait safely and ask again; after 75 s give up and reopen.
      this.schedulePollOrGiveUp(myRun, this.errorRetryMs, false);
      return;
    }

    this.serverState = view.state;
    if (view.progress != null) this.progress = view.progress;
    if (view.etaSec != null) this.etaSec = view.etaSec;

    if (view.state === "done" || view.state === "failed" || view.state === "cancelled") {
      this.handleTerminalView(myRun, view);
      return;
    }

    // Still in progress (queued | waiting | running | settling).
    if (this.cancelRequested && this.phase !== "cancelling") {
      this.beginCancel(myRun, this.abandoned);
      return;
    }
    this.emit();
    this.schedulePollOrGiveUp(myRun, this.pollMs, false);
  }

  private handleTerminalView(myRun: number, view: AutoMatchJobView) {
    if (myRun !== this.runId) return;
    if (!view.canReopen) {
      // Never reopen while canReopen is false: wait reopenAfterMs and poll status again.
      const waitMs = Math.max(SUBSYNC_SETTLE_POLL_MIN_MS, view.reopenAfterMs ?? this.pollMs);
      this.emit();
      this.schedulePollOrGiveUp(myRun, waitMs, false);
      return;
    }

    const waitMs = Math.max(0, view.reopenAfterMs ?? 0);
    if (this.abandoned) {
      this.scheduleAbandonedRelease(myRun, waitMs);
      return;
    }

    if (this.cancelRequested || view.state === "cancelled") {
      this.enterSettlingReopen(myRun, waitMs, {
        kind: "cancelled",
        note: view.error || "Auto-match was cancelled.",
      });
      return;
    }

    if (view.state === "done" && view.ok && view.result) {
      this.progress = 1;
      this.etaSec = 0;
      const note = formatAutoMatchResultNote(view.result);
      this.enterSettlingReopen(myRun, waitMs, {
        kind: "matched",
        offsetMs: view.result.offsetMs,
        note,
      });
      return;
    }

    this.enterSettlingReopen(myRun, waitMs, {
      kind: "unsure",
      note: view.error || "Couldn't match these subtitles confidently. Use subtitle timing instead.",
    });
  }

  private schedulePollOrGiveUp(myRun: number, delayMs: number, retryCancel: boolean) {
    if (myRun !== this.runId) return;
    const elapsed = this.now() - this.startedAt;
    const remaining = this.giveUpMs - elapsed;
    if (remaining <= 0) {
      this.handleGiveUp(myRun);
      return;
    }
    const wait = Math.min(delayMs, remaining);
    this.schedule(wait, () => {
      if (myRun !== this.runId) return;
      if (this.now() - this.startedAt >= this.giveUpMs) {
        this.handleGiveUp(myRun);
      } else if (retryCancel) {
        void this.runCancelRequest(myRun, this.abandoned);
      } else {
        void this.runPoll(myRun);
      }
    });
  }

  private onJobMissing(myRun: number, wasCancel: boolean) {
    if (myRun !== this.runId) return;
    if (this.abandoned) {
      this.scheduleAbandonedRelease(myRun, SUBSYNC_SAFE_FALLBACK_MS);
      return;
    }
    this.enterSettlingReopen(myRun, SUBSYNC_SAFE_FALLBACK_MS, {
      kind: wasCancel ? "cancelled" : "error",
      note: wasCancel ? "Auto-match was cancelled." : "Auto-match was lost. Resuming playback.",
    });
  }

  private handleGiveUp(myRun: number) {
    if (myRun !== this.runId) return;
    // Supersede any hung in-flight POST/poll/cancel so a late response cannot touch the reopened state.
    const nextRun = ++this.runId;
    this.inFlight = false;
    this.cancelInFlight = false;
    this.clearScheduled();
    if (this.abandoned) {
      this.finishAbandoned(nextRun);
      return;
    }
    this.enterSettlingReopen(nextRun, 0, {
      kind: "timeout",
      note: "Auto-match timed out. Resuming playback.",
    });
  }

  private scheduleAbandonedRelease(myRun: number, waitMs: number) {
    if (myRun !== this.runId) return;
    if (waitMs <= 0) {
      this.finishAbandoned(myRun);
      return;
    }
    this.phase = "settling_reopen";
    this.emit();
    this.schedule(waitMs, () => this.finishAbandoned(myRun));
  }

  private finishAbandoned(myRun: number) {
    if (myRun !== this.runId) return;
    this.clearScheduled();
    this.inFlight = false;
    this.phase = "idle";
    this.jobId = null;
    this.serverState = null;
    this.progress = 0;
    this.etaSec = null;
    this.pendingOutcome = null;
    this.emit();
    this.resolveReleaseGate();
  }

  private enterSettlingReopen(myRun: number, waitMs: number, outcome: AutoMatchOutcome) {
    if (myRun !== this.runId) return;
    this.clearScheduled();
    this.pendingOutcome = outcome;
    this.phase = "settling_reopen";
    this.emit();
    if (waitMs <= 0) {
      void this.finishReopen(myRun);
      return;
    }
    this.schedule(waitMs, () => void this.finishReopen(myRun));
  }

  private async finishReopen(myRun: number) {
    if (myRun !== this.runId) return;
    if (this.abandoned) {
      this.finishAbandoned(myRun);
      return;
    }
    const outcome = this.pendingOutcome ?? { kind: "error", note: "Resuming playback." };
    this.pendingOutcome = null;
    this.phase = "reopening";
    this.emit();
    this.resolveReleaseGate();

    if (outcome.kind === "matched" && outcome.offsetMs != null) {
      this.adapter.applyOffset(outcome.offsetMs);
    }
    if (outcome.note) {
      this.adapter.onNote(outcome.note);
    }
    try {
      await this.adapter.reopenStream(outcome);
    } catch {
      // Adapter handles any reopen UI error itself.
    }
    if (myRun !== this.runId) return;
    // Leaving while the film was reopening (abandon) tracked a new hold on the gate: let it go, or no later title can open.
    this.resolveReleaseGate();
    this.phase = "idle";
    this.jobId = null;
    this.serverState = null;
    this.progress = 0;
    this.etaSec = null;
    this.emit();
  }
}
