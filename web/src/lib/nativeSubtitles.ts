// Phone native IPTV subtitle bridge (pure TypeScript, zero React/DOM imports; tested in web/test/nativeSubtitles.test.ts).
// Keeps the ONE IptvSubSession on the web side (network, rules, saving, restoring, episode change) and talks to
// PlayerPlugin/PlayerActivity through openId-bound calls and events, degrading cleanly on older APKs without support.
import type { PlayTarget } from "./iptvPlay.ts";
import { extMenuLabel, extTrackLabel, IptvSubSession, iptvSubTarget, type IptvSubSnapshot, type IptvSubTransport } from "./iptvSubtitles.ts";
import { IptvSubSyncController, type IptvSubSyncTransport, type SubSyncReleaseGate } from "./iptvSubSync.ts";
import { defaultSearchLanguage, errorMessage, languageChoices, languageName, resultFlags, resultMeta, SubtitleError, toSearchLanguage, type RemoteSubtitle } from "./remoteSubtitles.ts";
import { parseVtt, type Cue } from "./vtt.ts";
import type { NativeAutoMatchState, NativeSubtitleActionEvent, NativeSubtitleCue, NativeSubtitleSearchState, NativeSubtitleState } from "./native.ts";

export const NATIVE_MAX_CUES = 10_000;
export const NATIVE_MAX_TEXT_CHARS = 1_000;
export const NATIVE_MAX_TOTAL_CHARS = 1_000_000;
export const NATIVE_MAX_SEARCH_RESULTS = 50;
export const NATIVE_MAX_SEARCH_LANGUAGES = 30;
export const NATIVE_SUB_TOO_LARGE_MESSAGE = "That subtitle file is too large for this player.";
const PUSH_RETRY_MS = 500;
const PUSH_RETRY_MAX = 10;

export type NativeCuesResult =
  | { ok: true; cues: NativeSubtitleCue[] }
  | { ok: false; reason: "too_many_cues" | "too_large"; message: string };

export interface NativeSubtitlePluginLike {
  setSubtitles?: (o: NativeSubtitleState) => Promise<{ shown: boolean }>;
  subtitleSearchResults?: (o: NativeSubtitleSearchState) => Promise<{ shown: boolean }>;
  setAutoMatch?: (o: NativeAutoMatchState) => Promise<{ shown: boolean }>;
  notice?: (o: { text: string; spoiler?: boolean }) => Promise<{ shown: boolean }>;
}

export interface NativeSubTimers {
  set: (fn: () => void, ms: number) => unknown;
  clear: (h: unknown) => void;
}

const defaultTimers: NativeSubTimers = {
  set: (fn, ms) => setTimeout(fn, ms),
  clear: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
};

/**
 * Converts web VTT cues (seconds) to integer-ms bridge cues.
 * Drops invalid/empty entries and shortens any single over-long cue to NATIVE_MAX_TEXT_CHARS,
 * but refuses the whole file (never silently cutting it short) when over NATIVE_MAX_CUES or NATIVE_MAX_TOTAL_CHARS.
 */
export function cuesToNative(cues: readonly Cue[]): NativeCuesResult {
  const out: NativeSubtitleCue[] = [];
  let totalChars = 0;
  for (let i = 0; i < cues.length; i++) {
    const c = cues[i];
    if (!Number.isFinite(c.start) || !Number.isFinite(c.end)) continue;
    const startMs = Math.max(0, Math.round(c.start * 1000));
    const endMs = Math.round(c.end * 1000);
    const raw = typeof c.text === "string" ? c.text.trim() : "";
    if (endMs <= startMs || !raw) continue;
    const text = raw.length > NATIVE_MAX_TEXT_CHARS ? raw.slice(0, NATIVE_MAX_TEXT_CHARS).trimEnd() : raw;
    if (!text) continue;
    if (out.length >= NATIVE_MAX_CUES) {
      return { ok: false, reason: "too_many_cues", message: NATIVE_SUB_TOO_LARGE_MESSAGE };
    }
    totalChars += text.length;
    if (totalChars > NATIVE_MAX_TOTAL_CHARS) {
      return { ok: false, reason: "too_large", message: NATIVE_SUB_TOO_LARGE_MESSAGE };
    }
    out.push({ startMs, endMs, text });
  }
  return { ok: true, cues: out };
}

/** Formats one search result's secondary line for the native "Find subtitles…" dialog. */
export function formatNativeSearchMeta(r: RemoteSubtitle): string {
  return [resultMeta(r), ...resultFlags(r)].filter(Boolean).join(" · ");
}

/**
 * Probes whether the installed phone APK implements PlayerPlugin.setSubtitles.
 * - New APK: resolves `{ shown: false }` for empty openId (no side effect on any open player).
 * - Old APK: method is missing or Capacitor rejects with UNIMPLEMENTED -> returns false cleanly.
 */
export async function probeNativeSubtitleSupport(plugin: NativeSubtitlePluginLike): Promise<boolean> {
  if (typeof plugin.setSubtitles !== "function") return false;
  try {
    await plugin.setSubtitles({ openId: "" });
    return true;
  } catch {
    return false;
  }
}

// Probes whether the installed phone APK implements PlayerPlugin.setAutoMatch (old APKs reject UNIMPLEMENTED).
export async function probeNativeAutoMatchSupport(plugin: NativeSubtitlePluginLike): Promise<boolean> {
  if (typeof plugin.setAutoMatch !== "function") return false;
  try {
    await plugin.setAutoMatch({ openId: "", phase: "idle" });
    return true;
  } catch {
    return false;
  }
}

export interface NativeOpenSubOptions {
  subtitlesSupported: boolean;
  autoMatchSupported: boolean;
  extSubRestoring: boolean;
  startOffsetMs: number;
}

export type NativeReopenLinkResult =
  | { url: string; mime?: string; direct?: boolean; startOffsetMs?: number }
  | { error: string };

export interface NativeSubBridgeOptions {
  target: PlayTarget | null | undefined;
  getSubtitleLangs: () => readonly string[] | null | undefined;
  initialUnavailable?: boolean;
  initialSyncUnavailable?: boolean;
  onUnavailable?: () => void;
  onSyncUnavailable?: () => void;
  onNote?: (msg: string) => void;
  syncTransport?: IptvSubSyncTransport;
  onSaveProgress?: (positionMs: number, durationMs: number) => void;
  onFetchReopenLink?: (positionMs: number) => Promise<NativeReopenLinkResult>;
  timers?: NativeSubTimers;
  now?: () => number;
  gate?: SubSyncReleaseGate;
}

/**
 * Bridges ONE {@link IptvSubSession} to the Android native player across one or more `open()` cycles of a title.
 * - All outbound calls (`setSubtitles`, `subtitleSearchResults`) and inbound `subtitleAction` events are bound to `openId`.
 * - Old APKs without `setSubtitles` stay untouched (`subtitlesSupported: false`, no VTT fetch, no crashes).
 * - Non-VOD targets (live, catch-up, recordings) never enable external subtitles.
 */
export class NativeIptvSubBridge {
  readonly session: IptvSubSession;
  readonly sync: IptvSubSyncController | null;
  private readonly plugin: NativeSubtitlePluginLike;
  private readonly getSubtitleLangs: () => readonly string[] | null | undefined;
  private readonly timers: NativeSubTimers;
  private readonly onSaveProgress?: (positionMs: number, durationMs: number) => void;
  private readonly onFetchReopenLink?: (positionMs: number) => Promise<NativeReopenLinkResult>;
  private target: PlayTarget | null;
  private nativeSupported: boolean | null = null;
  private autoMatchNativeSupported: boolean | null = null;
  private syncUnavailable: boolean;
  private openId: string | null = null;
  private direct = false;
  private autoMatchPositionMs = 0;
  private pushedSubId: string | null = null;
  private pushRetryHandle: unknown = null;
  private pushGen = 0;
  private searchCtl: AbortController | null = null;
  private searchSeq = 0;
  private lastSearchLang = "eng";
  private lastSearchLanguages: { code: string; label: string }[] = [];
  private lastSearchResults: RemoteSubtitle[] = [];

  constructor(plugin: NativeSubtitlePluginLike, transport: IptvSubTransport, opts: NativeSubBridgeOptions) {
    this.plugin = plugin;
    this.target = opts.target ?? null;
    this.getSubtitleLangs = opts.getSubtitleLangs;
    this.timers = opts.timers ?? defaultTimers;
    this.onSaveProgress = opts.onSaveProgress;
    this.onFetchReopenLink = opts.onFetchReopenLink;
    this.syncUnavailable = !!opts.initialSyncUnavailable;
    const sendNote = (msg: string) => {
      if (opts.onNote) opts.onNote(msg);
      else if (typeof this.plugin.notice === "function") {
        void this.plugin.notice({ text: msg }).catch(() => undefined);
      }
    };
    const checkedTransport: IptvSubTransport = {
      ...transport,
      fetchVtt: async (path, signal) => {
        const res = await transport.fetchVtt(path, signal);
        if (res.status === 200 && res.text != null) {
          const check = cuesToNative(parseVtt(res.text));
          if (!check.ok) {
            return { status: 413, text: null, code: check.reason, error: check.message };
          }
        }
        return res;
      },
    };
    this.session = new IptvSubSession(
      checkedTransport,
      {
        onChange: () => {
          if (this.openId) this.pushState(false);
        },
        onDisableEmbedded: () => {
          // Native enforces embedded disable on setSubtitles({ active: true }) and onTracksChanged.
        },
        onNote: sendNote,
        onUnavailable: opts.onUnavailable,
      },
      { initialUnavailable: opts.initialUnavailable, initialTarget: opts.target },
    );
    this.sync = opts.syncTransport
      ? new IptvSubSyncController(
          opts.syncTransport,
          {
            // Native synchronously releases ExoPlayer BEFORE emitting autoMatchStart; directStop runs next in controller.
            closeStream: () => undefined,
            reopenStream: async () => {
              const myOpen = this.openId;
              if (!myOpen || !this.autoMatchNativeSupported || typeof this.plugin.setAutoMatch !== "function") return;
              if (!this.onFetchReopenLink) {
                void this.plugin.setAutoMatch({ openId: myOpen, phase: "reopen" }).catch(() => undefined);
                return;
              }
              let link: NativeReopenLinkResult;
              try {
                link = await this.onFetchReopenLink(this.autoMatchPositionMs);
              } catch {
                link = { error: "Couldn't resume playback. Try again." };
              }
              if (this.openId !== myOpen) return;
              if ("error" in link) {
                void this.plugin.setAutoMatch({ openId: myOpen, phase: "close", error: link.error }).catch(() => undefined);
                return;
              }
              this.direct = !!link.direct;
              void this.plugin
                .setAutoMatch({
                  openId: myOpen,
                  phase: "reopen",
                  url: link.url,
                  mime: link.mime,
                  startOffsetMs: link.startOffsetMs ?? 0,
                })
                .catch(() => undefined);
            },
            applyOffset: (offsetMs) => {
              this.session.setMatchedOffset(offsetMs);
            },
            onChange: (snap) => {
              const myOpen = this.openId;
              if (!myOpen || !this.autoMatchNativeSupported || typeof this.plugin.setAutoMatch !== "function") return;
              if (snap.phase === "idle") return;
              void this.plugin
                .setAutoMatch({
                  openId: myOpen,
                  phase: snap.phase,
                  progress: snap.progress,
                  etaSec: snap.etaSec,
                  etaText: snap.etaText,
                  canCancel: snap.canCancel,
                  cancelling: snap.cancelling,
                })
                .catch(() => undefined);
            },
            onNote: sendNote,
            onUnavailable: () => {
              this.syncUnavailable = true;
              opts.onSyncUnavailable?.();
              if (this.openId) this.pushState(false);
            },
          },
          {
            initialUnavailable: this.syncUnavailable,
            timers: this.timers,
            now: opts.now,
            gate: opts.gate,
          },
        )
      : null;
  }

  /** Films and episodes only; never live channels, catch-up, or recordings. */
  isEligible(): boolean {
    return iptvSubTarget(this.target) != null;
  }

  /** Active openId for the current native player instance, or null when no player is open. */
  get activeOpenId(): string | null {
    return this.openId;
  }

  /** Switch to another film/episode (flushes any pending nudge under the previous title). */
  setTarget(next: PlayTarget | null | undefined) {
    const cur = iptvSubTarget(this.target);
    const nxt = iptvSubTarget(next);
    if (cur?.item === nxt?.item && cur?.series === nxt?.series) return;
    if (this.sync?.snapshot.active) void this.sync.abandon(false);
    this.cancelSearch();
    this.target = next ?? null;
    this.pushedSubId = null;
    this.session.setTarget(next);
  }

  /**
   * Prepares subtitle options for `NativePlayer.open()` and starts restoring any remembered `/play` subtitle.
   * Returns `{ subtitlesSupported: false, ... }` for live/catch-up/recordings or an old APK lacking support.
   */
  async prepareOpen(openId: string, playSubtitle: unknown, startOffsetMs = 0, direct = false): Promise<NativeOpenSubOptions> {
    this.clearPushRetry();
    this.cancelSearch();
    this.pushedSubId = null;
    this.direct = direct;
    if (!this.isEligible() || !openId) {
      this.openId = null;
      return { subtitlesSupported: false, autoMatchSupported: false, extSubRestoring: false, startOffsetMs: 0 };
    }
    if (this.nativeSupported === null) {
      this.nativeSupported = await probeNativeSubtitleSupport(this.plugin);
    }
    if (!this.nativeSupported) {
      this.openId = null;
      return { subtitlesSupported: false, autoMatchSupported: false, extSubRestoring: false, startOffsetMs: 0 };
    }
    if (this.autoMatchNativeSupported === null) {
      this.autoMatchNativeSupported = this.sync ? await probeNativeAutoMatchSupport(this.plugin) : false;
    }
    this.openId = openId;
    const restoreP = this.session.restoreFromPlay(playSubtitle);
    const waitRestore = this.session.holdsSubtitles && !this.session.snapshot.active;
    const extSubRestoring = this.session.holdsSubtitles;
    if (waitRestore) {
      void restoreP.finally(() => {
        // Only needed when restore failed (IptvSubSession clears restoring without calling onChange).
        if (this.openId === openId && !this.session.snapshot.active && !this.session.holdsSubtitles) {
          this.pushState(false);
        }
      });
    }
    const subtitlesSupported = !this.session.snapshot.unavailable;
    return {
      subtitlesSupported,
      autoMatchSupported: subtitlesSupported && this.autoMatchNativeSupported && !this.syncUnavailable,
      extSubRestoring,
      startOffsetMs: Math.max(0, Math.round(startOffsetMs)),
    };
  }

  /** Handles a `subtitleAction` event from PlayerActivity; ignores stale openIds and unknown actions. */
  handleAction(e: NativeSubtitleActionEvent | null | undefined) {
    if (!e || !this.openId || !this.nativeSupported || e.openId !== this.openId) return;
    switch (e.action) {
      case "ready":
        this.pushState(true);
        break;
      case "get":
        void this.session.quickGet(defaultSearchLanguage(this.getSubtitleLangs()));
        break;
      case "search":
        void this.runSearch(e.language);
        break;
      case "pick":
        void this.runPick(e.remoteId, e.language);
        break;
      case "cancelSearch":
        this.cancelSearch();
        break;
      case "off":
        this.session.pickOff();
        break;
      case "embedded":
        this.session.pickEmbedded();
        break;
      case "external":
        this.session.pickExternal();
        break;
      case "nudge":
        if (e.delta === -1 || e.delta === 1) this.session.nudge(e.delta);
        break;
      case "reset":
        this.session.resetDelay();
        break;
      case "flushTiming":
        this.session.flushNudge(false);
        break;
      case "autoMatchStart": {
        const snap = this.session.snapshot;
        const canStart =
          !!this.sync &&
          !!this.autoMatchNativeSupported &&
          !this.syncUnavailable &&
          snap.active &&
          !!snap.track &&
          iptvSubTarget(this.target) != null;
        if (!canStart) {
          // Declined before contacting server: only reopen immediately when no sync job is running.
          if (typeof this.plugin.setAutoMatch === "function") {
            if (!this.sync || this.sync.snapshot.phase === "idle") {
              void this.plugin.setAutoMatch({ openId: this.openId, phase: "reopen" }).catch(() => undefined);
            } else {
              const cur = this.sync.snapshot;
              void this.plugin
                .setAutoMatch({
                  openId: this.openId,
                  phase: cur.phase,
                  progress: cur.progress,
                  etaSec: cur.etaSec,
                  etaText: cur.etaText,
                  canCancel: cur.canCancel,
                  cancelling: cur.cancelling,
                })
                .catch(() => undefined);
            }
          }
          break;
        }
        if (this.sync!.snapshot.phase !== "idle") {
          const cur = this.sync!.snapshot;
          if (typeof this.plugin.setAutoMatch === "function") {
            void this.plugin
              .setAutoMatch({
                openId: this.openId,
                phase: cur.phase,
                progress: cur.progress,
                etaSec: cur.etaSec,
                etaText: cur.etaText,
                canCancel: cur.canCancel,
                cancelling: cur.cancelling,
              })
              .catch(() => undefined);
          }
          break;
        }
        const posMs = typeof e.positionMs === "number" && Number.isFinite(e.positionMs) ? Math.max(0, Math.round(e.positionMs)) : 0;
        const durMs = typeof e.durationMs === "number" && Number.isFinite(e.durationMs) ? Math.max(0, Math.round(e.durationMs)) : 0;
        this.autoMatchPositionMs = posMs;
        this.onSaveProgress?.(posMs, durMs);
        void this.sync!.start({
          target: this.target,
          subId: snap.track!.subId,
          positionMs: posMs,
          direct: this.direct,
        });
        break;
      }
      case "autoMatchTick":
        this.sync?.tick();
        break;
      case "autoMatchCancel":
        this.sync?.cancel();
        break;
      case "autoMatchAbort":
        if (this.sync?.snapshot.active) void this.sync.abandon(true);
        break;
      default:
        // Unknown action from a newer APK: ignore cleanly.
        break;
    }
  }

  /**
   * Call when `NativePlayer.open()` resolves.
   * - `willRetrySameTitle = true` (e.g. renewed link / 5xx retry): saves any pending timing shift now while keeping
   *   the loaded subtitle in memory for the reopened player.
   * - `willRetrySameTitle = false` (Back, ended, replaced, fatal error): flushes pending timing shift and tears down.
   */
  onOpenFinished(willRetrySameTitle: boolean) {
    this.clearPushRetry();
    this.cancelSearch();
    if (this.sync?.snapshot.active) void this.sync.abandon(true);
    this.openId = null;
    this.pushedSubId = null;
    if (willRetrySameTitle) {
      this.session.flushNudge(true);
    } else {
      this.session.leave(true);
    }
  }

  /** Flushes any pending debounced timing shift without tearing down an active PiP session (e.g. pagehide). */
  flushPending(keepalive = true) {
    this.session.flushNudge(keepalive);
  }

  /** Full teardown when leaving the screen without an active PiP player. */
  leave(keepalive = true) {
    this.clearPushRetry();
    this.cancelSearch();
    if (this.sync?.snapshot.active) void this.sync.abandon(keepalive);
    this.openId = null;
    this.pushedSubId = null;
    this.session.leave(keepalive);
  }

  private clearPushRetry() {
    if (this.pushRetryHandle !== null) {
      this.timers.clear(this.pushRetryHandle);
      this.pushRetryHandle = null;
    }
  }

  private buildStatePayload(openId: string, snap: IptvSubSnapshot, forceCues: boolean): NativeSubtitleState | null {
    const subId = snap.track?.subId ?? null;
    const restoring = this.session.holdsSubtitles && !snap.active;
    const includeCues = snap.track != null && (forceCues || this.pushedSubId !== snap.track.subId);
    let nativeCues: NativeSubtitleCue[] | undefined;
    if (includeCues) {
      const conv = cuesToNative(snap.track!.cues);
      if (!conv.ok) return null;
      nativeCues = conv.cues;
    }
    return {
      openId,
      subId,
      label: snap.track ? extMenuLabel(snap.track) : null,
      active: snap.active,
      restoring,
      shiftMs: Math.round(snap.delay * 1000),
      busy: snap.busy,
      unavailable: snap.unavailable,
      autoMatchUnavailable: this.syncUnavailable,
      ...(nativeCues !== undefined ? { cues: nativeCues } : {}),
    };
  }

  /** Pushes the current IptvSubSession snapshot to PlayerActivity; retries briefly if the activity isn't up yet. */
  pushState(forceCues = false, retriesLeft = PUSH_RETRY_MAX) {
    const myOpen = this.openId;
    if (!myOpen || !this.nativeSupported || typeof this.plugin.setSubtitles !== "function") return;
    this.clearPushRetry();
    const myGen = ++this.pushGen;
    const snap = this.session.snapshot;
    const payload = this.buildStatePayload(myOpen, snap, forceCues);
    if (!payload) return;
    void this.plugin.setSubtitles(payload).then(
      (res) => {
        if (this.openId !== myOpen || myGen !== this.pushGen) return;
        if (res?.shown) {
          this.pushedSubId = payload.subId ?? null;
        } else if (retriesLeft > 1) {
          this.pushRetryHandle = this.timers.set(() => {
            this.pushRetryHandle = null;
            if (this.openId === myOpen && myGen === this.pushGen) {
              this.pushState(forceCues, retriesLeft - 1);
            }
          }, PUSH_RETRY_MS);
        }
      },
      () => {
        // Old APK or unexpected bridge rejection: degrade cleanly without crashing playback.
        if (this.openId === myOpen && myGen === this.pushGen) {
          this.clearPushRetry();
        }
      },
    );
  }

  private cancelSearch() {
    this.searchCtl?.abort();
    this.searchCtl = null;
    this.searchSeq++;
  }

  private pushSearchState(payload: NativeSubtitleSearchState) {
    if (!this.openId || payload.openId !== this.openId || !this.nativeSupported) return;
    if (typeof this.plugin.subtitleSearchResults !== "function") return;
    void this.plugin.subtitleSearchResults(payload).catch(() => undefined);
  }

  private async runSearch(langIn?: string) {
    const myOpen = this.openId;
    if (!myOpen || !this.nativeSupported) return;
    this.cancelSearch();
    const ctl = new AbortController();
    this.searchCtl = ctl;
    const seq = ++this.searchSeq;
    const prefLangs = this.getSubtitleLangs();
    const lang = toSearchLanguage(langIn) ?? defaultSearchLanguage(prefLangs);
    const languages = languageChoices(prefLangs, lang)
      .slice(0, NATIVE_MAX_SEARCH_LANGUAGES)
      .map((code) => ({ code, label: languageName(code) }));
    this.lastSearchLang = lang;
    this.lastSearchLanguages = languages;
    this.lastSearchResults = [];

    this.pushSearchState({ openId: myOpen, seq, language: lang, languages, status: "searching" });
    try {
      const results = (await this.session.search(lang, ctl.signal)).slice(0, NATIVE_MAX_SEARCH_RESULTS);
      if (this.openId !== myOpen || seq !== this.searchSeq || ctl.signal.aborted) return;
      this.lastSearchResults = results;
      this.pushSearchState({
        openId: myOpen,
        seq,
        language: lang,
        languages,
        status: results.length > 0 ? "results" : "empty",
        results: results.map((r) => ({ id: r.id, name: r.name, meta: formatNativeSearchMeta(r) })),
      });
    } catch (e) {
      if (this.openId !== myOpen || seq !== this.searchSeq || ctl.signal.aborted) return;
      if (e instanceof SubtitleError && e.kind === "cancelled") return;
      const err = e instanceof SubtitleError ? e : new SubtitleError("server", 0, "Couldn't search for subtitles right now.");
      this.pushSearchState({
        openId: myOpen,
        seq,
        language: lang,
        languages,
        status: "error",
        error: errorMessage(err, "search"),
        unavailable: err.unavailable === true,
      });
    }
  }

  private async runPick(remoteId?: string, langIn?: string) {
    const myOpen = this.openId;
    if (!myOpen || !this.nativeSupported || !remoteId) return;
    this.cancelSearch();
    const ctl = new AbortController();
    this.searchCtl = ctl;
    const seq = ++this.searchSeq;
    const lang = toSearchLanguage(langIn) ?? this.lastSearchLang;
    const languages =
      this.lastSearchLanguages.length > 0
        ? this.lastSearchLanguages
        : languageChoices(this.getSubtitleLangs(), lang)
            .slice(0, NATIVE_MAX_SEARCH_LANGUAGES)
            .map((code) => ({ code, label: languageName(code) }));
    const picked: RemoteSubtitle =
      this.lastSearchResults.find((r) => r.id === remoteId) ?? {
        id: remoteId,
        name: "Subtitle",
        provider: "",
        format: "SRT",
        author: "",
        language: lang,
        rating: null,
        downloads: null,
        perfectMatch: false,
        hearingImpaired: false,
        forced: false,
        aiTranslated: false,
        machineTranslated: false,
      };

    const prevSubId = this.pushedSubId;
    this.pushSearchState({ openId: myOpen, seq, language: lang, languages, status: "downloading" });
    try {
      const res = await this.session.pickRemote(picked, lang, ctl.signal);
      if (this.openId !== myOpen || seq !== this.searchSeq || ctl.signal.aborted) return;
      const track = this.session.snapshot.track;
      if (res.turnedOn && track && track.cues.length > 0) {
        if (prevSubId === track.subId) {
          this.pushState(true);
        }
        if (typeof this.plugin.notice === "function") {
          void this.plugin.notice({ text: `Added "${extTrackLabel(track)}" and turned it on.` }).catch(() => undefined);
        }
      } else if (res.turnedOn && track && track.cues.length === 0) {
        this.pushSearchState({
          openId: myOpen,
          seq,
          language: lang,
          languages,
          status: "error",
          error: "That subtitle file had no lines. Pick another.",
        });
      }
    } catch (e) {
      if (this.openId !== myOpen || seq !== this.searchSeq || ctl.signal.aborted) return;
      if (e instanceof SubtitleError && e.kind === "cancelled") return;
      const err = e instanceof SubtitleError ? e : new SubtitleError("server", 0, "Couldn't load that subtitle.");
      this.pushSearchState({
        openId: myOpen,
        seq,
        language: lang,
        languages,
        status: "error",
        error: errorMessage(err, "download"),
        unavailable: err.unavailable === true,
      });
    }
  }
}
