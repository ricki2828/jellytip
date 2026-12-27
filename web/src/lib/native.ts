// Runtime differences between the website (same origin as Jellyfin) and the Android app (bundled in a Capacitor
// WebView at https://localhost, talking to the seedbox across origins).
import { Capacitor, CapacitorHttp, registerPlugin } from "@capacitor/core";
import type { JellytipSpeechPlugin } from "./speechEngine";

export const isNative = Capacitor.isNativePlatform();

/** "" on the website (same origin); the seedbox origin in the app (VITE_SERVER_ORIGIN, see .env.android). */
export const SERVER_ORIGIN: string = isNative ? (import.meta.env.VITE_SERVER_ORIGIN ?? "") : "";

/**
 * GET JSON through native HTTP (no CORS): the companion API sends no CORS headers, so the WebView can't call it
 * directly. Jellyfin itself allows any origin and keeps using fetch.
 */
export async function nativeGetJson<T>(url: string, headers: Record<string, string>, timeoutMs: number): Promise<{ status: number; data: T | null }> {
  const res = await CapacitorHttp.get({ url, headers, connectTimeout: timeoutMs, readTimeout: timeoutMs, responseType: "json" });
  let data = res.data as T | string | null;
  if (typeof data === "string") {
    try {
      data = JSON.parse(data) as T;
    } catch {
      data = null;
    }
  }
  return { status: res.status, data: data as T | null };
}

export async function nativePostJson<T>(url: string, headers: Record<string, string>, body: unknown, timeoutMs = 15_000): Promise<{ status: number; data: T | null }> {
  const res = await CapacitorHttp.post({
    url,
    headers: { ...headers, "Content-Type": "application/json" },
    data: body,
    connectTimeout: timeoutMs,
    readTimeout: timeoutMs,
    responseType: "json",
  });
  let data = res.data as T | string | null;
  if (typeof data === "string") {
    try {
      data = JSON.parse(data) as T;
    } catch {
      data = null;
    }
  }
  return { status: res.status, data: data as T | null };
}

/** WebView URL for a local file (served by Capacitor's local server, with range support for <video>). */
export const localFileUrl = (path: string) => Capacitor.convertFileSrc(`file://${path}`);

export interface NativeDownloadStatus {
  downloadId: number;
  status: "pending" | "running" | "paused" | "done" | "failed";
  bytesDone: number;
  bytesTotal: number;
  reason: number;
}

/** android/app/src/main/java/com/jellytip/phone/DownloadsPlugin.java */
export interface JellytipDownloadsPlugin {
  query(o: { ids: number[] }): Promise<{ items: NativeDownloadStatus[] }>;
  remove(o: { ids: number[]; paths: string[] }): Promise<void>;
  storage(): Promise<{ usedBytes: number; freeBytes: number; dir: string }>;
  exists(o: { path: string }): Promise<{ exists: boolean; bytes: number }>;
  /** "Downloads at once": replace the waiting files (in order) and the limit; native starts what fits now. */
  setQueue(o: {
    limit: number;
    items: { key: string; url: string; headers: Record<string, string>; fileName: string; title: string; wifiOnly: boolean }[];
  }): Promise<{ started: Record<string, { downloadId?: number; path?: string; error?: string }>; active: number }>;
  takeStarted(): Promise<{ started: Record<string, { downloadId?: number; path?: string; error?: string }> }>;
  ackStarted(o: { keys: string[] }): Promise<void>;
  /** Landscape + hidden system bars for the player (the WebView can't go fullscreen by itself in Capacitor). */
  setPlayerMode(o: { fullscreen: boolean; rotate?: boolean; reset?: boolean }): Promise<void>;
}

export const NativeDownloads = registerPlugin<JellytipDownloadsPlugin>("JellytipDownloads");

/** What the native IPTV player reports when it closes (android/app/src/main/java/com/jellytip/phone/PlayerPlugin.java). */
export interface NativePlayerResult {
  /** "replaced": another open() took over this player (ignore it: the new session carries on). */
  reason: "back" | "ended" | "error" | "replaced";
  /** The channel playing when it closed (after a failover it differs from the one opened). */
  channelId?: string;
  positionMs: number;
  durationMs: number;
  error?: string;
  /** Media3 error code name, e.g. ERROR_CODE_IO_BAD_HTTP_STATUS. */
  errorCode?: string;
  /** HTTP status of a refused stream link (0 = none). */
  httpStatus?: number;
  /** The companion's X-Iptv-Error on that refusal. */
  iptvError?: string;
}

export interface JellytipPlayerPlugin {
  /** Full-screen ExoPlayer for an IPTV link; resolves when it closes. */
  open(o: {
    /** This open's id: chapters() for another open are refused ({shown: false}). */
    openId?: string;
    url: string;
    title: string;
    mime?: string;
    live: boolean;
    growing?: boolean;
    /** A catch-up of the programme on now (From kick-off): watched for stalls although not live. */
    catchUp?: boolean;
    resumeMs?: number;
    note?: string;
    /** Live (plan "8h Block 3"): the channel playing, for failover and From kick-off. */
    channelId?: string;
    /** The event's other channels, best first; links are asked for with "needUrl" when needed. */
    alternates?: { id: string; name: string }[];
    /** The programme on now (epoch s): enables the "From kick-off" button. */
    programmeStart?: number;
    programmeStop?: number;
    /** Pre-game (plan live-sport "Pinned 31-Oct (native phone player)"): "pre" shows the pre-game card until startsAt. */
    phase?: "pre" | "live" | "post" | null;
    /** The event's real start, ISO UTC (e.g. "2026-10-31T18:00:00Z"). */
    startsAt?: string | null;
    /** Channels offered by the card's "Other channels" (falls back to `alternates`). */
    altChannels?: { id: string; name: string }[];
    /** Match info / in-event panel (plan live-sport "In-event panel"): the fixture id (matchInfo.id). Shows ⓘ (and Live when live). */
    matchId?: string;
    /** Companion API base (COMPANION_BASE) and the Jellyfin token: the native Live drawer polls /v1/sport/match/{id}/live itself. */
    apiBase?: string;
    token?: string;
    /** Portrait panel for anything without a matchId: the programme's description and what's on next (start = epoch s). */
    description?: string;
    upNext?: { title: string; start?: number }[];
    /** The user's sport.fantasyAlerts / sport.flipAlerts (default on): toasts on screen, notifications in the mini player. */
    fantasyAlerts?: boolean;
    flipAlerts?: boolean;
    /** sport.panelStyle (plan "In-match visual direction"): the landscape live drawer docked to the edge (default) or floating. */
    panelStyle?: "docked" | "floating";
    /** Spoiler delay (s): every live answer (strip, drawer, moments, flip and fantasy alerts) is held this long. */
    delaySec?: number;
    /** Language rules (lib/iptvTracks.ts): preferred audio languages, subtitle languages, subtitles always on. */
    audioLangs?: string[];
    subtitleLangs?: string[];
    alwaysSubs?: boolean;
    /** IPTV external subtitles (films & episodes only): true when the web session and native app both support them. */
    subtitlesSupported?: boolean;
    /** IPTV subtitle auto-match (films & episodes only): true when both web and native APK support it. */
    autoMatchSupported?: boolean;
    /** True when /play returned a remembered external subtitle currently loading, so native holds embedded subs off. */
    extSubRestoring?: boolean;
    /** Start offset (ms) of a repackaged/remuxed stream so external cues align with the title clock. */
    startOffsetMs?: number;
  }): Promise<NativePlayerResult>;
  /** A note over the open player (toast; a notification in the mini player): web cards it would hide. {shown: false} = no player. */
  notice(o: { text: string; spoiler?: boolean }): Promise<{ shown: boolean }>;
  /**
   * A film's / episode's chapters once the server has read them (lib/skipParts nativeChapters): marks on the seek bar and a
   * Skip intro / recap / credits button. {shown: false} = no player open.
   */
  chapters(o: { openId?: string; marksMs: number[]; skip: { kind: string; s: number; e: number }[]; hasNext?: boolean }): Promise<{ shown: boolean }>;
  /**
   * IPTV external subtitles (films & episodes only): push state and (when subId changes) cues to the open player.
   * Bound to openId; refuses mismatched or empty openId with {shown: false}. Absent on older APKs (rejects UNIMPLEMENTED).
   */
  setSubtitles(o: NativeSubtitleState): Promise<{ shown: boolean }>;
  /** Feed the native "Find subtitles…" dialog from the web side. Bound to openId. */
  subtitleSearchResults(o: NativeSubtitleSearchState): Promise<{ shown: boolean }>;
  // Update the native calm auto-match panel or command a safe reopen after canReopen + reopenAfterMs.
  // Bound to openId; refuses mismatched or empty openId with {shown: false}. Absent on older APKs (rejects UNIMPLEMENTED).
  setAutoMatch(o: NativeAutoMatchState): Promise<{ shown: boolean }>;
  /** Answer a "needUrl" event: the absolute link (from /play), or an error when there is none. */
  provideUrl(o: { requestId: number; url?: string; mime?: string; error?: string }): Promise<void>;
  addListener(event: "progress", cb: (e: { positionMs: number; durationMs: number }) => void): Promise<{ remove: () => Promise<void> }>;
  addListener(event: "playerError", cb: (e: Record<string, unknown>) => void): Promise<{ remove: () => Promise<void> }>;
  /**
   * The player needs a link: reason "failover" (channelId = the alternate to try), "kickoff" (channelId + start/stop:
   * /play catch-up of the programme on now), "live" (channelId: back to live) or "switch" (channelId picked in the
   * portrait Info tab's Where to watch: its live link). Answer with provideUrl within 15 s.
   */
  addListener(
    event: "needUrl",
    cb: (e: { requestId: number; reason: "failover" | "kickoff" | "live" | "switch"; channelId: string; start?: number; stop?: number }) => void,
  ): Promise<{ remove: () => Promise<void> }>;
  /**
   * Pre-game card buttons: "remind" (channelId = the channel playing) or "channel" (channelId = the one picked from
   * Other channels). The web app sets the reminder / switches (e.g. closes and reopens on that channel).
   */
  addListener(event: "pregameAction", cb: (e: { action: "remind" | "channel"; channelId?: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** ⓘ tapped: show match info (the native player stays open; show it when open() resolves, or as you see fit). */
  addListener(event: "matchInfo", cb: (e: { matchId: string; channelId?: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** Live tapped: the native drawer opened (informational; it fetches /live itself). */
  addListener(event: "liveStats", cb: (e: { matchId: string; channelId?: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** Portrait Info tab: Remind me / Record for the match (reuse the web handlers). */
  addListener(event: "matchAction", cb: (e: { action: "remind" | "record"; matchId: string; channelId?: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** The player now plays another channel (picked in Where to watch); the result's channelId follows it too. */
  addListener(event: "channelSwitch", cb: (e: { from?: string; to: string; name: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** The mini player (picture-in-picture) opened or closed back to full screen; closing it still resolves open() with "back". */
  addListener(event: "pipChanged", cb: (e: { active: boolean }) => void): Promise<{ remove: () => Promise<void> }>;
  /** Skip credits tapped while hasNext was given: the web app plays the next episode. */
  addListener(event: "skipNext", cb: (e: { kind: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** Diagnostic: the player switched channel ({from, to, why}). */
  addListener(event: "failover", cb: (e: { from: string; to: string; why: string }) => void): Promise<{ remove: () => Promise<void> }>;
  /** IPTV external subtitle button presses and lifecycle signals from the native player, bound to openId. */
  addListener(event: "subtitleAction", cb: (e: NativeSubtitleActionEvent) => void): Promise<{ remove: () => Promise<void> }>;
}

export interface NativeSubtitleCue {
  startMs: number;
  endMs: number;
  text: string;
}

export interface NativeSubtitleState {
  openId: string;
  subId?: string | null;
  label?: string | null;
  active?: boolean;
  restoring?: boolean;
  shiftMs?: number;
  busy?: boolean;
  unavailable?: boolean;
  autoMatchUnavailable?: boolean;
  /** Sent when subId changes; omitted on shift/toggle/busy updates so native keeps its parsed cue index. */
  cues?: NativeSubtitleCue[];
}

export interface NativeAutoMatchState {
  openId: string;
  phase: "idle" | "closing" | "starting" | "matching" | "cancelling" | "settling_reopen" | "reopening" | "reopen" | "close";
  progress?: number;
  etaSec?: number | null;
  etaText?: string;
  canCancel?: boolean;
  cancelling?: boolean;
  url?: string;
  mime?: string;
  startOffsetMs?: number;
  error?: string;
}

export interface NativeSubtitleSearchState {
  openId: string;
  seq: number;
  language: string;
  languages: { code: string; label: string }[];
  status: "searching" | "results" | "empty" | "downloading" | "error";
  results?: { id: string; name: string; meta: string }[];
  error?: string;
  unavailable?: boolean;
}

export interface NativeSubtitleActionEvent {
  openId?: string;
  action?:
    | "ready"
    | "get"
    | "search"
    | "pick"
    | "cancelSearch"
    | "off"
    | "embedded"
    | "external"
    | "nudge"
    | "reset"
    | "flushTiming"
    | "autoMatchStart"
    | "autoMatchCancel"
    | "autoMatchTick"
    | "autoMatchAbort"
    | (string & {});
  delta?: number;
  language?: string;
  remoteId?: string;
  positionMs?: number;
  durationMs?: number;
}

/** The phone app plays all IPTV natively (mpegts.js can't pass AC-3 through MSE and dies on long live streams). */
export const NativePlayer = registerPlugin<JellytipPlayerPlugin>("JellytipPlayer");
export const nativeIptvPlayer = isNative && Capacitor.getPlatform() === "android";

/** Sport reminders as phone notifications (android/app/src/main/java/com/jellytip/phone/RemindersPlugin.java). */
export interface JellytipRemindersPlugin {
  /** Save the companion base + Jellyfin token (empty token = signed out), keep the 15-min job running and sync now. */
  configure(o: { apiBase: string; token: string; enabled?: boolean }): Promise<void>;
  sync(): Promise<void>;
  /** Android 13+: asks for the notification permission once; denied = asked before and still off. */
  ensureNotifications(): Promise<{ granted: boolean; denied: boolean }>;
  /** The tapped notification's link ("#/iptv/play?channel=…"), once. */
  takeDeepLink(): Promise<{ deepLink: string | null }>;
}

export const NativeReminders = registerPlugin<JellytipRemindersPlugin>("JellytipReminders");

/** Chat voice on the phone (android/app/src/main/java/com/jellytip/phone/SpeechPlugin.java); used through lib/speechEngine.ts. */
export const NativeSpeech = registerPlugin<JellytipSpeechPlugin>("JellytipSpeech");
