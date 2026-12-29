// IPTV external subtitles (step 4 of design.md): pure route/body builders, response parsers, error classification,
// and per-player session controller for films and series episodes. Zero DOM/React imports; tested in web/test/iptvSubtitles.test.ts.
import type { PlayTarget } from "./iptvPlay.ts";
import { makePick, type SubtitlePick, type TrackChoice } from "./iptvTracks.ts";
import { languageName, SubtitleError, toSearchLanguage, type RemoteSubtitle, type SubtitleErrorKind } from "./remoteSubtitles.ts";
import { NUDGE_STEP } from "./subSync.ts";
import { parseVtt, type Cue } from "./vtt.ts";

export const NUDGE_DEBOUNCE_MS = 1500;
export const SUB_FILE_TIMEOUT_MS = 15_000;
export const OFFSET_MIN_SEC = -120;
export const OFFSET_MAX_SEC = 120;
export const OFFSET_MIN_MS = OFFSET_MIN_SEC * 1000;
export const OFFSET_MAX_MS = OFFSET_MAX_SEC * 1000;
export const SUB_TIMEOUT_MESSAGE = "Subtitles took too long to load. Try again.";

const SUB_ID_RE = /^[0-9a-f]{16}$/;
const FILE_PATH_RE = /^\/?(v1\/iptv\/subs\/file\/[0-9a-f]{16})$/;

export interface IptvSubTarget {
  item: string;
  series?: string;
}

/** IPTV subtitles are ONLY for films (`vod`) and series episodes (`episode`): never live channels, catch-up, or recordings. */
export function iptvSubTarget(t: PlayTarget | null | undefined): IptvSubTarget | null {
  if (!t || t.channel || t.recording || t.start != null) return null;
  if (t.vod) return { item: t.vod };
  if (t.episode) return { item: t.episode, ...(t.series ? { series: t.series } : {}) };
  return null;
}

/** GET v1/iptv/subs/search?item=<item>[&series=<series>]&lang=<lang3> */
export function iptvSubSearchPath(target: IptvSubTarget, language: string): string {
  const lang = toSearchLanguage(language) ?? "eng";
  const q = new URLSearchParams();
  q.set("item", target.item);
  if (target.series) q.set("series", target.series);
  q.set("lang", lang);
  return `v1/iptv/subs/search?${q}`;
}

/** POST v1/iptv/subs/get body: without `remoteId` for one-press Get subtitles; with `remoteId` when picking from the list. */
export function iptvSubGetBody(target: IptvSubTarget, language: string, remoteId?: string): Record<string, unknown> {
  const lang = toSearchLanguage(language) ?? "eng";
  return {
    item: target.item,
    ...(target.series ? { series: target.series } : {}),
    language: lang,
    ...(remoteId ? { remoteId } : {}),
  };
}

/** Safe relative companion path for fetching VTT cues (`v1/iptv/subs/file/<subId>?fmt=vtt`), or null if malformed/unsafe. */
export function iptvSubFilePath(urlOrSubId: string | null | undefined): string | null {
  if (typeof urlOrSubId !== "string") return null;
  const s = urlOrSubId.trim();
  if (SUB_ID_RE.test(s)) return `v1/iptv/subs/file/${s}?fmt=vtt`;
  const m = FILE_PATH_RE.exec(s);
  return m ? `${m[1]}?fmt=vtt` : null;
}

export function clampOffsetMs(ms: number): number {
  if (!Number.isFinite(ms)) return 0;
  return Math.min(OFFSET_MAX_MS, Math.max(OFFSET_MIN_MS, Math.round(ms)));
}

/** Clamp an IPTV subtitle delay (seconds) to the server's -120..+120 s range, rounded to 0.1 s. */
export function clampIptvDelay(sec: number): number {
  if (!Number.isFinite(sec)) return 0;
  return Math.min(OFFSET_MAX_SEC, Math.max(OFFSET_MIN_SEC, Math.round(sec * 10) / 10));
}

/** Step an IPTV subtitle delay earlier (-1) or later (+1) by 0.5 s within -120..+120 s. */
export function stepIptvDelay(cur: number, dir: 1 | -1): number {
  return clampIptvDelay(cur + dir * NUDGE_STEP);
}

/** POST v1/iptv/subs/state body for saving pick, Off (`subId: null`), or timing shift (`offsetMs` strict integer). */
export function iptvSubStateBody(
  target: IptvSubTarget,
  state: { subId: string | null; language?: string; label?: string; offsetMs: number },
): Record<string, unknown> {
  const base: Record<string, unknown> = {
    item: target.item,
    ...(target.series ? { series: target.series } : {}),
  };
  if (state.subId == null) {
    return { ...base, subId: null, offsetMs: 0 };
  }
  return {
    ...base,
    subId: state.subId,
    ...(state.language ? { language: state.language } : {}),
    ...(state.label ? { label: state.label.slice(0, 200) } : {}),
    offsetMs: clampOffsetMs(state.offsetMs),
  };
}

// ---------- response parsers ----------

export interface IptvPlaySubtitle {
  subId: string;
  label: string;
  language: string;
  offsetMs: number;
  url: string;
}

export interface IptvSubGetResult {
  subId: string;
  language: string;
  label: string;
  url: string;
}

const rec = (v: unknown): Record<string, unknown> => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {});
const str = (v: unknown): string => (typeof v === "string" ? v.trim() : "");
const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);

/** Parse the optional `subtitle` field of GET /v1/iptv/play. */
export function parsePlaySubtitle(raw: unknown): IptvPlaySubtitle | null {
  const o = rec(raw);
  const subId = str(o.subId);
  if (!SUB_ID_RE.test(subId)) return null;
  const rawUrl = str(o.url) || `v1/iptv/subs/file/${subId}`;
  if (!iptvSubFilePath(rawUrl)) return null;
  const off = num(o.offsetMs) ?? 0;
  return {
    subId,
    label: str(o.label) || "Subtitles",
    language: str(o.language),
    offsetMs: clampOffsetMs(off),
    url: rawUrl,
  };
}

/** Parse GET /v1/iptv/subs/search response into SubtitleSearchDialog's RemoteSubtitle[] (preserving server ranking). */
export function parseIptvSearchResults(raw: unknown): RemoteSubtitle[] {
  const o = rec(raw);
  const language = str(o.language) || "eng";
  if (!Array.isArray(o.results)) return [];
  const results: RemoteSubtitle[] = [];
  for (const x of o.results) {
    const r = rec(x);
    const id = str(r.id);
    if (!id) continue;
    results.push({
      id,
      name: str(r.name) || str(r.provider) || "Subtitle",
      provider: str(r.provider),
      format: str(r.format).toUpperCase(),
      author: "",
      language,
      rating: num(r.rating),
      downloads: num(r.downloads),
      perfectMatch: false,
      hearingImpaired: r.hearingImpaired === true,
      forced: r.forced === true,
      aiTranslated: false,
      machineTranslated: false,
    });
  }
  return results;
}

/** Parse POST /v1/iptv/subs/get response. */
export function parseIptvGetResult(raw: unknown): IptvSubGetResult | null {
  const o = rec(raw);
  const subId = str(o.subId);
  if (!SUB_ID_RE.test(subId)) return null;
  const rawUrl = str(o.url) || `v1/iptv/subs/file/${subId}`;
  if (!iptvSubFilePath(rawUrl)) return null;
  return {
    subId,
    language: str(o.language) || "eng",
    label: str(o.label) || "Subtitles",
    url: rawUrl,
  };
}

// ---------- error classification ----------

export interface IptvSubErrorInfo {
  /** True when the server lacks the routes (404 without code:"not_found") or answers code:"unconfigured". */
  unavailable: boolean;
  message: string;
  kind: SubtitleErrorKind;
}

/**
 * Classify a non-200 answer from /v1/iptv/subs/*.
 * - Missing route (404 without subtitle code "not_found", or 501) or code "unconfigured": mark unavailable + plain sentence.
 * - Every other error: surface the server's own sentence (fallback to a plain sentence when missing).
 */
export function classifyIptvSubError(status: number, data: unknown): IptvSubErrorInfo {
  const o = rec(data);
  const code = str(o.code);
  const err = str(o.error);
  if (code === "unconfigured") {
    return { unavailable: true, message: err || "Subtitles for IPTV aren't set up yet.", kind: "server" };
  }
  if ((status === 404 && code !== "not_found") || status === 501) {
    return { unavailable: true, message: "Subtitles for IPTV aren't available on this server yet.", kind: "notfound" };
  }
  if (code === "timeout") {
    return { unavailable: false, message: (status > 0 && err) || SUB_TIMEOUT_MESSAGE, kind: "timeout" };
  }
  if (status === 0) {
    return { unavailable: false, message: "Couldn't reach the server for subtitles. Check your connection and try again.", kind: "offline" };
  }
  const kind: SubtitleErrorKind = status === 401 || status === 403 ? "forbidden" : status === 404 ? "notfound" : "server";
  const fallback = status === 404 ? "No subtitles found for this title." : "Couldn't load subtitles right now.";
  return { unavailable: false, message: err || fallback, kind };
}

/** The menu's words for a subtitle that was found for this title: "English · Found". Its release name is the line under it, never the label. */
export const extMenuLabel = (track: { language: string }): string => `${track.language ? languageName(track.language) : "Subtitles"} · Found`;

export function extTrackLabel(track: { label: string; language: string }): string {
  return track.label || (track.language ? languageName(track.language) : "Subtitles");
}

// ---------- player session controller ----------

export interface ActiveExtSub {
  subId: string;
  label: string;
  language: string;
  cues: Cue[];
}

export interface IptvSubSnapshot {
  track: ActiveExtSub | null;
  active: boolean;
  delay: number;
  busy: boolean;
  unavailable: boolean;
}

export interface IptvSubTransport {
  search: (path: string, signal?: AbortSignal) => Promise<{ status: number; data: unknown }>;
  get: (body: Record<string, unknown>, signal?: AbortSignal) => Promise<{ status: number; data: unknown }>;
  fetchVtt: (path: string, signal?: AbortSignal) => Promise<{ status: number; text: string | null; code?: string; error?: string }>;
  saveState: (body: Record<string, unknown>, keepalive?: boolean) => Promise<{ status: number; data: unknown }>;
}

/**
 * Single-subtitle rule (the one place governing embedded vs external exclusivity):
 * At most one subtitle may be showing at any time, regardless of arrival order or late/changing track lists.
 * - While an external subtitle is active, any showing embedded track must be disabled (`-1`).
 * - While an external subtitle is active or restoring, automatic track prefs must not enable an embedded track (`null`).
 * - Otherwise, allow `autoPick` if provided, or leave embedded tracks untouched (`null`).
 */
export function resolveEmbeddedSubtitle(state: {
  externalActive: boolean;
  holdsSubtitles: boolean;
  embeddedShowing: boolean;
  autoPick?: number | null;
}): number | null {
  if (state.externalActive) return state.embeddedShowing ? -1 : null;
  if (state.holdsSubtitles) return null;
  return state.autoPick ?? null;
}

/** Apply a TrackMenu subtitle selection (null = Off, "ext:…" = external, numeric index = embedded), keeping at most one active. */
export function applyIptvSubtitlePick(
  value: string | null,
  choices: readonly TrackChoice[],
  session: Pick<IptvSubSession, "pickOff" | "pickExternal" | "pickEmbedded">,
  selectEmbedded: (index: number) => void,
): SubtitlePick {
  if (value == null) {
    selectEmbedded(-1);
    session.pickOff();
    return { off: true };
  }
  if (value.startsWith("ext:")) {
    session.pickExternal();
    return { off: true };
  }
  const idx = Number(value);
  session.pickEmbedded();
  selectEmbedded(idx);
  return makePick(choices, idx);
}

export type OverlayKeyOutcome = "auto-match-cancel" | "auto-match-exit" | "auto-match-swallow" | "dialog" | "close-delay" | "close-tracks" | "close-others" | "pass";

// Key priority for IPTV player overlays: an active auto-match panel or open Find subtitles dialog owns keys; when Cancel
// is no longer available (cancelling / settling_reopen / reopening), Escape/Backspace lets the viewer leave immediately.
export function iptvOverlayKey(
  key: string,
  open: { autoMatch?: boolean; autoMatchCanCancel?: boolean; findSubs: boolean; delay: boolean; tracks: boolean; others: boolean; panel: boolean },
): OverlayKeyOutcome {
  if (open.autoMatch) {
    if (key === "Escape" || key === "Backspace") {
      return open.autoMatchCanCancel === false ? "auto-match-exit" : "auto-match-cancel";
    }
    return "auto-match-swallow";
  }
  if (open.findSubs) return "dialog";
  if (key === "Escape" || key === "Backspace") {
    if (open.delay) return "close-delay";
    if (open.tracks) return "close-tracks";
    if (open.others && !open.panel) return "close-others";
  }
  return "pass";
}

/** Player pagehide / unmount cleanup: report progress before teardown resets the clock, flush pending subtitle timing with keepalive, then tear down. */
export function flushIptvPlayerLeave(
  session: Pick<IptvSubSession, "flushNudge">,
  callbacks: { report: (leaving: boolean) => void; finishBuffer: () => void; teardown: () => void },
  leaving: boolean,
) {
  callbacks.report(leaving);
  session.flushNudge(true);
  callbacks.finishBuffer();
  callbacks.teardown();
}

export interface IptvSubHooks {
  onChange: (snap: IptvSubSnapshot) => void;
  onDisableEmbedded: () => void;
  onNote: (msg: string) => void;
  onUnavailable?: () => void;
}

interface PendingNudge {
  target: IptvSubTarget;
  subId: string;
  language: string;
  label: string;
  offsetMs: number;
}

/**
 * Pure controller for IPTV external subtitles during playback:
 * - restores from /v1/iptv/play's `subtitle` once per title (surviving remux seeks / recovery reconnects),
 * - guards all async replies against episode changes (`gen` + item match),
 * - enforces one subtitle at a time (embedded vs external vs Off),
 * - saves choices and Off immediately, and debounces timing nudges (1.5 s after last press, flushed once on leave).
 */
export class IptvSubSession {
  private readonly transport: IptvSubTransport;
  private readonly hooks: IptvSubHooks;
  private target: IptvSubTarget | null = null;
  private track: ActiveExtSub | null = null;
  private active = false;
  private delay = 0;
  private busy = false;
  private unavailable: boolean;
  private restored = false;
  private restoring = false;
  private gen = 0;
  private ctl: AbortController | null = null;
  private nudgeTimer: ReturnType<typeof setTimeout> | null = null;
  private pendingNudge: PendingNudge | null = null;

  constructor(
    transport: IptvSubTransport,
    hooks: IptvSubHooks,
    opts: { initialUnavailable?: boolean; initialTarget?: PlayTarget | null } = {},
  ) {
    this.transport = transport;
    this.hooks = hooks;
    this.unavailable = !!opts.initialUnavailable;
    if (opts.initialTarget !== undefined) this.target = iptvSubTarget(opts.initialTarget);
  }

  get snapshot(): IptvSubSnapshot {
    return {
      track: this.track,
      active: this.active,
      delay: this.delay,
      busy: this.busy,
      unavailable: this.unavailable,
    };
  }

  /** True when an external subtitle is active or currently being restored from /play (so autoTracks won't enable an embedded one over it). */
  get holdsSubtitles(): boolean {
    return this.active || this.restoring;
  }

  private emit() {
    this.hooks.onChange(this.snapshot);
  }

  private abortInFlight() {
    this.ctl?.abort();
    this.ctl = null;
  }

  private clearNudgeTimer() {
    if (this.nudgeTimer != null) {
      clearTimeout(this.nudgeTimer);
      this.nudgeTimer = null;
    }
    this.pendingNudge = null;
  }

  private markUnavailable() {
    if (!this.unavailable) {
      this.unavailable = true;
      this.hooks.onUnavailable?.();
    }
  }

  /** Switch to a new target (or null). Same film/episode is a no-op so remux seeks / reconnects keep in-session state. */
  setTarget(t: PlayTarget | null | undefined) {
    const next = iptvSubTarget(t);
    if (next?.item === this.target?.item && next?.series === this.target?.series) return;
    // Flush any pending nudge under the OLD episode before switching.
    this.flushNudge(false);
    this.abortInFlight();
    this.gen++;
    this.target = next;
    this.track = null;
    this.active = false;
    this.delay = 0;
    this.busy = false;
    this.restored = false;
    this.restoring = false;
    this.emit();
  }

  /** Restore the remembered subtitle from /v1/iptv/play once per title (never overwrites user picks or remux seeks). */
  async restoreFromPlay(subtitle: unknown): Promise<void> {
    if (!this.target || this.restored) return;
    this.restored = true;
    const sub = parsePlaySubtitle(subtitle);
    if (!sub) return;
    const filePath = iptvSubFilePath(sub.url);
    if (!filePath) return;
    const myGen = ++this.gen;
    const myItem = this.target.item;
    this.abortInFlight();
    const ctl = new AbortController();
    this.ctl = ctl;
    this.restoring = true;
    try {
      const vtt = await this.transport.fetchVtt(filePath, ctl.signal);
      if (myGen !== this.gen || this.target?.item !== myItem || ctl.signal.aborted) return;
      this.restoring = false;
      if (vtt.status !== 200 || vtt.text == null) {
        if (vtt.error) this.hooks.onNote(vtt.error);
        return;
      }
      const cues = parseVtt(vtt.text);
      this.track = { subId: sub.subId, label: sub.label, language: sub.language, cues };
      this.active = true;
      this.delay = clampIptvDelay(sub.offsetMs / 1000);
      this.hooks.onDisableEmbedded();
      this.emit();
    } catch {
      if (myGen === this.gen) this.restoring = false;
    }
  }

  /** One-press "Get subtitles": POST /v1/iptv/subs/get (no remoteId), load VTT, switch embedded off, save state. */
  async quickGet(language: string): Promise<void> {
    if (!this.target || this.busy) return;
    if (this.unavailable) {
      this.hooks.onNote("Subtitles for IPTV aren't available on this server yet.");
      return;
    }
    this.clearNudgeTimer();
    this.abortInFlight();
    const ctl = new AbortController();
    this.ctl = ctl;
    const myGen = ++this.gen;
    const myTarget = this.target;
    this.restored = true;
    this.restoring = false;
    this.busy = true;
    this.emit();
    this.hooks.onNote("Searching for subtitles…");
    try {
      const res = await this.transport.get(iptvSubGetBody(myTarget, language), ctl.signal);
      if (myGen !== this.gen || this.target?.item !== myTarget.item || ctl.signal.aborted) return;
      if (res.status !== 200) {
        this.busy = false;
        const err = classifyIptvSubError(res.status, res.data);
        if (err.unavailable) this.markUnavailable();
        this.emit();
        this.hooks.onNote(err.message);
        return;
      }
      const got = parseIptvGetResult(res.data);
      const filePath = got ? iptvSubFilePath(got.url) : null;
      if (!got || !filePath) {
        this.busy = false;
        this.emit();
        this.hooks.onNote("Couldn't load subtitles right now.");
        return;
      }
      const vtt = await this.transport.fetchVtt(filePath, ctl.signal);
      if (myGen !== this.gen || this.target?.item !== myTarget.item || ctl.signal.aborted) return;
      if (vtt.status !== 200 || vtt.text == null) {
        this.busy = false;
        this.emit();
        this.hooks.onNote(vtt.error || (vtt.code === "timeout" ? SUB_TIMEOUT_MESSAGE : "Couldn't load subtitle text."));
        return;
      }
      const cues = parseVtt(vtt.text);
      this.busy = false;
      this.track = { subId: got.subId, label: got.label, language: got.language, cues };
      this.active = true;
      this.delay = 0;
      this.hooks.onDisableEmbedded();
      this.emit();
      void this.transport.saveState(iptvSubStateBody(myTarget, { subId: got.subId, language: got.language, label: got.label, offsetMs: 0 }));
      this.hooks.onNote(`Added "${extTrackLabel(got)}" and turned it on.`);
    } catch {
      if (myGen !== this.gen || this.target?.item !== myTarget.item) return;
      this.busy = false;
      this.emit();
      this.hooks.onNote("Couldn't reach the server for subtitles. Check your connection and try again.");
    }
  }

  /** "Find subtitles…" dialog search: GET /v1/iptv/subs/search. */
  async search(language: string, signal?: AbortSignal): Promise<RemoteSubtitle[]> {
    const myTarget = this.target;
    if (!myTarget) throw new SubtitleError("notfound", 404, "Subtitles are only available for films and episodes.");
    const res = await this.transport.search(iptvSubSearchPath(myTarget, language), signal);
    if (signal?.aborted) throw new SubtitleError("cancelled");
    if (res.status !== 200) {
      const err = classifyIptvSubError(res.status, res.data);
      if (err.unavailable) {
        this.markUnavailable();
        this.emit();
      }
      throw new SubtitleError(err.kind, res.status, err.message, err.unavailable);
    }
    return parseIptvSearchResults(res.data);
  }

  /** "Find subtitles…" dialog pick: POST /v1/iptv/subs/get with remoteId, fetch VTT, turn on, save state. */
  async pickRemote(picked: RemoteSubtitle, language: string, signal?: AbortSignal): Promise<{ listed: boolean | null; turnedOn: boolean }> {
    const myTarget = this.target;
    if (!myTarget) throw new SubtitleError("notfound", 404, "Subtitles are only available for films and episodes.");
    this.clearNudgeTimer();
    this.abortInFlight();
    const myGen = ++this.gen;
    this.restored = true;
    this.restoring = false;
    const res = await this.transport.get(iptvSubGetBody(myTarget, language, picked.id), signal);
    if (signal?.aborted) throw new SubtitleError("cancelled");
    if (myGen !== this.gen || this.target?.item !== myTarget.item) return { listed: false, turnedOn: false };
    if (res.status !== 200) {
      const err = classifyIptvSubError(res.status, res.data);
      if (err.unavailable) {
        this.markUnavailable();
        this.emit();
      }
      throw new SubtitleError(err.kind, res.status, err.message, err.unavailable);
    }
    const got = parseIptvGetResult(res.data);
    const filePath = got ? iptvSubFilePath(got.url) : null;
    if (!got || !filePath) throw new SubtitleError("server", 502, "Couldn't load subtitles right now.");
    const vtt = await this.transport.fetchVtt(filePath, signal);
    if (signal?.aborted) throw new SubtitleError("cancelled");
    if (myGen !== this.gen || this.target?.item !== myTarget.item) return { listed: false, turnedOn: false };
    if (vtt.status !== 200 || vtt.text == null) {
      if (vtt.error) throw new SubtitleError("server", vtt.status, vtt.error);
      if (vtt.code === "timeout") throw new SubtitleError("timeout", 0, SUB_TIMEOUT_MESSAGE);
      throw new SubtitleError("server", vtt.status, "Couldn't load subtitle text.");
    }
    const cues = parseVtt(vtt.text);
    this.track = { subId: got.subId, label: got.label, language: got.language, cues };
    this.active = true;
    this.delay = 0;
    this.hooks.onDisableEmbedded();
    this.emit();
    void this.transport.saveState(iptvSubStateBody(myTarget, { subId: got.subId, language: got.language, label: got.label, offsetMs: 0 }));
    return { listed: true, turnedOn: true };
  }

  /** User picked "Off": turn external off, cancel in-flight restores/fetches, remember Off on the server. */
  pickOff() {
    this.clearNudgeTimer();
    this.abortInFlight();
    this.gen++;
    this.restored = true;
    this.restoring = false;
    this.active = false;
    this.busy = false;
    this.emit();
    if (this.target && !this.unavailable) {
      void this.transport.saveState(iptvSubStateBody(this.target, { subId: null, offsetMs: 0 }));
    }
  }

  /** User picked an embedded stream subtitle: switch external off and clear remembered external sub on server. */
  pickEmbedded() {
    const hadExt = this.active || this.track != null || this.restoring;
    this.clearNudgeTimer();
    this.abortInFlight();
    this.gen++;
    this.restored = true;
    this.restoring = false;
    this.active = false;
    this.busy = false;
    this.emit();
    if (this.target && !this.unavailable && hadExt) {
      void this.transport.saveState(iptvSubStateBody(this.target, { subId: null, offsetMs: 0 }));
    }
  }

  /** User re-selected the loaded external subtitle in the track menu: switch embedded off and save state. */
  pickExternal() {
    if (!this.target || !this.track) return;
    this.clearNudgeTimer();
    this.abortInFlight();
    this.gen++;
    this.restored = true;
    this.restoring = false;
    this.active = true;
    this.hooks.onDisableEmbedded();
    this.emit();
    if (!this.unavailable) {
      void this.transport.saveState(
        iptvSubStateBody(this.target, {
          subId: this.track.subId,
          language: this.track.language,
          label: this.track.label,
          offsetMs: Math.round(this.delay * 1000),
        }),
      );
    }
  }

  private applyDelay(next: number) {
    if (!this.target || !this.track || !this.active) return;
    const clamped = clampIptvDelay(next);
    if (clamped === this.delay && !this.pendingNudge) return;
    this.delay = clamped;
    this.emit();
    if (this.unavailable) return;
    if (this.nudgeTimer != null) clearTimeout(this.nudgeTimer);
    this.pendingNudge = {
      target: this.target,
      subId: this.track.subId,
      language: this.track.language,
      label: this.track.label,
      offsetMs: clampOffsetMs(clamped * 1000),
    };
    this.nudgeTimer = setTimeout(() => this.flushNudge(false), NUDGE_DEBOUNCE_MS);
  }

  /** Step timing earlier (-1) or later (+1) by 0.5 s; saved 1.5 s after the last press (or on leaving). */
  nudge(dir: 1 | -1) {
    this.applyDelay(stepIptvDelay(this.delay, dir));
  }

  /** Reset timing shift back to 0.0 s (uses the same debounced/on-leave save). */
  resetDelay() {
    this.applyDelay(0);
  }

  // Apply an auto-matched timing offset (ms) and save it immediately like a hand-made timing adjustment.
  setMatchedOffset(offsetMs: number) {
    if (!this.target || !this.track || !this.active) return;
    const clampedMs = clampOffsetMs(offsetMs);
    this.clearNudgeTimer();
    this.delay = clampedMs / 1000;
    this.emit();
    if (this.unavailable) return;
    void this.transport.saveState(
      iptvSubStateBody(this.target, {
        subId: this.track.subId,
        language: this.track.language,
        label: this.track.label,
        offsetMs: clampedMs,
      }),
    );
  }

  /** Flush any pending debounced nudge immediately (at most once). */
  flushNudge(keepalive = false) {
    const p = this.pendingNudge;
    this.clearNudgeTimer();
    if (!p || this.unavailable) return;
    void this.transport.saveState(
      iptvSubStateBody(p.target, {
        subId: p.subId,
        language: p.language,
        label: p.label,
        offsetMs: p.offsetMs,
      }),
      keepalive,
    );
  }

  /** Leaving the player (Back, pagehide, or unmount): flush pending nudge once and abort in-flight work. */
  leave(keepalive = true) {
    this.flushNudge(keepalive);
    this.abortInFlight();
    this.gen++;
  }
}
