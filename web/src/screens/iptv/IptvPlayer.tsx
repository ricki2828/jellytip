// IPTV player (#/iptv/play?channel=…|recording=…|vod=…|series=…&episode=…[&start&stop][&t=title]): asks the companion
// for a 4 h stream link, plays .ts through mpegts.js, .m3u8 through hls.js and files natively. A link answering 410
// stale or 403 expired gets one fresh /play and a retry; 409 shows who holds the connection. Leaving tears the stream
// down at once (the provider may allow a single connection).
import { uid } from "../../api/jellyfin";
import { iptvPlaceItem, placeKeeper } from "../../lib/channelPlaces";
import { loginNow, useLoginHealth } from "../../api/loginHealth";
import { cardText, explainsFailure, stopsAutoRetry } from "../../lib/loginHealth";
import { failureMessage } from "../../lib/loadError";
import { LoadError } from "../../components/LoadError";
import { BackArrow } from "../../components/BackArrow";
import { flashNote } from "../../components/TasteButtons";
import { CatchUpChoice, CatchUpRecap, FullTimeCard } from "../../components/Companion/CatchUp";
import { nextGame, nextLine } from "../../lib/sportWow";
import { isMuted } from "../../lib/liveHero";
import { fxTitle, pickChannel, type FxItem } from "../../lib/gameCentre";
import { fixturesNow, refreshFixtures, useFixtures } from "../../api/fixtures";
import { CATCHUP_FAILED_TEXT, CATCHUP_STOPPED_TEXT, cards as catchCards_, choices as catchChoices, DECIDE_WAIT_MS, joiningLine, kickoffClockHeld, kickoffFailed, LATE_SEC, markOffered, offer, wasOffered, type CatchCard } from "../../lib/catchUp";
import { useOutcome } from "./useOutcome";
import { countsAsStall, deniedFailReason, isDecodeFault, nativeFailReason } from "../../lib/streamFail";
import { addReminderFor, removeReminder, useReminders } from "../../api/reminderStore";
import { findReminder } from "../../lib/reminders";
import { isPre, preGameCard } from "../../lib/preGame";
import { FantasyAlerts, FantasyChip } from "../../components/Fantasy";
import { FlipAlerts } from "../../components/FlipAlerts";
import { DelayChip } from "../../components/DelayChip";
import { PlayerNote } from "../../components/PlayerNote";
import { Scorebug } from "../../components/Companion/Scorebug";
import { useSportSheetOpen } from "../../components/SportSheet";
import { Panel, useDropWatch, usePhonePortrait } from "../../components/Companion/Panel";
import { useLiveFeed } from "../../components/Companion/useLiveFeed";
import { calibrateMessage, clampDelay, useRevealClock } from "../../lib/delay";
import { autoOpenEnabled, autoCloseDecision, autoOpenDecision, DROP_KEY, panelKeyAction, panelModeFor, stepTab, type OpenReason } from "../../lib/companion";
import { prefsNow, prefsSoon, usePrefs } from "../../api/me";
import { usePlayWatch } from "../../api/signals";
import type { WatchMeta } from "../../lib/signals";
import { MatchInfoButton } from "../../components/MatchInfo";
import { PlayPauseIcon, TimeBarClock, TimeBarScrubber } from "../../components/TimeBar";
import { SkipPartButton } from "../../components/SkipPartButton";
import { useIptvChapters, useNativeChapters } from "../../lib/useIptvChapters";
import { useIptvNextPath } from "../../lib/useIptvNext";
import { creditsStartAt, endedWatched, finalProgress, leavingDue, reportBlocked } from "../../lib/iptvNext";
import { iptvChapterMarks } from "../../lib/skipParts";
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { TrackMenu } from "../../components/TrackMenu";
import { SubtitleOverlay } from "../../components/SubtitleOverlay";
import { SubtitleSearchDialog } from "../../components/SubtitleSearchDialog";
import { useSubtitlePrefs } from "../../lib/useSubtitlePrefs";
import { applyIptvSubtitlePick, extMenuLabel, flushIptvPlayerLeave, iptvOverlayKey, IptvSubSession, iptvSubTarget, resolveEmbeddedSubtitle, type IptvSubSnapshot } from "../../lib/iptvSubtitles";
import { AUTO_MATCH_PANEL_TITLE, AUTO_MATCH_ROW_HINT, canOfferAutoMatch, IptvSubSyncController, sharedSubSyncGate, type AutoMatchSnapshot } from "../../lib/iptvSubSync";
import { defaultSearchLanguage, type RemoteSubtitle } from "../../lib/remoteSubtitles";
import { audioOptionLabel } from "../../lib/trackMenu";
import { replayDone, replayTarget, startReplay, type Replay } from "../../lib/captionReplay";
import type Hls from "hls.js";
import type Mpegts from "mpegts.js";
import { deviceId, getSession } from "../../api/jellyfin";
import { COMPANION_BASE } from "../../api/companion";
import { openMatchInfo } from "../../components/MatchInfo";
import { matchDetailCached } from "../../api/matchInfo";
import { scheduleRecording } from "../../api/recStore";
import { matchupTitle } from "../../lib/matchInfo";
import { nextChannelPath, rejoinPlan } from "../../api/channels";
import { RecordingDelete } from "../../components/RecordingDelete";
import { iptvDirectStop, iptvSubSyncCancel, iptvSubSyncStart, iptvSubSyncStatus, iptvSubsFile, iptvSubsGet, iptvSubsSaveState, iptvSubsSearch, isIptvSubSyncUnavailable, isIptvSubsUnavailable, markIptvSubSyncUnavailable, markIptvSubsUnavailable, play, recordingById, saveProgress, streamUrl, type Connection, type PlayAnswer } from "../../api/iptv";
import { FailNote } from "../../components/FailNote";
import { clampSeek, clockText, recordingLength, type RecMeta } from "../../lib/recPlay";
import { heldAfterTick, keepHold, planSeek, progressFor, rangesOf, remuxOffset, reportPoint, resumeFrom, toTimeline, mediaErrorText, wantsRepackage, type HeldPos } from "../../lib/vodRemux";
import { engineFor, failureText, fallbackFormat, linkFailure, nativeLink, playbackFailureText, answerText, refusedText, playQuery, livePath, liveExtrasQuery, shouldShowLiveExtras, targetPath, type LiveExtras, type Engine, type PlayTarget } from "../../lib/iptvPlay";
import { NativePlayer, nativeIptvPlayer, type NativePlayerResult } from "../../lib/native";
import { NativeIptvSubBridge } from "../../lib/nativeSubtitles";
import { fullTimeNotice, NATIVE_STABLE_MS, nativeRetryDelayMs } from "../../lib/nativePhone";
import { makeCoalescer, newResumeGuard, resumeGuardStep } from "../../lib/nativeProgress";
import { StreamBusy } from "../../components/StreamBusy";
import { canStop, parseBlocker, type Blocker } from "../../lib/holders";
import { debugEvent, sendDebugReport } from "../../lib/debugLog";
import { switchExtras } from "../../lib/companion";
import { useChannelMatch } from "../../lib/useChannelMatch";
import { hlsConfig, SPEC } from "../../lib/liveBuffer";
import { useFullscreen } from "../../lib/useFullscreen";
import { isFullscreenKey } from "../../lib/fullscreenPlan";
import { useLiveBuffer } from "./useLiveBuffer";
import { endedAction, initialRecovery, isRetryable, permanentReason, recoveryCopy, shouldSurfaceLiveStall, step as recoveryStep, HIDDEN_STOP_MS, QUIET_MS, STABLE_MS, VOD_IDLE_MS, beginExclusive, claimEngine, type RecoveryEvent } from "../../lib/streamRecovery";
import { back, go } from "../../lib/router";
import { hlsChoices, nativeChoices, nativeSubtitlesOff, makePick, matchPick, pickIptvTracks, type SubtitlePick, type TrackChoice, type TrackPick } from "../../lib/iptvTracks";
import { getAlwaysSubs } from "../../lib/trackMemory";
import "./iptv.css";

const PROGRESS_MS = 30_000;
// Connected but no picture and no clock after this long: treat as a failed stream (silent spinners hide codec problems)
const NO_PICTURE_MS = 15_000;
const loadHls = () => import("hls.js");
const loadMpegts = () => import("mpegts.js");

/** Stable per-browser id for the connection guard (a new /play from the same device replaces its stream = zap). */
export const iptvDevice = () => `web-${deviceId().replace(/[^A-Za-z0-9]/g, "").slice(0, 16)}`;

type State = { kind: "loading" } | { kind: "playing" } | { kind: "full"; text: string; connection?: Connection; blocker?: Blocker } | { kind: "error"; text: string; code?: string | null };

/** Status + X-Iptv-Error of a stream link, without opening the provider (HEAD never does). */
async function probe(url: string): Promise<{ status: number; code: string | null }> {
  try {
    const r = await fetch(url, { method: "HEAD" });
    return { status: r.status, code: r.headers.get("X-Iptv-Error") };
  } catch {
    return { status: 0, code: null };
  }
}

/** Taste signal target: an IPTV film or episode (the show, not the episode). Live, recordings and sport send nothing. */
function signalMeta(t: PlayTarget, channelId?: string | null): WatchMeta | null {
  if (t.recording || (t.channel && t.start == null)) return null;
  if (t.vod) return { kind: "movie", iptvId: t.vod, isFilm: true, channel: !!channelId };
  if (t.episode && t.series) return { kind: "series", iptvId: t.series, isFilm: false, channel: !!channelId };
  return null;
}

const isLiveTarget = (t: PlayTarget) => !!t.channel && t.start == null;

function progressKey(t: PlayTarget): string | null {
  if (t.recording) return `rec:${t.recording}`;
  if (t.episode) return t.episode;
  if (t.vod) return t.vod;
  return null;
}

/** `?worker=1` (query or hash query): mpegts demux in a worker. Default off until A/B'd on the TV. */
const WORKER_FLAG = /[?&]worker=1(&|$)/.test(location.search + location.hash);

/**
 * @param channelId a personal scheduled channel (#/channels) is playing this film: it follows the clock, so no progress is
 * reported (nothing lands in the watch history) and, when it ends, the player moves to what is on next. Nothing else about
 * playback, the connection lease or recovery differs.
 */
export function IptvPlayer(props: { target: PlayTarget; title: string; resume?: number; extras?: LiveExtras; channelId?: string | null; offSchedule?: boolean }) {
  // Dev/test counter: root renders (plan budget <= 1/s while live). Not a React state; costs one add.
  if (import.meta.env.DEV) (window as unknown as { __jtRenders?: number }).__jtRenders = ((window as unknown as { __jtRenders?: number }).__jtRenders ?? 0) + 1;
  return nativeIptvPlayer ? <NativeIptvPlayer {...props} /> : <WebIptvPlayer {...props} />;
}

function destroyTs(ts: Mpegts.Player) {
  try {
    ts.pause();
    ts.unload();
    ts.detachMediaElement();
    ts.destroy();
  } catch {
    // already gone
  }
}

const STALL_MS = 10_000;
const VOD_STALL_MS = 15_000;
/** Still no movement this long after a stall is shown: reconnect on our own. */
const RECONNECT_AFTER_MS = 6_000;

/** What a personal channel's play reports its place to (lib/channelPlaces); empty for everything else. */
function useChannelPlace(channelId: string | null | undefined, itemId: string | undefined, title: string, seriesId?: string) {
  const keep = useRef<((pos: number, run: number, ended?: boolean) => void) | null>(null);
  useEffect(() => {
    keep.current = channelId && itemId ? placeKeeper(uid() ?? "anon", channelId, () => iptvPlaceItem(itemId, title, seriesId)) : null;
  }, [channelId, itemId, title, seriesId]);
  return keep;
}

function WebIptvPlayer({ target, title, resume = 0, extras: extrasIn, channelId, offSchedule = false }: { target: PlayTarget; title: string; resume?: number; extras?: LiveExtras; channelId?: string | null; offSchedule?: boolean }) {
  const login = useLoginHealth();
  // Channel opened directly (no matchId in the link): look the match up from the fixtures list. Links that carry a matchId are untouched.
  const detected = useChannelMatch(target.channel, !!target.channel && target.start == null && !extrasIn?.matchId && !extrasIn?.nospoil && !extrasIn?.replay);
  const extras = useMemo<LiveExtras | undefined>(() => (detected && !extrasIn?.matchId ? { ...extrasIn, matchId: detected.matchId } : extrasIn), [extrasIn, detected]);
  const guessedMatch = !!detected && !extrasIn?.matchId && detected.maybe;
  const curId = target.vod ?? target.episode; // the channel item playing: a film, or an IPTV episode
  const keepPlace = useChannelPlace(channelId, curId, title, target.series);
  const videoRef = useRef<HTMLVideoElement>(null);
  const hlsRef = useRef<Hls | null>(null);
  const tsRef = useRef<Mpegts.Player | null>(null);
  const linkRef = useRef<string | null>(null);
  const answerRef = useRef<PlayAnswer | null>(null);
  const engineRef = useRef<Engine>("native");
  const [playerEngine, setPlayerEngine] = useState<Engine>("native");
  const fmtRef = useRef<"ts" | "m3u8">("ts");
  const watchRef = useRef<number | undefined>(undefined);
  const renewed = useRef(false);
  const attemptStarted = useRef(Date.now());
  const firstFrame = useRef(false);
  const lastTime = useRef(0);
  const failingUrl = useRef<string | null>(null);
  const rebufferStarted = useRef<number | null>(null);
  const rebufferCount = useRef(0);
  const stallReported = useRef(false);
  const alive = useRef(true);
  const [state, setState] = useState<State>({ kind: "loading" });
  const [answer, setAnswer] = useState<PlayAnswer | null>(null);
  const [paused, setPaused] = useState(false);
  const [duration, setDuration] = useState(0);
  // Compat remux (AC-3/DTS film/episode → fMP4+AAC): the element's clock starts at `remuxOff`; its length is the provider's
  const [remux, setRemux] = useState<{ off: number; len: number } | null>(null);
  const remuxRef = useRef<{ off: number; len: number } | null>(null);
  remuxRef.current = remux;
  // The title position when the stream was released (recovery, terminal failure): the clock reads 0 / the offset until the next one plays
  const heldPos = useRef<HeldPos | null>(null);
  // The browser refused this title's file: every open from here on asks for the server's repackaged stream
  const repackage = useRef(false);
  // This title's file has shown a picture here: a later error 4 is a failed reopen, not a refused file
  const playedOnce = useRef(false);
  const isLive = !!target.channel && target.start == null;
  const [meta, setMeta] = useState<RecMeta | null>(null);
  const [controls, setControls] = useState(true);
  const controlsRef = useRef(true);
  const [tracksOpen, setTracksOpen] = useState(false);
  const [delayOpen, setDelayOpen] = useState(false);
  const delayOpenRef = useRef(false);
  delayOpenRef.current = delayOpen;
  const { prefs: subPrefs, setPrefs: setSubPrefs, vars: subVars } = useSubtitlePrefs();
  const replayRef = useRef<Replay | null>(null);
  const tracksOpenRef = useRef(false);
  tracksOpenRef.current = tracksOpen;
  const [audioChoices, setAudioChoices] = useState<TrackChoice[]>([]);
  const [subtitleChoices, setSubtitleChoices] = useState<TrackChoice[]>([]);
  const [subtitleOff, setSubtitleOff] = useState(true);
  const subtitleOffRef = useRef(true);
  subtitleOffRef.current = subtitleOff;
  // IPTV external subtitles (films & episodes only; never live, catch-up, or recordings)
  const subTarget = useMemo(() => iptvSubTarget(target), [target.channel, target.recording, target.start, target.vod, target.series, target.episode]);
  const [findSubsOpen, setFindSubsOpen] = useState(false);
  const findSubsRef = useRef(false);
  findSubsRef.current = findSubsOpen;
  const selectSubtitleRef = useRef<(index: number) => void>(() => undefined);
  const onSubChangeRef = useRef<(snap: IptvSubSnapshot) => void>(() => undefined);
  const subSessionRef = useRef<IptvSubSession | null>(null);
  if (!subSessionRef.current) {
    subSessionRef.current = new IptvSubSession(
      { search: iptvSubsSearch, get: iptvSubsGet, fetchVtt: iptvSubsFile, saveState: iptvSubsSaveState },
      {
        onChange: (snap) => onSubChangeRef.current(snap),
        onDisableEmbedded: () => {
          manualPick.current.subtitle = { off: true };
          replayRef.current = null;
          selectSubtitleRef.current(-1);
        },
        onNote: (msg) => flashNote(msg),
        onUnavailable: () => markIptvSubsUnavailable(),
      },
      { initialUnavailable: isIptvSubsUnavailable(), initialTarget: target },
    );
  }
  const subSession = subSessionRef.current;
  const [subSnap, setSubSnap] = useState<IptvSubSnapshot>(() => subSession.snapshot);
  onSubChangeRef.current = setSubSnap;
  // Pause-and-listen auto-match (films & episodes with an active found subtitle): one pure state machine owns all transitions.
  const freezeCanvasRef = useRef<HTMLCanvasElement>(null);
  const [hasFreezeFrame, setHasFreezeFrame] = useState(false);
  const cancelMatchBtnRef = useRef<HTMLButtonElement>(null);
  const autoMatchingRef = useRef(false);
  const exactResumeRef = useRef(false);
  const matchResumeRef = useRef<{ pos: number; paused: boolean; playbackRate: number; volume: number; muted: boolean } | null>(null);
  const syncCloseRef = useRef<() => void>(() => undefined);
  const syncReopenRef = useRef<() => Promise<void>>(async () => undefined);
  const onSyncChangeRef = useRef<(snap: AutoMatchSnapshot) => void>(() => undefined);
  const syncSessionRef = useRef<IptvSubSyncController | null>(null);
  if (!syncSessionRef.current) {
    syncSessionRef.current = new IptvSubSyncController(
      {
        directStop: (id, keepalive) => iptvDirectStop({ id }, keepalive),
        start: iptvSubSyncStart,
        status: iptvSubSyncStatus,
        cancel: iptvSubSyncCancel,
      },
      {
        closeStream: () => syncCloseRef.current(),
        reopenStream: () => syncReopenRef.current(),
        applyOffset: (offsetMs) => subSession.setMatchedOffset(offsetMs),
        onChange: (snap) => onSyncChangeRef.current(snap),
        onNote: (msg) => flashNote(msg),
        onUnavailable: () => markIptvSubSyncUnavailable(),
      },
      { initialUnavailable: isIptvSubSyncUnavailable() },
    );
  }
  const syncSession = syncSessionRef.current;
  const [syncSnap, setSyncSnap] = useState<AutoMatchSnapshot>(() => syncSession.snapshot);
  onSyncChangeRef.current = setSyncSnap;
  const syncActiveRef = useRef(false);
  syncActiveRef.current = syncSnap.active;
  const wasSyncActiveRef = useRef(false);
  const [inBrowserPip, setInBrowserPip] = useState(
    () => typeof document !== "undefined" && Boolean(document.pictureInPictureElement),
  );
  useEffect(() => {
    const v = videoRef.current;
    if (!v) return;
    const onEnter = () => setInBrowserPip(true);
    const onLeave = () => setInBrowserPip(false);
    v.addEventListener("enterpictureinpicture", onEnter);
    v.addEventListener("leavepictureinpicture", onLeave);
    return () => {
      v.removeEventListener("enterpictureinpicture", onEnter);
      v.removeEventListener("leavepictureinpicture", onLeave);
    };
  }, []);
  const subBackend = useMemo(
    () => ({
      search: (lang: string, signal: AbortSignal) => subSession.search(lang, signal),
      download: (picked: RemoteSubtitle, lang: string, signal: AbortSignal) => subSession.pickRemote(picked, lang, signal),
    }),
    [subSession],
  );
  // Start-of-playback language prefs: applied once per start, and never over a pick made in the track menu
  const autoTracks = useRef({ done: false, manual: false });
  // Manual picks outlive a recovery reconnect (matched by lang/name on the new engine's lists); cleared with a new target
  const manualPick = useRef<{ audio?: TrackPick; subtitle?: SubtitlePick }>({});
  const reapply = useRef({ audio: false, subtitle: false });
  const audioChoicesRef = useRef<TrackChoice[]>([]);
  const subtitleChoicesRef = useRef<TrackChoice[]>([]);
  audioChoicesRef.current = audioChoices;
  subtitleChoicesRef.current = subtitleChoices;
  const langPrefs = usePrefs({ defer: true }).prefs?.playback;
  const hideTimer = useRef<number | null>(null);
  const lenRef = useRef(0);
  const curPosOf = (v: HTMLVideoElement): number => { const rm = remuxRef.current; return progressFor(v.currentTime, rm?.off ?? 0, v.duration, lenRef.current, !!rm).pos; };
  // The real title position now: the clock, never below the hold (a released stream's clock reads 0 / its base)
  const curPos = (): number => {
    const v = videoRef.current;
    const rm = remuxRef.current;
    return reportPoint(progressFor(v?.currentTime ?? 0, rm?.off ?? 0, v?.duration ?? NaN, lenRef.current, !!rm), heldPos.current).pos;
  };
  const watch = usePlayWatch(signalMeta(target, channelId), () => lenRef.current, curId ?? "");
  const outcome = useOutcome(target);
  const lastSeek = useRef(0);
  const growRef = useRef(false);
  // Live stall: no picture moving for 10 s offers the same event on another channel
  const lastMove = useRef(Date.now());
  const quietUntil = useRef(0);
  /** Last buffering / seek / network activity on the element (VOD stalls are not escalated while it is still loading). */
  const lastNet = useRef(0);
  // Live buffer (profiles + Auto): runtime-only; see useLiveBuffer.ts
  const liveBuf = useLiveBuffer({
    videoRef, hlsRef, engineRef, linkRef,
    active: isLive && !extras?.replay && state.kind === "playing",
    kindIsLive: () => answerRef.current?.kind === "live",
    channelKey: isLive ? target.channel ?? null : null,
    touch: () => { lastMove.current = Date.now(); stallReported.current = false; },
  });
  const liveBufRef = useRef(liveBuf);
  liveBufRef.current = liveBuf;
  const playingSince = useRef<number | null>(null);
  const recRef = useRef(initialRecovery(!!target.channel && target.start == null));
  const [rec, setRec] = useState(recRef.current);
  const openTimer = useRef<number | undefined>(undefined);
  const hiddenTimer = useRef<number | undefined>(undefined);
  const gen = useRef(0);
  const dispatchRef = useRef<(e: RecoveryEvent) => void>(() => undefined);
  const startRef = useRef<(retry?: boolean, recovering?: boolean) => Promise<boolean>>(async () => false);
  const exitRef = useRef<() => void>(() => undefined);
  const retrying = rec.phase === "reconnecting" || rec.phase === "switched";
  // A "From kick-off" catch-up (the programme was still on air when it started) ends at the moment it was pressed: then back to live
  const kickoffRun = useRef(!isLiveTarget(target) && !!target.channel && target.stop != null && target.stop * 1000 > Date.now());
  const loadDone = useRef(false);
  const returned = useRef(false);
  // Where to start once the media is known: the resume point, then (after a renewed link) where the old one stopped
  const seekTo = useRef(resume);

  const refreshTracks = useCallback(() => {
    const v = videoRef.current as (HTMLVideoElement & { audioTracks?: ArrayLike<{ label?: string; language?: string; enabled: boolean }> }) | null;
    const h = hlsRef.current;
    const showing = h ? h.subtitleTrack >= 0 || !nativeSubtitlesOff(v?.textTracks ?? []) : !nativeSubtitlesOff(v?.textTracks ?? []);
    if (engineRef.current !== "mpegts" && resolveEmbeddedSubtitle({ externalActive: subSession.snapshot.active, holdsSubtitles: subSession.holdsSubtitles, embeddedShowing: showing }) === -1) {
      if (h && h.subtitleTrack >= 0) h.subtitleTrack = -1;
      Array.from(v?.textTracks ?? []).forEach((t) => { if ((t.kind === "subtitles" || t.kind === "captions") && t.mode === "showing") t.mode = "disabled"; });
    }
    if (h) {
      setAudioChoices(hlsChoices(h.audioTracks, h.audioTrack));
      setSubtitleChoices(hlsChoices(h.subtitleTracks, h.subtitleTrack));
      setSubtitleOff(h.subtitleTrack < 0);
      return;
    }
    if (engineRef.current === "mpegts") { setAudioChoices([]); setSubtitleChoices([]); return; }
    setAudioChoices(nativeChoices(v?.audioTracks ?? [], false));
    setSubtitleChoices(nativeChoices(v?.textTracks ?? [], true));
    setSubtitleOff(nativeSubtitlesOff(v?.textTracks ?? []));
  }, [subSession]);

  /** Subtitle selection by track index (-1 = off): hls.js track, else the native text track. */
  const selectSubtitle = (index: number) => {
    const h = hlsRef.current;
    if (h) h.subtitleTrack = index;
    if (!h || index < 0) Array.from(videoRef.current?.textTracks ?? []).forEach((track, i) => { if (track.kind === "subtitles" || track.kind === "captions") track.mode = !h && i === index ? "showing" : "disabled"; });
    refreshTracks();
  };
  selectSubtitleRef.current = selectSubtitle;
  const selectAudio = (index: number) => {
    const h = hlsRef.current;
    if (h) h.audioTrack = index;
    else { const v = videoRef.current as (HTMLVideoElement & { audioTracks?: ArrayLike<{ enabled: boolean }> }) | null; if (v?.audioTracks) Array.from(v.audioTracks).forEach((track, i) => { track.enabled = i === index; }); }
    refreshTracks();
  };
  const currentSubtitle = subtitleOff ? -1 : subtitleChoices.find((c) => c.active)?.index ?? -1;
  const seekableStart = () => { const sk = videoRef.current?.seekable; return sk && sk.length ? sk.start(0) : 0; };
  /** "What did they say?": back ~10 s with captions on, previous subtitle state restored once that span has played */
  const replayCaptions = () => {
    const v = videoRef.current;
    if (!v) return;
    const r = startReplay(v.currentTime, subSession.snapshot.active ? 0 : currentSubtitle, subtitleChoices[0]?.index ?? null, seekableStart(), replayRef.current);
    if (!r) return;
    replayRef.current = r.replay;
    if (r.show != null) selectSubtitle(r.show);
    v.currentTime = r.seekTo;
    setTracksOpen(false);
    poke();
  };

  const onTracksOpenChange = useCallback((o: boolean) => {
    setTracksOpen(o);
    if (o) { setControls(true); if (hideTimer.current) window.clearTimeout(hideTimer.current); refreshTracks(); }
  }, [refreshTracks]);

  const teardown = useCallback(() => {
    const hv = videoRef.current;
    // Only a stream that was attached; the larger of the old and new hold is kept, so a reopen that never played (clock 0 / its base) can't lower it
    if (hv && linkRef.current != null && !isLive && (hv.currentTime > 0 || remuxRef.current))
      heldPos.current = keepHold(heldPos.current, reportPoint(progressFor(hv.currentTime, remuxRef.current?.off ?? 0, hv.duration, lenRef.current, !!remuxRef.current), heldPos.current));
    setTracksOpen(false);
    setPaused(false);
    playingSince.current = null;
    replayRef.current = null;
    setAudioChoices([]); setSubtitleChoices([]);
    setPlayerEngine("native");
    window.clearTimeout(watchRef.current);
    hlsRef.current?.destroy();
    hlsRef.current = null;
    const ts = tsRef.current;
    tsRef.current = null;
    if (ts) destroyTs(ts);
    const v = videoRef.current;
    if (v) {
      v.removeAttribute("src");
      v.load();
    }
    linkRef.current = null;
  }, []);

  const finishBuffer = useCallback(() => {
    if (rebufferStarted.current == null) return;
    debugEvent("iptv-player", "rebuffer ended", { durationMs: Date.now() - rebufferStarted.current, count: rebufferCount.current, player: engineRef.current, format: fmtRef.current }, "info");
    rebufferStarted.current = null;
  }, []);

  const markMoving = useCallback(() => {
    if (recRef.current.phase !== "playing") dispatchRef.current({ t: "recovered" });
  }, []);

  // Recovery: the pure machine decides, this runs its effects. `release` always completes (teardown) before `open` runs.
  const dispatchRec = (e: RecoveryEvent) => {
    const prev = recRef.current;
    const { state: next, effects } = recoveryStep(prev, e);
    recRef.current = next;
    setRec(next);
    if (prev.phase !== next.phase || e.t !== "recovered")
      debugEvent("iptv-player", "recovery", { event: e.t, from: prev.phase, to: next.phase, attempt: next.attempt, max: next.max, conn: next.conn, format: next.format }, "info");
    if (prev.switched && prev.phase !== "playing" && next.phase === "playing") flashNote("Switched to a backup stream");
    // Recovery ran out of attempts / the provider said no for good: remembered, so this stream is dinged next time
    if (next.phase !== prev.phase && next.phase === "failed") outcome.fail("recovery_gave_up", videoRef.current?.currentTime);
    else if (next.phase !== prev.phase && next.phase === "denied") { const why = deniedFailReason(next.reason); if (why) outcome.fail(why, videoRef.current?.currentTime); } // auth / nocatchup / link / rate never ding
    for (const f of effects) {
      if (f.do === "cancelTimers") window.clearTimeout(openTimer.current);
      else if (f.do === "release") {
        const mine = ++gen.current;
        window.clearTimeout(openTimer.current);
        finishBuffer();
        teardown();
        queueMicrotask(() => { if (alive.current && gen.current === mine) dispatchRef.current({ t: "released" }); });
      } else if (f.do === "open") {
        const my = gen.current;
        window.clearTimeout(openTimer.current);
        openTimer.current = window.setTimeout(() => {
          if (!alive.current || gen.current !== my) return;
          fmtRef.current = f.format;
          seekTo.current = f.resumeAt ?? 0;
          startRef.current(false, true).then(
            (ok) => { if (ok && alive.current && gen.current === my) dispatchRef.current({ t: "opened" }); },
            () => { if (alive.current && gen.current === my) dispatchRef.current({ t: "fault", now: Date.now(), pos: 0, canHls: false }); },
          );
        }, f.delayMs);
      } else if (f.do === "exit") exitRef.current();
    }
  };
  dispatchRef.current = dispatchRec;
  const copy = recoveryCopy(rec);

  // Network and tab awareness for recovery
  useEffect(() => {
    const on = () => dispatchRef.current({ t: "online" });
    const off = () => dispatchRef.current({ t: "offline" });
    const vis = () => {
      window.clearTimeout(hiddenTimer.current);
      if (document.hidden) {
        dispatchRef.current({ t: "hidden", now: Date.now() });
        hiddenTimer.current = window.setTimeout(() => dispatchRef.current({ t: "hiddenTimeout" }), HIDDEN_STOP_MS);
      } else dispatchRef.current({ t: "visible", now: Date.now() });
    };
    window.addEventListener("online", on);
    window.addEventListener("offline", off);
    document.addEventListener("visibilitychange", vis);
    if (!navigator.onLine) off();
    return () => {
      window.removeEventListener("online", on);
      window.removeEventListener("offline", off);
      document.removeEventListener("visibilitychange", vis);
      window.clearTimeout(hiddenTimer.current);
    };
  }, []);

  const sentKey = useRef<string | null>(null);
  const lastLeft = useRef<string | null>(null);
  // [leaving]: the page is hiding or closing, so the request must outlive it (keepalive), once per place
  const report = useCallback((leaving = false) => {
    if (autoMatchingRef.current) return;
    const key = progressKey(target);
    if (reportBlocked(key, sentKey.current)) return; // the credits press already saved this episode as watched; teardown has reset the clock
    const v = videoRef.current;
    const rm = remuxRef.current;
    const { pos, dur } = reportPoint(progressFor(v?.currentTime ?? 0, rm?.off ?? 0, v?.duration ?? NaN, lenRef.current, !!rm), heldPos.current);
    // An in-progress recording has no final length yet: don't save a half-length as if it were the whole
    // (a converted stream can come without a length: its place is saved all the same)
    if (channelId && v && key) return keepPlace.current?.(pos, dur); // a channel never writes watch history, only its own place
    if (!key || !v || !(dur > 0 || rm) || pos < 5 || growRef.current) return;
    if (leaving) {
      const st = leavingDue(lastLeft.current, key, pos);
      if (!st) return;
      lastLeft.current = st;
    }
    void saveProgress(key, Math.floor(pos), Math.floor(dur), target.episode ? target.series : undefined, undefined, leaving);
  }, [target, channelId]);

  // A stream link failed: work out why, then renew once, show who holds the connection, or give up
  const onLinkError = useCallback(
    async (url: string, detail = "") => {
      if (autoMatchingRef.current) return;
      if (!alive.current || linkRef.current !== url) return;
      if (failingUrl.current === url) return;
      failingUrl.current = url;
      const { status, code } = await probe(url);
      if (!alive.current || linkRef.current !== url) return;
      const what = linkFailure(status, code);
      const v = videoRef.current;
      const engine = engineRef.current;
      // A real stream fault (not an expired link, not "all connections busy"): no picture for 15 s = stall, else it never opened / dropped
      debugEvent("iptv-player", "stream failed", {
        player: engine,
        format: fmtRef.current,
        mime: answerRef.current?.mime ?? null,
        kind: answerRef.current?.kind ?? null,
        status,
        errorClass: what,
        mediaErrorCode: v?.error?.code ?? null,
        mediaError: mediaErrorText(v?.error?.message),
        readyState: v?.readyState,
        networkState: v?.networkState,
        size: v ? `${v.videoWidth}x${v.videoHeight}` : null,
        time: v?.currentTime,
        verdict: what,
      });
      void sendDebugReport();
      const hls = what === "fatal" && status >= 200 && status < 300 ? fallbackFormat(isLive, fmtRef.current) : null;
      if (hls) {
        // Live TS connected but would not play: ask for the HLS variant once
        fmtRef.current = hls;
        debugEvent("iptv-player", "falling back to HLS", {}, "info");
        teardown();
        void start();
        return;
      }
      // The browser refused a film's or episode's file: ask once for the server's repackaged stream. Recovery does the reopening, so the
      // refused stream is released first (one connection). Nothing played yet: the start point is still the one asked for
      if (what === "fatal" && !stopsAutoRetry(loginNow()) && recRef.current.phase !== "blocked" && recRef.current.phase !== "ended"
        && wantsRepackage({ title: !!(target.vod || target.episode), remux: !!remuxRef.current, asked: repackage.current, played: playedOnce.current || firstFrame.current, mime: answerRef.current?.mime, status, mediaError: v?.error?.code })) {
        repackage.current = true;
        debugEvent("iptv-player", "asking for the repackaged stream", { mime: answerRef.current?.mime ?? null }, "info");
        dispatchRef.current({ t: "fault", now: Date.now(), pos: Math.max(curPos(), seekTo.current), canHls: false });
        return;
      }
      // A real stream fault, after the HLS fallback had its go (not an expired link, not "all connections busy"). A device that cannot decode a
      // stream that connected is its own fault, not the stream's.
      if (what !== "renew" && what !== "full") outcome.fail(isDecodeFault(status, v?.error?.code) ? "decode" : detail.startsWith("no picture") ? "stall" : firstFrame.current ? "unreachable" : "open_failed", v?.currentTime);
      if (what === "renew" && !renewed.current) {
        renewed.current = true;
        if (!isLive && videoRef.current && curPos() > 5) seekTo.current = curPos();
        teardown();
        void start();
        return;
      }
      // An expired or refused login: no automatic reopening (one-connection rule); the person's own Try again is the only retry
      if (what === "fatal" && isRetryable(status, code) && !stopsAutoRetry(loginNow()) && recRef.current.phase !== "blocked" && recRef.current.phase !== "ended") {
        // Recovery owns the retry: it releases this stream before opening another
        dispatchRef.current({ t: "fault", now: Date.now(), pos: curPos(), canHls: isLive && fmtRef.current === "ts" });
        return;
      }
      const perm = what !== "full" ? permanentReason(status, code) : null;
      if (perm && recRef.current.phase !== "blocked" && recRef.current.phase !== "ended") {
        dispatchRef.current({ t: "fatal", reason: perm });
        return;
      }
      if (what === "full") {
        dispatchRef.current({ t: "busy" });
        if (recRef.current.phase !== "blocked" && recRef.current.phase !== "playing") return;
        dispatchRef.current({ t: "blocked" });
      }
      teardown();
      finishBuffer();
      debugEvent("iptv-player", "terminal failure", { errorClass: what, player: engine, format: fmtRef.current, status, detail });
      if (what === "full") setState({ kind: "full", text: "Every connection to this provider is in use." });
      else setState({ kind: "error", text: failureText(code, playbackFailureText(engine, detail, status)), code });
    },
    // start is defined below and stable for the target
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [teardown, finishBuffer, isLive, outcome, target],
  );

  const attach = useCallback(
    async (a: PlayAnswer) => {
      const v = videoRef.current;
      if (!v) return;
      if (hlsRef.current || tsRef.current) teardown();
      const url = streamUrl(a.url);
      linkRef.current = url;
      const engine = engineFor(a.url, a.mime);
      engineRef.current = engine;
      setPlayerEngine(engine);
      refreshTracks();
      answerRef.current = a;
      failingUrl.current = null;
      attemptStarted.current = Date.now();
      if (firstFrame.current) playedOnce.current = true;
      firstFrame.current = false;
      lastTime.current = 0;
      rebufferStarted.current = null;
      lastMove.current = Date.now();
      lastNet.current = Date.now();
      stallReported.current = false;
      debugEvent("iptv-player", "attach", { player: engine, mime: a.mime ?? null, kind: a.kind, format: fmtRef.current, canPlay: a.mime ? v.canPlayType(a.mime) : null }, "info");
      watchRef.current = window.setTimeout(() => {
        const el = videoRef.current;
        if (!alive.current || linkRef.current !== url || !el || el.paused) return;
        if (el.currentTime > 0.5 && el.videoWidth > 0) return;
        void onLinkError(url, "no picture after 15 s");
      }, NO_PICTURE_MS);
      if (engine === "mpegts") {
        const mpegts = (await loadMpegts()).default;
        if (!alive.current || linkRef.current !== url) return;
        if (!mpegts.getFeatureList().mseLivePlayback) {
          setState({ kind: "error", text: "This browser can't play live TV streams." });
          return;
        }
        const p = mpegts.createPlayer(
          { type: "mpegts", isLive: a.kind === "live" || a.kind === "cu" || !!a.growing, url },
          // Always trim backward MSE SourceBuffer so multi-hour live streams don't leak memory; worker demux stays behind ?worker=1
          { enableWorker: WORKER_FLAG, autoCleanupSourceBuffer: true, autoCleanupMaxBackwardDuration: 60, autoCleanupMinBackwardDuration: 30, lazyLoad: false, liveBufferLatencyChasing: false, ...(a.kind === "live" && SPEC[liveBufRef.current.profileRef.current].stashInitialSize ? { stashInitialSize: SPEC[liveBufRef.current.profileRef.current].stashInitialSize } : {}) },
        );
        claimEngine(tsRef, destroyTs, p);
        p.on(mpegts.Events.LOADING_COMPLETE, () => (loadDone.current = true));
        p.on(mpegts.Events.ERROR, (type: string, detail: string, info?: { code?: number; msg?: string }) => {
          if (type === mpegts.ErrorTypes.NETWORK_ERROR || type === mpegts.ErrorTypes.MEDIA_ERROR)
            void onLinkError(url, [type, detail, info?.code, info?.msg].filter((x) => x != null && x !== "").join(" "));
        });
        p.attachMediaElement(v);
        p.load();
        void Promise.resolve(p.play()).catch(() => setPaused(true));
        return;
      }
      // hls.js wherever MSE exists (Android WebViews claim native HLS but handle live playlists badly); else native
      const H = engine === "hls" ? (await loadHls()).default : null;
      if (!alive.current || linkRef.current !== url) return;
      if (H && H.isSupported()) {
        const h = new H({ liveDurationInfinity: true, maxBufferLength: 30, backBufferLength: 30, ...(a.kind === "live" ? hlsConfig(liveBufRef.current.profileRef.current) : {}) });
        claimEngine(hlsRef, (old) => old.destroy(), h);
        h.on(H.Events.ERROR, (_e, data) => {
          if (data.fatal && hlsRef.current === h)
            void onLinkError(url, [data.type, data.details, data.response?.code, data.error?.message].filter((x) => x != null && x !== "").join(" "));
        });
        for (const event of [H.Events.MANIFEST_PARSED, H.Events.AUDIO_TRACKS_UPDATED, H.Events.AUDIO_TRACK_SWITCHED, H.Events.SUBTITLE_TRACKS_UPDATED, H.Events.SUBTITLE_TRACK_SWITCH]) h.on(event, refreshTracks);
        refreshTracks();
        h.loadSource(url);
        h.attachMedia(v);
      } else { v.src = url; refreshTracks(); }
      const mr = matchResumeRef.current;
      if (mr) {
        v.playbackRate = mr.playbackRate;
        v.volume = mr.volume;
        v.muted = mr.muted;
        if (mr.paused) {
          setPaused(true);
          return;
        }
      }
      v.play().catch(() => setPaused(true));
    },
    [onLinkError, refreshTracks],
  );

  /** `retry`: the second go after stopping a recording; keeps the pop-up up and turns a second refusal into the error. */
  const start = useCallback(async (retry = false, recovering = false): Promise<boolean> => {
    // A player chunk that failed to load (offline, stale deploy) is a retryable fault when recovering, else an error screen
    const loadFailed = (): boolean => {
      if (!alive.current || g !== gen.current) return false;
      debugEvent("iptv-player", "player load failed", { player: engineRef.current, format: fmtRef.current });
      if (recovering) dispatchRef.current({ t: "fault", now: Date.now(), pos: 0, canHls: isLive && fmtRef.current === "ts" });
      else setState({ kind: "error", text: "The player couldn't load. Check your connection and try again." });
      return false;
    };
    const g = recovering ? gen.current : beginExclusive(gen, () => window.clearTimeout(openTimer.current), teardown);
    if (!recovering) {
      // not a recovery: the machine starts over (nothing held until this start succeeds)
      recRef.current = { ...initialRecovery(isLive, fmtRef.current), conn: "closed", offline: recRef.current.offline };
      setRec(recRef.current);
    }
    if (!retry && !recovering) setState({ kind: "loading" });
    if (!retry) attemptStarted.current = Date.now();
    await sharedSubSyncGate.wait();
    if (!alive.current || g !== gen.current) return false;
    try {
      if (isLive && fmtRef.current === "ts" && !(await loadMpegts()).default.getFeatureList().mseLivePlayback) fmtRef.current = "m3u8";
    } catch {
      return loadFailed();
    }
    // Every reopen (Try again, Retry now, recovery) resumes from the held position, not from 0 / the first start's seek
    if (!isLive) { const at = resumeFrom(heldPos.current, seekTo.current); if (at > 0) seekTo.current = at; }
    const a = await play(playQuery(target, iptvDevice(), fmtRef.current, false, target.vod || target.episode ? seekTo.current : 0, repackage.current));
    if (!alive.current || g !== gen.current) return false;
    if (a.status === 200 && a.data?.url) {
      // A remuxed title began at startAt (the resume point or the seek that reloaded it): nothing left to seek to
      const off = remuxOffset(a.data);
      const rm = a.data.remux ? { off, len: Math.max(0, Math.floor(a.data.duration ?? 0)) } : null;
      remuxRef.current = rm;
      setRemux(rm);
      if (rm) seekTo.current = 0;
      if (!recovering) {
        recRef.current = { ...initialRecovery(isLive, fmtRef.current), offline: recRef.current.offline };
        setRec(recRef.current);
      }
      setAnswer(a.data);
      setState({ kind: "playing" });
      if (iptvSubTarget(target)) {
        subSession.setTarget(target);
        void subSession.restoreFromPlay(a.data.subtitle);
      }
      // Every (re)attach can be a new engine with default tracks: let the language prefs pick again on its fresh lists
      autoTracks.current.done = false;
      reapply.current = { audio: !!manualPick.current.audio, subtitle: !!manualPick.current.subtitle };
      setAudioChoices([]);
      setSubtitleChoices([]);
      try {
        await attach(a.data);
      } catch {
        return loadFailed();
      }
      return true;
    }
    const what = linkFailure(a.status, a.data?.code);
    debugEvent("iptv-player", "terminal failure", { errorClass: what, status: a.status, player: engineRef.current, format: fmtRef.current });
    if (recovering) {
      if (what !== "full" && isRetryable(a.status, a.data?.code) && !stopsAutoRetry(loginNow())) {
        dispatchRef.current({ t: "fault", now: Date.now(), pos: 0, canHls: isLive && fmtRef.current === "ts" });
        return false;
      }
      const perm = what === "full" ? null : permanentReason(a.status, a.data?.code);
      if (perm) {
        dispatchRef.current({ t: "fatal", reason: perm });
        return false;
      }
      if (what === "full") {
        dispatchRef.current({ t: "busy" });
        if (recRef.current.phase !== "blocked") return false; // one delayed retry scheduled
      } else dispatchRef.current({ t: "blocked" });
    }
    // a second "every connection is in use" after stopping another stream stays the busy message (not an error: a kick-off
    // target would read that as "catch-up isn't working")
    if (retry && what === "full") setState({ kind: "full", text: a.data?.error ?? "Every connection to this provider is in use.", connection: a.data?.connection });
    else if (retry) setState({ kind: "error", text: a.data?.error ?? (failureMessage(a.status)) });
    else if (what === "full") {
      const b = parseBlocker(a.data);
      // Only a blocker we can say something useful about gets the pop-up; older servers keep today's message
      const popup = b && (canStop(b) || (b.kind === "viewer" && (b.title || b.channel))) ? b : undefined;
      setState({ kind: "full", text: a.data?.error ?? "Every connection to this provider is in use.", connection: a.data?.connection, blocker: popup });
    } else setState({ kind: "error", text: failureText(a.data?.code, a.data?.error ?? (failureMessage(a.status))), code: a.data?.code });
    return false;
  }, [target, isLive, attach]);

  // After a recovery reconnect: put the user's manual pick back once the new engine reports its tracks (state-only, no I/O)
  useEffect(() => {
    const r = reapply.current;
    const p = manualPick.current;
    if (r.audio && p.audio && audioChoices.length) {
      r.audio = false;
      const i = matchPick(audioChoices, p.audio);
      if (i != null && !audioChoices.find((t) => t.index === i)?.active) selectAudio(i);
    }
    if (r.subtitle && p.subtitle) {
      // Wait for subtitle tracks so late-arriving default-on tracks never slip past a remembered Off pick
      if (p.subtitle.off) { if (!subtitleChoices.length) return; r.subtitle = false; if (!subtitleOff) selectSubtitle(-1); }
      else if (subtitleChoices.length) {
        r.subtitle = false;
        const i = matchPick(subtitleChoices, p.subtitle);
        if (i != null && !(subtitleChoices.find((t) => t.index === i)?.active && !subtitleOff)) selectSubtitle(i);
      }
    }
    if (resolveEmbeddedSubtitle({ externalActive: subSession.snapshot.active, holdsSubtitles: subSession.holdsSubtitles, embeddedShowing: !subtitleOff }) === -1) selectSubtitle(-1);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [audioChoices, subtitleChoices, subtitleOff, subSnap.active]);

  useEffect(() => {
    const a = autoTracks.current;
    if (a.done || a.manual || !langPrefs || !audioChoices.length) return;
    const apply = () => {
      if (a.done || a.manual) return;
      a.done = true;
      const alwaysSubs = getAlwaysSubs(getSession()?.userId ?? "");
      if (!langPrefs.audioLangs.length && !alwaysSubs) return;
      const r = pickIptvTracks(audioChoicesRef.current, subtitleChoicesRef.current, { ...langPrefs, alwaysSubs });
      if (r.audio != null) selectAudio(r.audio);
      const sub = resolveEmbeddedSubtitle({ externalActive: subSession.snapshot.active, holdsSubtitles: subSession.holdsSubtitles, embeddedShowing: !subtitleOffRef.current, autoPick: r.subtitle });
      if (sub != null) selectSubtitle(sub);
    };
    // Latch once audio and text track lists are both there; text tracks can appear late, so wait up to 3 s for them
    if (subtitleChoices.length) { apply(); return; }
    const t = window.setTimeout(apply, 3000);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [audioChoices, subtitleChoices, langPrefs]);

  const subItemKey = subTarget?.item ?? null;
  const subSeriesKey = subTarget?.series ?? null;
  useEffect(() => {
    if (syncSession.snapshot.active) {
      autoMatchingRef.current = false;
      matchResumeRef.current = null;
      exactResumeRef.current = false;
      setHasFreezeFrame(false);
      void syncSession.abandon(false);
    }
    subSession.setTarget(target);
    setFindSubsOpen(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [subItemKey, subSeriesKey]);
  useEffect(() => () => {
    if (syncSession.snapshot.active) void syncSession.abandon(true);
    subSession.leave(true);
  }, [subSession, syncSession]);

  syncCloseRef.current = () => {
    const v = videoRef.current;
    const rm = remuxRef.current;
    const pt = reportPoint(progressFor(v?.currentTime ?? 0, rm?.off ?? 0, v?.duration ?? NaN, lenRef.current, !!rm), heldPos.current);
    const pos = pt.pos;
    const dur = pt.dur;
    // Capture last picture to canvas before clearing video src (falls back to black if unavailable or tainted).
    let captured = false;
    try {
      const c = freezeCanvasRef.current;
      if (c && v && v.videoWidth > 0 && v.videoHeight > 0) {
        c.width = v.videoWidth;
        c.height = v.videoHeight;
        const ctx = c.getContext("2d");
        if (ctx) {
          ctx.drawImage(v, 0, 0, c.width, c.height);
          captured = true;
        }
      }
    } catch {
      captured = false;
    }
    setHasFreezeFrame(captured);
    // Save watching progress before stopping (never marks watched).
    const key = progressKey(target);
    if (key && !channelId && !growRef.current && (dur > 0 || rm) && pos >= 5 && !reportBlocked(key, sentKey.current)) {
      void saveProgress(key, Math.floor(pos), Math.floor(dur), target.episode ? target.series : undefined);
    }
    const activeAudio = audioChoicesRef.current.find((c) => c.active);
    if (activeAudio) {
      autoTracks.current.manual = true;
      manualPick.current.audio = makePick(audioChoicesRef.current, activeAudio.index);
      reapply.current.audio = true;
    }
    matchResumeRef.current = {
      pos,
      paused: !!v?.paused,
      playbackRate: v?.playbackRate ?? 1,
      volume: v?.volume ?? 1,
      muted: !!v?.muted,
    };
    autoMatchingRef.current = true;
    exactResumeRef.current = true;
    heldPos.current = keepHold(heldPos.current, { pos, dur });
    seekTo.current = pos;
    window.clearTimeout(openTimer.current);
    gen.current++;
    finishBuffer();
    teardown();
  };

  syncReopenRef.current = async () => {
    autoMatchingRef.current = false;
    const mr = matchResumeRef.current;
    if (mr) {
      seekTo.current = mr.pos;
      exactResumeRef.current = true;
    }
    const ok = await startRef.current(false, false);
    if (!ok) {
      matchResumeRef.current = null;
      exactResumeRef.current = false;
      setHasFreezeFrame(false);
    }
  };

  useEffect(() => {
    alive.current = true;
    gen.current++;
    quietUntil.current = 0;
    playingSince.current = null;
    lastMove.current = Date.now();
    renewed.current = false;
    repackage.current = false;
    playedOnce.current = false;
    firstFrame.current = false;
    autoTracks.current = { done: false, manual: false };
    manualPick.current = {};
    reapply.current = { audio: false, subtitle: false };
    startRef.current = start;
    recRef.current = initialRecovery(isLive);
    setRec(recRef.current);
    void start();
    const onHide = () => {
      if (syncSession.snapshot.active) void syncSession.abandon(true);
      flushIptvPlayerLeave(subSession, { report, finishBuffer, teardown }, true);
    };
    window.addEventListener("pagehide", onHide);
    return () => {
      alive.current = false;
      gen.current++;
      window.clearTimeout(openTimer.current);
      window.clearTimeout(hiddenTimer.current);
      window.removeEventListener("pagehide", onHide);
      if (syncSession.snapshot.active) void syncSession.abandon(true);
      flushIptvPlayerLeave(subSession, { report, finishBuffer, teardown }, false);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [start]);

  // Native media track lists can be populated after metadata and change during playback.
  useEffect(() => {
    const v = videoRef.current as (HTMLVideoElement & { audioTracks?: EventTarget }) | null;
    if (!v) return;
    const update = () => { if (engineRef.current !== "mpegts" && (!hlsRef.current || subSession.snapshot.active)) refreshTracks(); };
    for (const list of [v.audioTracks, v.textTracks]) {
      list?.addEventListener("addtrack", update);
      list?.addEventListener("removetrack", update);
      list?.addEventListener("change", update);
    }
    return () => { for (const list of [v.audioTracks, v.textTracks]) {
      list?.removeEventListener("addtrack", update);
      list?.removeEventListener("removetrack", update);
      list?.removeEventListener("change", update);
    } };
  }, [refreshTracks]);

  // A recording's own times: its length when the file can't say, and whether it is still growing
  useEffect(() => {
    if (!target.recording) return;
    let on = true;
    void recordingById(target.recording).then((r) => {
      if (on && r)
        setMeta({ state: r.state, start: r.start, stop: r.stop, stopPadded: r.stopPadded, began: r.began, ended: r.ended, progressDuration: r.progress?.duration ?? null });
    });
    return () => {
      on = false;
    };
  }, [target.recording]);

  // Browser Back: the video is already gone when the page closes, so a channel's own place comes from the last tick
  const lastPlace = useRef<HeldPos | null>(null);
  useEffect(() => () => {
    if (lastPlace.current) keepPlace.current?.(lastPlace.current.pos, lastPlace.current.dur);
    lastPlace.current = null;
  }, [target, keepPlace]);

  // Progress for films, episodes and recordings (live has none)
  useEffect(() => {
    if (!progressKey(target)) return;
    const t = setInterval(() => report(), PROGRESS_MS);
    // A tab switched away from or closed at the browser level: up to 30 s of progress would be lost. Only a report: no teardown on a
    // mere tab switch (the player keeps going). Back within the app is an unmount, which neither event covers.
    const vis = () => { if (document.hidden) report(true); };
    document.addEventListener("visibilitychange", vis);
    return () => { clearInterval(t); document.removeEventListener("visibilitychange", vis); };
  }, [target, report]);

  // A renewed link may be needed later in a long live session (4 h expiry or server restart).
  useEffect(() => {
    if (state.kind !== "playing") return;
    const t = window.setTimeout(() => { renewed.current = false; }, 60_000);
    return () => window.clearTimeout(t);
  }, [state.kind, answer]);

  const blurHidden = () => {
    const ae = document.activeElement as HTMLElement | null;
    if (ae && ae.closest(".player-top, .player-bottom, .iptv-tracks-button, .player-track-trigger")) ae.blur();
  };
  const blurHiddenRef = useRef(blurHidden);
  blurHiddenRef.current = blurHidden;
  const poke = useCallback(() => {
    setControls(true);
    controlsRef.current = true;
    if (hideTimer.current) window.clearTimeout(hideTimer.current);
    if (!tracksOpenRef.current && !delayOpenRef.current && !findSubsRef.current) hideTimer.current = window.setTimeout(() => {
      controlsRef.current = false;
      setControls(false);
      // A focused (now invisible) control must not keep eating keys: hand the arrows back to the companion scheme
      blurHiddenRef.current();
    }, 3500);
  }, []);
  // The menu closing (any route: pick, Escape, replay, teardown) restarts the auto-hide timer
  useEffect(() => { if (!tracksOpen) poke(); }, [tracksOpen, poke]);
  // The delay popover closing restarts the timer too (it holds the controls while open)
  useEffect(() => { if (delayOpen) { if (hideTimer.current) window.clearTimeout(hideTimer.current); setControls(true); controlsRef.current = true; } else poke(); }, [delayOpen, poke]);
  useEffect(() => { if (findSubsOpen) { if (hideTimer.current) window.clearTimeout(hideTimer.current); setControls(true); controlsRef.current = true; } else poke(); }, [findSubsOpen, poke]);
  useEffect(() => {
    if (syncSnap.active) {
      wasSyncActiveRef.current = true;
      if (hideTimer.current) window.clearTimeout(hideTimer.current);
      cancelMatchBtnRef.current?.focus();
      return;
    }
    if (wasSyncActiveRef.current) {
      wasSyncActiveRef.current = false;
      poke();
      const targetBtn =
        document.querySelector<HTMLElement>(".iptv-tracks-button button") ??
        document.querySelector<HTMLElement>(".iptv-controls button");
      targetBtn?.focus();
    }
  }, [syncSnap.active, poke]);
  useEffect(() => {
    poke();
    return () => {
      if (hideTimer.current) window.clearTimeout(hideTimer.current);
    };
  }, [poke]);

  const backToLive = useCallback(() => {
    if (returned.current || !target.channel) return;
    returned.current = true;
    flashNote("Back to live");
    go(livePath(target.channel, title, extrasIn), true);
  }, [target.channel, title, extrasIn]);
  // From kick-off that never played (the server's 400 no_catchup, a dead link, the provider's empty archive): back to live with the
  // honest note, never an error screen or an endless spinner. Played and then ended: the ordinary "Back to live".
  const kickoffPlayed = useRef(false);
  // when this target began opening; not the attempt clock, which every recovery attempt restarts (a loop must not hide the failure).
  // Restarted while "every connection is in use" is up: the wait for a free one is not the archive's fault
  const kickoffSince = useRef(Date.now());
  const kickoffFail = useCallback((why: string, played = false) => {
    if (returned.current || !target.channel) return;
    returned.current = true;
    debugEvent("iptv-player", "catch-up failed, back to live", { why, played, channel: target.channel });
    flashNote(played ? CATCHUP_STOPPED_TEXT : CATCHUP_FAILED_TEXT);
    go(livePath(target.channel, title, extrasIn), true);
  }, [target.channel, title, extrasIn]);
  useEffect(() => {
    if (!kickoffRun.current) return;
    const check = () => {
      if (firstFrame.current) kickoffPlayed.current = true;
      const v = videoRef.current;
      const k = { state: state.kind, phase: recRef.current.phase, played: kickoffPlayed.current, sinceMs: Date.now() - kickoffSince.current, paused: !!v?.paused && state.kind === "playing" && recRef.current.phase === "playing" && linkRef.current != null, hidden: document.hidden };
      if (kickoffClockHeld(k)) kickoffSince.current = Date.now();
      if (kickoffFailed(k)) kickoffFail(`${k.state}/${k.phase}${k.played ? "" : " no picture"}`, k.played);
    };
    check();
    const t = setInterval(check, 1000);
    return () => clearInterval(t);
  }, [state.kind, rec.phase, kickoffFail]);
  useEffect(() => {
    if (!kickoffRun.current || state.kind !== "playing") return;
    // mpegts has no "ended": the stream finished loading and playback has stopped moving (a 0-byte catch-up "finishes" at once: failed)
    const t = setInterval(() => {
      if (firstFrame.current) kickoffPlayed.current = true;
      if (loadDone.current && Date.now() - lastMove.current >= 3000) {
        if (kickoffPlayed.current) backToLive();
        else kickoffFail("loaded, no picture");
      }
    }, 1000);
    return () => clearInterval(t);
  }, [state.kind, backToLive, kickoffFail]);
  useEffect(() => {
    if (state.kind !== "playing") return;
    lastMove.current = Date.now();
    const v = videoRef.current;
    let frameId = 0;
    let active = true;
    const onVisible = () => {
      if (document.hidden) return;
      lastMove.current = Date.now();
      stallReported.current = false;
    };
    document.addEventListener("visibilitychange", onVisible);
    if (v?.requestVideoFrameCallback) {
      let lastMedia = -1;
      const frame = (_now?: number, meta?: { mediaTime?: number }) => {
        if (!active) return;
        // Bookkeeping at most every ~250 ms of media time (the first frame always passes)
        const mt = meta?.mediaTime;
        if (mt != null && lastMedia >= 0 && Math.abs(mt - lastMedia) < 0.25 && Date.now() - lastMove.current < 1000) {
          frameId = v.requestVideoFrameCallback(frame);
          return;
        }
        if (mt != null) lastMedia = mt;
        lastMove.current = Date.now();
        stallReported.current = false;
        markMoving();
        if (!firstFrame.current) {
          firstFrame.current = true;
          debugEvent("iptv-player", "first frame", { elapsedMs: Date.now() - attemptStarted.current, player: engineRef.current, format: fmtRef.current }, "info");
        }
        finishBuffer();
        frameId = v.requestVideoFrameCallback(frame);
      };
      frameId = v.requestVideoFrameCallback(frame);
    }
    const t = setInterval(() => {
      if (autoMatchingRef.current) return;
      const v = videoRef.current;
      const now = Date.now();
      const thresh = isLive ? STALL_MS : VOD_STALL_MS;
      const r = recRef.current;
      // 20 s of continuous playback forgives earlier attempts
      if (r.phase !== "playing" || !v || v.paused || now - lastMove.current > 3000) playingSince.current = null;
      else if (playingSince.current == null) playingSince.current = now;
      else if (r.unstable && now - playingSince.current >= STABLE_MS) dispatchRef.current({ t: "stable" });
      // Remembered for next time: no picture for 15 s inside the first minute is a stall; a minute of continuous playing is a good play
      if (v && countsAsStall({ now, lastMove: lastMove.current, attemptStart: attemptStarted.current, paused: v.paused, hidden: document.hidden, offline: r.offline || !navigator.onLine, seeking: v.seeking, lastSeek: lastSeek.current })) outcome.fail("stall", v.currentTime);
      if (playingSince.current != null && now - playingSince.current >= 60_000) outcome.played((now - playingSince.current) / 1000);
      if (v && !v.seeking && !v.ended && shouldSurfaceLiveStall(now, lastMove.current, thresh, v.paused, document.hidden, quietUntil.current)) {
        const canHls = isLive && fmtRef.current === "ts";
        if (!stallReported.current) {
          stallReported.current = true;
          dispatchRef.current({ t: "stall", pos: curPos(), canHls });
          debugEvent("iptv-player", "stall detected", {
            player: engineRef.current,
            format: fmtRef.current,
            firstFrame: firstFrame.current,
            rebufferCount: rebufferCount.current,
            droppedFrames: v.getVideoPlaybackQuality?.().droppedVideoFrames ?? null,
          });
        }
        // Escalate in any recovery phase. VOD / catch-up: only when the element is not loading and nothing happened for VOD_IDLE_MS.
        const idleFor = isLive ? now - lastMove.current - thresh : Math.min(now - lastMove.current, now - lastNet.current);
        const need = isLive ? RECONNECT_AFTER_MS : v.readyState < 3 ? VOD_IDLE_MS : Infinity;
        if (r.phase !== "playing" && r.conn === "held" && idleFor >= need) dispatchRef.current({ t: "fault", now: Date.now(), pos: curPos(), canHls });
      }
    }, 1000);
    return () => { active = false; clearInterval(t); document.removeEventListener("visibilitychange", onVisible); if (frameId) v?.cancelVideoFrameCallback?.(frameId); };
  }, [isLive, state.kind, finishBuffer, markMoving, outcome]);
  const retryNow = () => {
    debugEvent("iptv-player", "manual retry", { player: engineRef.current, format: fmtRef.current, phase: recRef.current.phase }, "info");
    dispatchRef.current({ t: "retryNow", pos: curPos(), canHls: isLive && fmtRef.current === "ts", now: Date.now() });
  };
  const reportStall = () => {
    debugEvent("iptv-player", "user reported stall", { player: engineRef.current, format: fmtRef.current, firstFrame: firstFrame.current, rebufferCount: rebufferCount.current }, "info");
    void sendDebugReport();
    flashNote("Diagnostic report queued");
  };
  // Pre-game: before the real start a non-blocking card explains the holding screen; any key or tap brings it back after its 10 s
  const startsAt = isLive ? extras?.startsAt ?? null : null;
  const [nowS, setNowS] = useState(() => Date.now() / 1000);
  const [cardOn, setCardOn] = useState(true);
  const [others, setOthers] = useState(false);
  // Sheets (other channels) hold the controls like the track menu does
  useEffect(() => { if (others) { if (hideTimer.current) window.clearTimeout(hideTimer.current); setControls(true); controlsRef.current = true; } else poke(); }, [others, poke]);
  const started = useRef(false);
  useEffect(() => {
    if (!startsAt) return;
    const t = setInterval(() => {
      const n = Date.now() / 1000;
      setNowS(n);
      if (n >= startsAt) {
        // kicked off: one last render flips the pre-game state, then no more per-second root renders
        clearInterval(t);
        if (!started.current) {
          started.current = true;
          flashNote("Started");
        }
      }
    }, 1000);
    return () => clearInterval(t);
  }, [startsAt]);
  const preNow = isPre(startsAt, nowS);
  useEffect(() => {
    if (!preNow) return;
    let timer: number | undefined;
    const show = () => {
      setCardOn(true);
      window.clearTimeout(timer);
      timer = window.setTimeout(() => setCardOn(false), 10_000);
    };
    show();
    document.addEventListener("keydown", show);
    document.addEventListener("pointerdown", show);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("keydown", show);
      document.removeEventListener("pointerdown", show);
    };
  }, [preNow]);
  const sportPrefs = usePrefs({ defer: true }).prefs?.sport;
  const spoilers = !!sportPrefs?.spoilers;
  const live_ok = shouldShowLiveExtras(extras);
  // ---- Companion (T2.1): the Live drawer as a side panel, the scorebug pill, the spoiler delay. `drawer` = panel open.
  const [drawer, setDrawer] = useState(false);
  const [videoEl, setVideoEl] = useState<HTMLVideoElement | null>(null);
  useEffect(() => setVideoEl(videoRef.current), []);
  const revealClock = useRevealClock({ video: videoEl, channelKey: isLive ? target.channel ?? null : null, isLive, replay: !!extras?.replay });
  const delayChipShown = shouldShowLiveExtras(extras) && isLive && !!extras?.matchId && state.kind === "playing" && !revealClock.replay;
  useEffect(() => { if (!delayChipShown) setDelayOpen(false); }, [delayChipShown]);
  const panelAvail = live_ok && !!extras?.matchId;
  const liveNow = isLive && !extras?.replay;
  const { view: feed, source: feedSource } = useLiveFeed({ matchId: extras?.matchId, enabled: panelAvail && liveNow && state.kind === "playing", liveNow, spoilers, reveal: revealClock.reveal, noteMoment: revealClock.noteMoment });
  const blowout = feed.kind === "blowout";
  // ---- Catch me up (TV port): joining 10+ min late offers From kick-off / Catch me up / Live, with the score held back until one is
  // picked. "deciding" = waiting for the first live answer (score held); "done" = normal live info.
  // The kick-off: the link's, else the guide-detected fixture's (a channel opened from the guide carries none); catch me up only
  const catchStartsAt = extras?.startsAt ?? detected?.startsAt ?? null;
  const catchEligible = (x: LiveExtras | undefined, at: number | null): boolean =>
    !!(isLive && !x?.replay && x?.matchId && at && Date.now() / 1000 - at >= LATE_SEC && !wasOffered(x.matchId) && shouldShowLiveExtras(x));
  const [catchPhase, setCatchPhase] = useState<"deciding" | "choice" | "recap" | "done">(() => (catchEligible(extras, catchStartsAt) ? "deciding" : "done"));
  // A match found from the guide arrives after mount (useChannelMatch): it gets the same one offer, once
  const catchSeen = useRef(new Set<string>(extras?.matchId ? [extras.matchId] : []));
  useEffect(() => {
    const id = extras?.matchId;
    if (!id || catchSeen.current.has(id)) return;
    catchSeen.current.add(id);
    if (catchEligible(extras, catchStartsAt)) setCatchPhase("deciding");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [extras?.matchId]);
  const [catchCards, setCatchCards] = useState<CatchCard[]>([]);
  /** From kick-off as decided when the card opened: frozen, so the card cannot lose an option while it is up. */
  const [catchKick, setCatchKick] = useState(false);
  // ---- Full time (TV port): when the released state says the game is over, the score and what's next (the next game, else Pick for tonight)
  const [fullTime, setFullTime] = useState<{ score: { home: number; away: number } | null; next: FxItem | null } | null>(null);
  const fullTimeRef = useRef(false);
  fullTimeRef.current = !!fullTime;
  const ftShown = useRef(new Set<string>());
  const sportSheetOpen = useSportSheetOpen(); // the full-time card waits for an open scorecard / box score sheet
  const { data: fxData } = useFixtures(panelAvail && liveNow);
  const { prefs: ftPrefs } = usePrefs({ defer: true });
  useEffect(() => {
    const id = extras?.matchId;
    if (!id || feed.kind !== "final" || !panelAvail || !liveNow || revealClock.replay || sportSheetOpen || catchHoldRef.current || ftShown.current.has(id)) return;
    ftShown.current.add(id);
    const muted = ftPrefs?.sport.muted;
    const score = feed.score;
    if (drawer && openedBy.current.by !== "user") closePanel(false);
    // What's next from a fresh list (the one loaded when the player opened may be hours old); at most ~2.5 s, else what we have
    // not cancelled when a dep changes: the id is already marked shown, so this answer is the only card for this game
    // a refresh that fails (bad payload) still shows the card, from the list we have
    void Promise.race([refreshFixtures(true).catch(() => undefined), new Promise((r) => window.setTimeout(r, 2500))]).then(() => {
      const items = fixturesNow()?.items ?? fxData?.items ?? [];
      setFullTime({ score, next: nextGame(items, new Set([id]), Date.now() / 1000, ftPrefs?.sport.teamRefs ?? [], (f) => isMuted(f, muted)) });
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [feed.kind, extras?.matchId, panelAvail, liveNow, revealClock.replay, catchPhase, sportSheetOpen]);
  const catchHold = catchPhase !== "done";
  const catchHoldRef = useRef(catchHold);
  catchHoldRef.current = catchHold;
  useEffect(() => {
    if (catchPhase !== "deciding" || state.kind !== "playing" || !extras?.matchId) return;
    const id = extras.matchId;
    let settled = false;
    const decide = () => {
      if (settled) return;
      settled = true;
      const snap = feedSource.get();
      // the live answer's status, else the match record's (a finished game whose channel still airs the post-match show)
      // a "pre" fixture record may lag (or predate kick-off): only its "post" overrides the start time (TV: pre + started = in)
      const fxStatus = snap.fixture?.status === "post" ? "post" : null;
      const ask = offer({ live: liveNow, replay: revealClock.replay, status: snap.raw?.status ?? fxStatus, startsAt: catchStartsAt, nowSec: Date.now() / 1000 });
      // Decide what to offer before offering: the cards from the feed's full answers (newest + released), From kick-off only on
      // the server's flags. Only Live left = no card at all.
      const cs = ask ? catchCards_(snap.shown, snap.raw, revealClock.reveal) : [];
      const canKick = !!(isLive && extras?.kickoff && Date.now() / 1000 < extras.kickoff.stop);
      const show = ask && catchChoices(canKick, cs.length).length > 0;
      if (ask && !show) debugEvent("iptv-player", "catch-up not offered", { kickoff: canKick, cards: cs.length }, "info");
      if (ask) markOffered(id);
      setCatchCards(cs);
      setCatchKick(canKick);
      setCatchPhase(show ? "choice" : "done");
    };
    const off = feedSource.subscribe(() => {
      const st = feedSource.get().state;
      if (st !== "loading") decide();
    });
    if (feedSource.get().state !== "loading") decide();
    const t = window.setTimeout(decide, DECIDE_WAIT_MS);
    return () => {
      off();
      window.clearTimeout(t);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [catchPhase, state.kind, extras?.matchId, catchStartsAt, liveNow, revealClock.replay]);
  const openedBy = useRef<{ by: OpenReason; at: number; touched: boolean }>({ by: "user", at: 0, touched: false });
  const userClosedAt = useRef<number | null>(null);
  const openPanel = useCallback((by: OpenReason) => {
    if (catchHoldRef.current) return; // the score stays hidden until the late-join choice is made
    openedBy.current = { by, at: Date.now(), touched: by === "user" };
    setDrawer(true);
  }, []);
  const closePanel = useCallback((byUser = true) => {
    if (byUser) userClosedAt.current = Date.now();
    setDrawer(false);
  }, []);
  const closeDrawer = closePanel;
  const touchPanel = useCallback(() => { openedBy.current.touched = true; }, []);
  const phonePortrait = usePhonePortrait();
  const [rememberedMode, setRememberedMode] = useState<string | null>(() => { try { return localStorage.getItem(DROP_KEY); } catch { return null; } });
  const panelMode = panelModeFor(phonePortrait, rememberedMode);
  useDropWatch(videoEl, drawer && panelMode === "squeeze", () => setRememberedMode("overlay"));
  // Auto-open at breaks and for 6 s after a revealed key moment; tuck away again (never in replay, never just after the viewer closed it)
  const lastMomentN = useRef(0);
  useEffect(() => {
    if (!panelAvail || !liveNow) return;
    if (catchHoldRef.current || fullTimeRef.current || !autoOpenEnabled()) {
      lastMomentN.current = feed.momentN; // what happened while held is the recap's, not a reason to open now
      return;
    }
    const fresh = feed.momentN > lastMomentN.current; // a feed reset drops the count to 0: that is not news
    lastMomentN.current = feed.momentN;
    const by = autoOpenDecision({ nowMs: Date.now(), replay: revealClock.replay, panelOpen: drawer, userClosedAtMs: userClosedAt.current, kind: feed.kind, freshMoment: fresh });
    if (by) openPanel(by);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [feed, panelAvail, liveNow, revealClock.replay]);
  const feedKind = useRef(feed.kind);
  feedKind.current = feed.kind;
  useEffect(() => {
    if (!drawer || openedBy.current.by === "user") return;
    const t = window.setInterval(() => {
      const o = openedBy.current;
      if (autoCloseDecision({ nowMs: Date.now(), openedBy: o.by, openedAtMs: o.at, kind: feedKind.current, touched: o.touched, replay: revealClock.replay })) closePanel(false);
    }, 1000);
    return () => window.clearInterval(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [drawer]);
  const keyState = useRef({ avail: false, open: false, replay: false });
  keyState.current = { avail: panelAvail && isLive && !catchHold, open: drawer, replay: revealClock.replay };
  const navAt = useRef(0);
  useEffect(() => {
    const t = () => { navAt.current = Date.now(); };
    document.addEventListener("focusin", t);
    return () => document.removeEventListener("focusin", t);
  }, []);
  // Down with the controls idle: this match's "Other channels" (the same sheet and switch route as the pre-game card); nothing without alternates
  const nAlt = extras?.alternates?.length ?? 0;
  const othersRef = useRef({ open: false, n: 0 });
  othersRef.current = { open: others, n: nAlt };
  useEffect(() => { if (state.kind === "error") setOthers(false); }, [state.kind]); // the error screen has its own list
  const switchAlt = (i: number) => {
    const alts = extras!.alternates!;
    go(livePath(alts[i].id, alts[i].name, switchExtras(extras!, alts[i].id, { id: target.channel!, name: title })), true);
  };
  const flipAlerts = sportPrefs ? sportPrefs.flipAlerts : false;
  const { items: remItems, available: remAvailable } = useReminders();
  const remMatchId = guessedMatch ? undefined : extras?.matchId;
  const remId = extras?.eventKey || remMatchId ? findReminder(remItems, { key: extras?.eventKey, matchId: remMatchId })?.id ?? null : null;
  const [remBusy, setRemBusy] = useState(false);
  const toggleRemind = async () => {
    if (!startsAt || !extras?.eventKey || !target.channel) return;
    setRemBusy(true);
    const err =
      remId != null
        ? await removeReminder(remId)
        : await addReminderFor({ key: extras.eventKey, title, start: startsAt, stop: startsAt + 3 * 3600, channelId: target.channel, channelName: title, matchId: remMatchId });
    setRemBusy(false);
    flashNote(err ?? (remId != null ? "Reminder removed" : "We'll remind you before it starts"));
  };

  const kickoff = isLive && extras?.kickoff && Date.now() / 1000 < extras.kickoff.stop ? extras.kickoff : null;
  // The clock no longer re-renders this tree: a growing recording's length (it is derived from now) and the
  // "From kick-off" button's expiry each get one timed render instead
  const [, bump] = useState(0);
  const kickoffStop = isLive ? extras?.kickoff?.stop : undefined;
  useEffect(() => {
    if (kickoffStop == null) return;
    const ms = kickoffStop * 1000 - Date.now();
    if (ms <= 0) return;
    const t = window.setTimeout(() => bump((n) => n + 1), ms + 50);
    return () => window.clearTimeout(t);
  }, [kickoffStop]);

  const growing = !!answer?.growing || meta?.state === "recording";
  growRef.current = growing;
  const length = isLive ? 0 : remux ? remux.len : recordingLength(target.recording ? meta : null, Date.now() / 1000, duration);
  lenRef.current = length;
  const growingVod = growing && !isLive;
  useEffect(() => {
    if (!growingVod) return;
    const t = window.setInterval(() => bump((n) => n + 1), 1000);
    return () => window.clearInterval(t);
  }, [growingVod]);

  const togglePlay = () => {
    const v = videoRef.current;
    if (!v) return;
    if (liveBuf.cancelHold()) { setPaused(true); return; } // a live-buffer hold looks like playback: the press means pause
    if (v.paused) void v.play().catch(() => undefined);
    else v.pause();
  };
  const seekTo_ = (to: number) => {
    const v = videoRef.current;
    if (!v) return;
    heldPos.current = null; // a seek: the target is the position now
    // In-progress: only what is recorded so far (the buffer's end when the player knows it)
    const rm = remuxRef.current;
    if (rm) {
      // No byte ranges on a remux: inside what's buffered it's a plain move, else reload the stream from there
      const plan = planSeek(to, rm.off, rangesOf(v.buffered), rm.len);
      if (plan.kind === "local") { v.currentTime = plan.t; return; }
      seekTo.current = plan.start;
      const next = { ...rm, off: plan.start };
      remuxRef.current = next; // the clock shows the target straight away
      setRemux(next);
      teardown();
      heldPos.current = null; // a seek: the target is the position now
      void startRef.current();
      return;
    }
    const sk = v.seekable;
    const cap = growing && sk.length ? Math.min(length || Infinity, sk.end(sk.length - 1) + 1) : length;
    v.currentTime = clampSeek(to, cap, growing);
  };
  const seekBy = (d: number) => {
    const v = videoRef.current;
    if (v) seekTo_(curPos() + d);
  };
  const jumpLive = () => {
    const v = videoRef.current;
    if (!v) return;
    const sk = v.seekable;
    v.currentTime = sk.length ? Math.max(0, sk.end(sk.length - 1) - 1) : Math.max(0, length - 3);
    void v.play().catch(() => undefined);
  };
  const boxRef = useRef<HTMLDivElement>(null);
  const fs = useFullscreen(boxRef, videoRef);
  const fsRef = useRef(fs);
  fsRef.current = fs;
  const exit = () => {
    if (syncSession.snapshot.active) {
      void syncSession.abandon(false);
    } else {
      sendFinal(false); // before teardown: it resets the clock, and the unmount's report would save 0 / the remux offset
    }
    subSession.leave(false);
    teardown();
    back(channelId ? "/channels" : target.recording ? "/recordings" : "/livetv");
  };
  exitRef.current = exit;
  // A channel's film ended: whatever the clock says is on now (at its scheduled offset), through the same player route. Not when it
  // is the same film again, ended after seconds of a long one, or after too many hops lately: then back to the channels.
  const chained = useRef(false);
  const mountedAt = useRef(Date.now());
  // Off the clock (started from 0): `playedFrom` is where the "played enough" check counts from
  const [off, setOff] = useState(offSchedule);
  const playedFrom = useRef(resume);
  // "From start" on the engine already open: a seek to 0, no new connection. A film that cannot seek (no seekable range) is left alone.
  const fromStart = () => {
    const v = videoRef.current;
    if (!v || !channelId || !(length > 0)) return;
    const sk = v.seekable;
    if (!sk.length) return flashNote("This film can't be restarted here.");
    v.currentTime = sk.start(0);
    mountedAt.current = Date.now();
    playedFrom.current = 0;
    chained.current = false;
    setOff(true);
    if (v.paused) void v.play().catch(() => undefined);
  };
  const rejoinClock = () => {
    if (!channelId || !curId) return;
    void rejoinPlan(channelId, curId).then((r) => {
      if (!r || !alive.current) return;
      if (r.kind === "seek") {
        seekTo_(r.s);
        mountedAt.current = Date.now();
        playedFrom.current = r.s;
        setOff(false);
      } else {
        teardown(); // the existing teardown-then-open route: this player closes before the next one mounts
        go(r.path, true);
      }
    });
  };
  const nextOnChannel = () => {
    if (!channelId || chained.current) return;
    chained.current = true;
    void nextChannelPath(channelId, curId, (Date.now() - mountedAt.current) / 1000, playedFrom.current).then((path) => {
      if (!alive.current) return;
      if (path) {
        teardown();
        go(path, true);
      } else {
        flashNote("This channel can't carry on right now.");
        exit();
      }
    });
  };
  const touchClick = useRef(false);
  const lastTap = useRef<{ at: number; side: number } | null>(null);
  const tapTimer = useRef<number | null>(null);
  const [flash, setFlash] = useState<string | null>(null);
  const onVideoPointerUp = (e: React.PointerEvent<HTMLVideoElement>) => {
    if (e.pointerType === "mouse") return;
    touchClick.current = true;
    const rect = e.currentTarget.getBoundingClientRect();
    const side = e.clientX - rect.left < rect.width / 2 ? -1 : 1;
    const now = Date.now();
    const prev = lastTap.current;
    lastTap.current = { at: now, side };
    if (!isLive && prev && now - prev.at < 300 && prev.side === side) {
      if (tapTimer.current) window.clearTimeout(tapTimer.current);
      tapTimer.current = null;
      seekBy(10 * side);
      setFlash(`${side < 0 ? "−" : "+"}10 s`);
      window.setTimeout(() => setFlash(null), 600);
      return;
    }
    if (tapTimer.current) window.clearTimeout(tapTimer.current);
    // Judged at tap time: the compat mousemove a tap fires (onMouseMove → poke) lands before the timer
    const wasShown = controlsRef.current;
    tapTimer.current = window.setTimeout(() => {
      tapTimer.current = null;
      if (wasShown && !videoRef.current?.paused) { if (hideTimer.current) window.clearTimeout(hideTimer.current); controlsRef.current = false; setControls(false); blurHiddenRef.current(); }
      else poke();
    }, 300);
  };

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      const ov = iptvOverlayKey(e.key, { autoMatch: syncActiveRef.current, autoMatchCanCancel: syncSession.snapshot.canCancel, findSubs: findSubsRef.current, delay: delayOpenRef.current, tracks: tracksOpen, others: othersRef.current.open, panel: keyState.current.open });
      if (ov === "auto-match-cancel") { e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation(); syncSession.cancel(); return; }
      if (ov === "auto-match-exit") { e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation(); exitRef.current(); return; }
      if (ov === "auto-match-swallow") {
        if ((e.key === "Enter" || e.key === " " || e.key === "Spacebar") && document.activeElement === cancelMatchBtnRef.current) { e.stopPropagation(); return; }
        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();
        if (e.key === "Tab") cancelMatchBtnRef.current?.focus();
        return;
      }
      if (ov === "dialog") { poke(); return; }
      if (ov === "close-delay") { e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation(); setDelayOpen(false); document.querySelector<HTMLElement>(".delay-chip button")?.focus(); return; }
      if (ov === "close-tracks") { e.preventDefault(); e.stopPropagation(); setTracksOpen(false); return; }
      if (ov === "close-others") { e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation(); setOthers(false); return; }
      // Companion keys (T2.1): Back closes the panel first; with the controls idle Up = panel, Down = channels, Left/Right = panel tabs
      {
        const ae = document.activeElement as HTMLElement | null;
        const btn = ae?.tagName === "BUTTON";
        const inUse = tracksOpen || delayOpenRef.current || (btn && controlsRef.current && Date.now() - navAt.current < 4000);
        const act = panelKeyAction({ key: e.key, panelOpen: keyState.current.open, controlsInUse: inUse, available: keyState.current.avail, alternates: othersRef.current.n });
        if (act) {
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
          if (btn) ae!.blur();
          if (act === "close-panel") closePanel(true);
          else if (act === "toggle-panel") (keyState.current.open ? closePanel(true) : openPanel("user"));
          else if (act === "channels") {
            if (othersRef.current.n > 0) {
              if (othersRef.current.open) document.querySelector<HTMLElement>(".cp-others [data-nav]")?.focus();
              else setOthers(true);
            }
          }
          else {
            const tabs = Array.from(document.querySelectorAll<HTMLElement>(".cp-panel .bc-tab"));
            const at = tabs.findIndex((t) => t.getAttribute("aria-selected") === "true");
            tabs[stepTab(at < 0 ? 0 : at, tabs.length, act === "tab-next" ? 1 : -1)]?.click();
            touchPanel();
          }
          return;
        }
        // OK on the picture with the controls idle brings them up: focus moves to the Live button, then arrows navigate as usual
        if (isLive && !inUse && e.key === "Enter" && !btn) {
          // Never the Back arrow: a second OK would leave the player
          const first =
            document.querySelector<HTMLElement>(".player-top [data-live-toggle]") ??
            document.querySelector<HTMLElement>('.player-top button[aria-label$="ullscreen"]') ??
            document.querySelector<HTMLElement>(".iptv-tracks-button button[aria-haspopup]") ??
            Array.from(document.querySelectorAll<HTMLElement>(".player-top [data-nav]")).find((el) => el !== document.querySelector(".player-top")?.firstElementChild && !el.closest(".player-top > :first-child"));
          if (first) { e.preventDefault(); e.stopPropagation(); poke(); first.focus(); navAt.current = Date.now(); return; }
        }
      }
      if ((e.key === "Escape" || e.key === "Backspace") && fsRef.current.exitIfFullscreen()) { e.preventDefault(); e.stopPropagation(); return; }
      if (isFullscreenKey(e, /^(TEXTAREA|SELECT)$/.test((e.target as HTMLElement | null)?.tagName ?? "") || ((e.target as HTMLElement | null)?.tagName === "INPUT" && (e.target as HTMLInputElement).type !== "range") || !!(e.target as HTMLElement | null)?.isContentEditable)) {
        e.preventDefault();
        e.stopPropagation();
        fsRef.current.toggle();
        return;
      }
      if (e.key === "Escape" || e.key === "Backspace") {
        e.preventDefault();
        e.stopPropagation();
        exit();
        return;
      }
      const onButton = (document.activeElement as HTMLElement | null)?.tagName === "BUTTON";
      if (tracksOpen && onButton) return;
      if (tracksOpen && [" ", "k", "Enter", "ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "j", "l", "PageDown", "PageUp"].includes(e.key)) {
        e.preventDefault();
        return;
      }
      poke();
      if (isLive) return;
      let handled = true;
      switch (e.key) {
        case " ":
        case "k":
        case "MediaPlayPause":
          togglePlay();
          break;
        case "Enter":
          // On a focused control Enter is that control's click; elsewhere (D-pad OK on the picture) it plays / pauses
          if (onButton) handled = false;
          else togglePlay();
          break;
        case "ArrowLeft":
          seekBy(-10);
          break;
        case "ArrowRight":
          seekBy(10);
          break;
        case "j":
        case "PageDown":
        case "MediaRewind":
          seekBy(-30);
          break;
        case "l":
        case "PageUp":
        case "MediaFastForward":
          seekBy(30);
          break;
        default:
          handled = false;
      }
      if (handled) {
        e.preventDefault();
        e.stopPropagation();
      }
    };
    document.addEventListener("keydown", onKey, true);
    return () => document.removeEventListener("keydown", onKey, true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isLive, controls, length, growing, tracksOpen]);

  // Where to start: the resume point (or, after a renewed link / auto-match, where playback stopped), once the player can take a seek
  const applyResume = (v: HTMLVideoElement) => {
    const mr = matchResumeRef.current;
    if (mr) {
      v.playbackRate = mr.playbackRate;
      v.volume = mr.volume;
      v.muted = mr.muted;
    }
    const at = seekTo.current;
    if (!(at > 0) || isLive) return;
    if (v.readyState < 1) return;
    const total = isFinite(v.duration) && v.duration > 0 ? v.duration : lenRef.current;
    const exact = exactResumeRef.current;
    seekTo.current = 0;
    exactResumeRef.current = false;
    if (exact) {
      v.currentTime = total > 1 ? Math.min(at, total - 0.5) : at;
    } else if (!total || at < total - 30) {
      v.currentTime = at;
    }
  };
  const seekable = !isLive && length > 0;
  // Chapters + Skip intro / recap / credits (TV parity §5): films and episodes only, on the title's timeline
  const chapters = useIptvChapters(target, !!(target.vod || target.episode));
  const chapterMarks = useMemo(() => iptvChapterMarks(chapters?.chapters, length), [chapters, length]);
  // The last progress report for this mount, read BEFORE teardown resets the clock (a report after it reads 0 or the remux offset), then
  // every later report for this episode is blocked. [credits]: the press on the credits button (watched at full length only when the
  // credits start late enough, else the real position). Live / channels / growing recordings save nothing (same guards as report()).
  // Returns whether that report marked the episode watched: the end signal follows the same decision (a mid-episode credits marker is not "finished").
  const sendFinal = (credits: boolean): boolean => {
    const key = progressKey(target);
    const v = videoRef.current;
    const rm = remuxRef.current;
    const { pos, dur } = reportPoint(progressFor(v?.currentTime ?? 0, rm?.off ?? 0, v?.duration ?? NaN, lenRef.current, !!rm), heldPos.current);
    const f = finalProgress({ key, pos, dur, creditsStart: credits ? creditsStartAt(chapters?.skip, pos) : null, skip: growRef.current || !!channelId || !(dur > 0 || rm) });
    if (channelId && !reportBlocked(key, sentKey.current)) keepPlace.current?.(pos, dur); // the last word on the channel's own place
    lastPlace.current = null; // nor may the page's closing write an older one over it
    if (key && f) void saveProgress(key, f.pos, f.dur, target.episode ? target.series : undefined, f.played || undefined);
    sentKey.current = key;
    return endedWatched(f);
  };
  // Credits on an episode with a next one: the button plays it. A press only; nothing here advances by itself (one provider connection)
  const nextEpPath = useIptvNextPath(target, chapters?.skip, !channelId);
  const fmt = clockText;

  return (
    <div
      ref={boxRef}
      style={subVars as CSSProperties} data-sub-bg={subPrefs.background} className={`player iptv-player${controls || others || paused || state.kind !== "playing" || tracksOpen || delayOpen ? " show" : ""}`}
      onMouseMove={poke}
      onClick={(e) => {
        if ((e.target as HTMLElement).closest(".cp-panel, .live-drawer, .cp-bug, .delay-chip")) return;
        if (touchClick.current) touchClick.current = false;
        else poke();
      }}
    >
      <div className={`cp-stage ${panelMode}${drawer ? " open" : ""}`}>
      <div className="cp-video">
      <video
        ref={videoRef}
        className="player-video"
        playsInline
        onClick={() => !isLive && !touchClick.current && togglePlay()}
        onDoubleClick={() => { if (window.matchMedia("(pointer: fine)").matches) fs.toggle(); }}
        onPointerUp={onVideoPointerUp}
        onPlay={() => setPaused(false)}
        onEnded={() => {
          if (autoMatchingRef.current) return;
          const act = endedAction({ live: isLive, kickoff: kickoffRun.current, personalChannel: !!channelId, growing: growRef.current });
          if (act === "recover") {
            // Plain live stream closed cleanly: reopen via recovery, never mark it watched to the end
            if (!linkRef.current) return;
            debugEvent("iptv-player", "live stream ended", { player: engineRef.current, format: fmtRef.current }, "info");
            dispatchRef.current({ t: "fault", now: Date.now(), pos: curPos(), canHls: isLive && fmtRef.current === "ts" });
            return;
          }
          watch.end(true);
          if (act === "kickoff") { if (kickoffPlayed.current || firstFrame.current) backToLive(); else kickoffFail("ended, no picture"); }
          else if (act === "next") {
            // Played to its end: its place on the channel goes, however long ago the last report was
            keepPlace.current?.(0, 0, true);
            lastPlace.current = null;
            sentKey.current = progressKey(target);
            nextOnChannel();
          }
        }}
        onPause={() => { if (!autoMatchingRef.current && !liveBuf.handlePause() && linkRef.current) setPaused(true); }}
        onTimeUpdate={(e) => {
          watch.tick(toTimeline(e.currentTarget.currentTime, remuxRef.current?.off ?? 0));
          heldPos.current = heldAfterTick(heldPos.current, curPosOf(e.currentTarget));
          if (channelId && !heldPos.current && linkRef.current && !reportBlocked(progressKey(target), sentKey.current)) {
            const rm = remuxRef.current;
            lastPlace.current = progressFor(e.currentTarget.currentTime, rm?.off ?? 0, e.currentTarget.duration, lenRef.current, !!rm);
          }
          if (Math.abs(e.currentTarget.currentTime - lastTime.current) > 0.05) {
            stallReported.current = false;
            if (!isLive || !e.currentTarget.requestVideoFrameCallback) {
              lastMove.current = Date.now();
              markMoving();
            }
            if (!firstFrame.current && e.currentTarget.videoWidth > 0 && (!isLive || !e.currentTarget.requestVideoFrameCallback)) {
              firstFrame.current = true;
              debugEvent("iptv-player", "first frame", { elapsedMs: Date.now() - attemptStarted.current, player: engineRef.current, format: fmtRef.current }, "info");
            }
            finishBuffer();
          }
          lastTime.current = e.currentTarget.currentTime;
          const r = replayRef.current;
          if (r && replayDone(r, e.currentTarget.currentTime)) { replayRef.current = null; selectSubtitle(r.restore); }
        }}
        onDurationChange={(e) => { if (!remuxRef.current) setDuration(isFinite(e.currentTarget.duration) ? e.currentTarget.duration : 0); }}
        onLoadedMetadata={(e) => { applyResume(e.currentTarget); refreshTracks(); }}
        onCanPlay={(e) => applyResume(e.currentTarget)}
        onWaiting={() => { if (firstFrame.current && rebufferStarted.current == null) { rebufferStarted.current = Date.now(); rebufferCount.current++; liveBuf.noteRebuffer(); debugEvent("iptv-player", "rebuffer started", { count: rebufferCount.current, player: engineRef.current, format: fmtRef.current }, "info"); } }}
        onPlaying={() => { setPaused(false); setHasFreezeFrame(false); matchResumeRef.current = null; finishBuffer(); }}
        onProgress={() => { lastNet.current = Date.now(); }}
        onSeeking={() => { lastNet.current = lastSeek.current = Date.now(); }}
        onSeeked={() => {
          watch.seeked();
          lastNet.current = lastSeek.current = Date.now();
          if (matchResumeRef.current?.paused) {
            setHasFreezeFrame(false);
            matchResumeRef.current = null;
          }
        }}
        onLoadedData={() => {
          lastNet.current = Date.now();
          if (!autoMatchingRef.current && matchResumeRef.current?.paused) {
            setHasFreezeFrame(false);
            if (seekTo.current <= 0) matchResumeRef.current = null;
          }
        }}
        onError={(e) => !autoMatchingRef.current && linkRef.current && !tsRef.current && !hlsRef.current && void onLinkError(linkRef.current, `MediaError ${e.currentTarget.error?.code ?? ""} ${e.currentTarget.error?.message ?? ""}`.trim())}
      />
      <canvas ref={freezeCanvasRef} className={`iptv-automatch-frame${hasFreezeFrame ? " visible" : ""}`} aria-hidden="true" />
      {subTarget && subSnap.active && subSnap.track && subSnap.track.cues.length > 0 && !syncSnap.active && (
        <SubtitleOverlay videoRef={videoRef} cues={subSnap.track.cues} delay={subSnap.delay} timeOffset={remux?.off ?? 0} />
      )}
      {panelAvail && liveNow && !revealClock.replay && !catchHold && <Scorebug view={feed} panelOpen={drawer} />}
      </div>
      {panelAvail && extras?.matchId && (
        <Panel open={drawer && !catchHold} mode={panelMode} matchId={extras.matchId} liveNow={liveNow} spoilers={spoilers} reveal={revealClock.reveal} source={liveNow ? feedSource : undefined} replay={revealClock.replay} onClose={closeDrawer} onTouch={touchPanel} hint={guessedMatch ? "Match detected from the guide" : undefined} />
      )}
      </div>
      {/* not tied to "playing": a format switch or reconnect must not drop the card while the score is still held */}
      {catchPhase === "choice" && catchStartsAt && (
        <CatchUpChoice
          fixture={feedSource.get().fixture}
          joining={joiningLine(catchStartsAt, Date.now() / 1000)}
          canKickOff={catchKick}
          plays={catchCards.length}
          onChoose={(c) => {
            const ko = extras?.kickoff;
            if (c === "kickoff" && catchKick && ko) {
              // the hold stays until the route change unmounts this player (no frame with the live score)
              go(`${targetPath({ channel: target.channel, start: ko.start, stop: ko.stop })}&t=${encodeURIComponent(title)}${liveExtrasQuery(extrasIn)}`, true);
            } else if (c === "catchup") {
              // fresh cards when the feed has as many by now, else the ones the card was offered with (never an empty recap)
              const f = feedSource.get();
              const cs = catchCards_(f.shown, f.raw, revealClock.reveal);
              if (cs.length >= catchCards.length) setCatchCards(cs);
              setCatchPhase(cs.length || catchCards.length ? "recap" : "done");
            } else setCatchPhase("done");
          }}
        />
      )}
      {fullTime && state.kind === "playing" && (
        <FullTimeCard
          fixture={feedSource.get().fixture}
          score={fullTime.score}
          next={fullTime.next ? fxTitle(fullTime.next) : null}
          nextLine={fullTime.next ? nextLine(fullTime.next, Date.now() / 1000) : null}
          onClose={() => setFullTime(null)}
          onNext={() => {
            const g = fullTime.next;
            setFullTime(null);
            const c = g ? pickChannel(g, Date.now() / 1000).channel : null;
            if (g && c) go(livePath(c.id, fxTitle(g), { matchId: g.matchId ?? g.fid, alternates: g.channels.filter((x) => x.id !== c.id).map((x) => ({ id: x.id, name: x.name })) }), true);
            else go("/tonight");
          }}
        />
      )}
      {catchPhase === "recap" && catchCards.length > 0 && <CatchUpRecap fixture={feedSource.get().fixture} cards={catchCards} onDone={() => setCatchPhase("done")} />}
      {state.kind === "loading" && !syncSnap.active && <div className="spinner" role="status" aria-label={retrying ? "Retrying stream" : "Connecting to stream"} />}
      {state.kind === "full" && state.blocker && <StreamBusy blocker={state.blocker} onRetry={() => start(true)} onClose={exit} />}
      {(state.kind === "error" || (state.kind === "full" && !state.blocker)) && (
        <div className="player-error">
          <LoadError inline title="Couldn't play this" message={state.kind === "error" && explainsFailure(login, state.code) ? cardText(login).message : state.text} onRetry={state.kind === "full" || state.kind === "error" ? () => void start() : undefined} onBack={exit}>
            {state.kind === "full" && state.connection?.active?.length ? (
              <ul className="iptv-holders">
                {state.connection.active.map((h, i) => (
                  <li key={i}>
                    {h.kind === "recording" ? "Recording" : "Watching"} {h.label ?? ""}
                    {h.userName || h.user ? ` · ${h.userName ?? h.user}` : ""}
                  </li>
                ))}
              </ul>
            ) : null}
            {isLive && state.kind === "error" && nAlt > 0 && (
              <div className="buttons others-list">
                {extras!.alternates!.map((a, i) => (
                  <button key={a.id} className="btn small" data-nav onClick={() => switchAlt(i)}>
                    {a.name} <FailNote id={a.id} />
                  </button>
                ))}
              </div>
            )}
          </LoadError>
        </div>
      )}
      <PlayerNote />
      <div className="player-top">
        <BackArrow onClick={exit} />
        <span className="player-title">{title}</span>
        {isLive && state.kind === "playing" && (extras?.replay ? <span className="iptv-live-pill replay">Replay</span> : <span className="iptv-live-pill">Live</span>)}
        {live_ok && isLive && <MatchInfoButton id={extras?.matchId} />}
        {live_ok && <FantasyChip matchId={guessedMatch ? undefined : extras?.matchId} active={isLive && !extras?.replay && state.kind === "playing" && !catchHold} reveal={revealClock.reveal} replay={revealClock.replay} />}
        {live_ok && isLive && extras?.matchId && state.kind === "playing" && <DelayChip delaySec={revealClock.delaySec} replay={revealClock.replay} open={delayOpen} onOpenChange={setDelayOpen} onSet={(n) => flashNote(`Delay set to ${revealClock.setDelay(n)} s`)} canCalibrate={revealClock.canCalibrate()} onCalibrate={() => flashNote(calibrateMessage(revealClock.calibrate()))} />}
        {live_ok && extras?.matchId && state.kind === "playing" && (
          <button className="btn small" data-nav data-live-toggle aria-expanded={drawer} onClick={() => (drawer ? closePanel(true) : openPanel("user"))}>
            Companion
          </button>
        )}
        {kickoff && state.kind === "playing" && (
          <button className="btn small" data-nav onClick={() => go(`${targetPath({ channel: target.channel, start: kickoff.start, stop: kickoff.stop })}&t=${encodeURIComponent(title)}${liveExtrasQuery(extrasIn)}`, true)}>
            From kick-off
          </button>
        )}
        {isLive && nAlt > 0 && !preNow && (state.kind === "playing" || state.kind === "loading") && (
          <button className="btn small others-button" data-nav aria-expanded={others} onClick={() => setOthers((v) => !v)}>
            Other channels
          </button>
        )}
        {target.recording && meta?.state !== "recording" && <RecordingDelete id={String(target.recording)} />}
        <div className="iptv-top-end">
          {state.kind === "playing" && !copy && !syncSnap.active && <TrackMenu
            open={tracksOpen}
            onOpenChange={onTracksOpenChange}
            audio={audioChoices.map((c) => ({ id: String(c.index), label: audioOptionLabel(c.label), active: c.active }))}
            subtitles={[
              ...subtitleChoices.map((c) => ({ id: String(c.index), label: c.label, active: !subSnap.active && c.active })),
              ...(subTarget && subSnap.track ? [{ id: `ext:${subSnap.track.subId}`, label: extMenuLabel(subSnap.track), detail: subSnap.track.label || undefined, active: subSnap.active }] : []),
            ]}
            subtitlesOff={!subSnap.active && subtitleOff}
            audioEmptyNote={remux ? "Audio was converted for this browser. Built-in subtitles aren't available with converted audio." : "No other audio to choose"}
            onPickAudio={(v) => { autoTracks.current.manual = true; manualPick.current.audio = makePick(audioChoices, Number(v)); selectAudio(Number(v)); }}
            onPickSubtitle={(v) => {
              autoTracks.current.manual = true;
              reapply.current.subtitle = false;
              replayRef.current = null;
              manualPick.current.subtitle = applyIptvSubtitlePick(v, subtitleChoices, subSession, selectSubtitle);
            }}
            unavailable={playerEngine === "mpegts" ? {
              note: "This stream format can’t expose track controls.",
              action: isLive ? { label: "Switch to HLS and choose tracks", run: () => { fmtRef.current = "m3u8"; setTracksOpen(false); setState({ kind: "loading" }); teardown(); void start(); } } : undefined,
            } : undefined}
            prefs={subPrefs}
            onPrefs={setSubPrefs}
            liveBuffer={isLive && !extras?.replay ? { mode: liveBuf.mode, effective: liveBuf.effective, onPick: liveBuf.setMode } : undefined}
            replay={playerEngine !== "mpegts" && subtitleChoices.length ? { disabled: () => replayTarget(videoRef.current?.currentTime ?? 0, seekableStart()) == null, run: replayCaptions } : undefined}
            getSubtitles={subTarget && !subSnap.unavailable ? () => void subSession.quickGet(defaultSearchLanguage(langPrefs?.subtitleLangs)) : undefined}
            getSubtitlesBusy={subSnap.busy}
            findSubtitles={subTarget && !subSnap.unavailable ? () => setFindSubsOpen(true) : undefined}
            timing={subTarget && subSnap.active ? {
              canMatch: canOfferAutoMatch({
                target,
                subActive: subSnap.active,
                subId: subSnap.track?.subId,
                subsUnavailable: subSnap.unavailable,
                syncUnavailable: syncSnap.unavailable,
                inPip: inBrowserPip || (typeof document !== "undefined" && Boolean(document.pictureInPictureElement)),
              }),
              matchHint: AUTO_MATCH_ROW_HINT,
              closeOnMatch: true,
              onMatch: () => {
                if (!subSnap.track) return;
                void syncSession.start({
                  target,
                  subId: subSnap.track.subId,
                  positionMs: Math.round(curPos() * 1000),
                  direct: !!answerRef.current?.direct,
                });
              },
              nudge: subSnap.delay,
              onNudge: (dir) => subSession.nudge(dir),
            } : undefined}
            extra={subTarget && subSnap.active ? (
              <button type="button" role="menuitem" data-track-item data-nav className="btn small" onClick={() => subSession.resetDelay()}>
                Reset delay ({subSnap.delay.toFixed(1)} s)
              </button>
            ) : undefined}
            barClassName="iptv-tracks-button"
            onActivity={poke}
          />}
          <button className="btn small" data-nav aria-pressed={fs.active} aria-label={fs.active ? "Exit fullscreen" : "Fullscreen"} onClick={fs.toggle}>
            {fs.active ? "Exit fullscreen" : "Fullscreen"}
          </button>
        </div>
      </div>
      {syncSnap.active && (
        <div
          className="iptv-automatch-backdrop"
          role="dialog"
          aria-modal="true"
          aria-labelledby="iptv-automatch-title"
          aria-describedby="iptv-automatch-eta"
          onClick={(e) => e.stopPropagation()}
        >
          <div className="iptv-automatch-panel">
            <h2 id="iptv-automatch-title" className="iptv-automatch-title">
              {AUTO_MATCH_PANEL_TITLE}
            </h2>
            <progress
              className="iptv-automatch-progress"
              aria-label="Auto-match progress"
              max={100}
              value={Math.max(4, Math.round(syncSnap.progress * 100))}
            />
            <p id="iptv-automatch-eta" className="iptv-automatch-eta" role="status" aria-live="polite">
              {syncSnap.etaText}
            </p>
            <div className="iptv-automatch-actions">
              <button
                ref={cancelMatchBtnRef}
                type="button"
                className="btn primary"
                data-nav
                data-autofocus
                disabled={!syncSnap.canCancel}
                onClick={() => syncSession.cancel()}
              >
                {syncSnap.cancelling ? "Cancelling..." : "Cancel"}
              </button>
            </div>
          </div>
        </div>
      )}
      {findSubsOpen && subTarget && (
        <SubtitleSearchDialog
          itemId={subTarget.item}
          title={title}
          subtitleLangs={langPrefs?.subtitleLangs}
          where="player"
          backend={subBackend}
          onClose={() => setFindSubsOpen(false)}
        />
      )}
      {flash && <div className="seek-flash iptv-flash">{flash}</div>}
      {liveBuf.holding && <div className="iptv-buffer-toast" role="status" aria-live="polite">Buffering…</div>}
      {liveBuf.toast && !liveBuf.holding && <div className="iptv-buffer-toast" role="status" aria-live="polite">{liveBuf.toast}</div>}
      {live_ok && <FantasyAlerts matchId={guessedMatch ? undefined : extras?.matchId} active={isLive && !extras?.replay && state.kind === "playing" && !catchHold} reveal={revealClock.reveal} replay={revealClock.replay} blowout={blowout} />}
      {live_ok && <FlipAlerts matchId={guessedMatch ? undefined : extras?.matchId} active={isLive && !extras?.replay && flipAlerts && state.kind === "playing" && !catchHold} drawerOpen={drawer} reveal={revealClock.reveal} replay={revealClock.replay} blowout={blowout} source={liveNow ? feedSource : undefined} />}
      {preNow && startsAt && cardOn && state.kind !== "error" && (
        <div className="pregame-card" role="status">
          <span>{preGameCard(startsAt, nowS)}</span>
          <div className="buttons">
            {remAvailable && extras?.eventKey && (
              <button className="btn small" data-nav aria-pressed={remId != null} disabled={remBusy} onClick={() => void toggleRemind()}>
                {remId != null ? "Reminder set ✓" : "Remind me"}
              </button>
            )}
            {(extras?.alternates?.length ?? 0) > 0 && (
              <button className="btn small" data-nav aria-expanded={others} onClick={() => setOthers((v) => !v)}>
                Other channels
              </button>
            )}
          </div>
          {others && (
            <div className="buttons">
              {extras!.alternates!.map((a) => (
                <button
                  key={a.id}
                  className="btn small"
                  data-nav
                  onClick={() => go(livePath(a.id, a.name, switchExtras(extras!, a.id, { id: target.channel!, name: title })), true)}
                >
                  {a.name} <FailNote id={a.id} />
                </button>
              ))}
            </div>
          )}
        </div>
      )}
      {others && !(preNow && startsAt && cardOn) && nAlt > 0 && state.kind !== "error" && (
        <div className="pregame-card cp-others" role="group" aria-label="Other channels">
          <span>Other channels</span>
          <div className="buttons">
            {extras!.alternates!.map((a, i) => (
              <button key={a.id} className="btn small" data-nav onClick={() => switchAlt(i)}>
                {a.name} <FailNote id={a.id} />
              </button>
            ))}
            <button className="btn small ghost" data-nav onClick={() => setOthers(false)}>
              Close
            </button>
          </div>
        </div>
      )}
      {copy && state.kind === "playing" && (
        <div className="iptv-stall" role="alert" aria-live="polite">
          <span>{copy}</span>
          <button className="btn primary small" data-nav data-autofocus onClick={retryNow}>Retry now</button>
          {rec.phase === "stalled" && <button className="btn small" data-nav onClick={() => { quietUntil.current = Date.now() + QUIET_MS; }}>Keep waiting</button>}
          {(rec.phase === "failed" || rec.phase === "denied" || rec.phase === "stalled") && (extras?.alternates ?? []).map((a) => <button key={a.id} className="btn small" data-nav onClick={() => go(livePath(a.id, a.name, switchExtras(extras ?? {}, a.id, { id: target.channel!, name: title })), true)}>Switch to {a.name} <FailNote id={a.id} /></button>)}
          <button className="btn small" data-nav onClick={() => dispatchRef.current({ t: "cancel" })}>Back</button>
          <button className="btn small" data-nav onClick={reportStall}>Send diagnostics</button>
        </div>
      )}
      {!isLive && state.kind === "playing" && !syncSnap.active && chapters && seekable && (
        <SkipPartButton segs={chapters.skip} videoRef={videoRef} offset={remux?.off ?? 0} duration={length} hasNext={!!nextEpPath} onNext={() => { if (!nextEpPath) return; watch.end(sendFinal(true)); subSession.leave(false); teardown(); go(nextEpPath, true); }} onSeek={seekTo_} blocked={tracksOpen || findSubsOpen} />
      )}
      {!isLive && state.kind === "playing" && !syncSnap.active && (
        <div className="player-bottom" onClick={(e) => e.stopPropagation()}>
          <TimeBarClock offset={remux?.off ?? 0} videoRef={videoRef} fmt={fmt} length={length} seekable={seekable} growing={growing} />
          {seekable && (
            <TimeBarScrubber offset={remux?.off ?? 0} videoRef={videoRef} max={length} fmt={fmt} onActivity={poke} onSeek={seekTo_} chapters={chapterMarks} />
          )}
          <div className="player-row iptv-controls">
            <button className="btn ghost" data-nav onClick={() => seekBy(-30)} aria-label="Back 30 seconds">
              −30s
            </button>
            <button className="btn ghost" data-nav onClick={() => seekBy(-10)} aria-label="Back 10 seconds">
              −10s
            </button>
            <button className="btn primary player-play" data-nav data-autofocus={!copy || undefined} onClick={togglePlay}>
              <PlayPauseIcon paused={paused} />
              {paused ? "Play" : "Pause"}
            </button>
            <button className="btn ghost" data-nav onClick={() => seekBy(10)} aria-label="Forward 10 seconds">
              +10s
            </button>
            <button className="btn ghost" data-nav onClick={() => seekBy(30)} aria-label="Forward 30 seconds">
              +30s
            </button>
            {channelId && seekable && (
              <>
                <span className="spacer" />
                {off && <span className="player-method">Off schedule</span>}
                <button className="btn ghost" data-nav onClick={off ? rejoinClock : fromStart}>
                  {off ? "Back to live" : "From start"}
                </button>
              </>
            )}
            {growing && (
              <>
                <span className="spacer" />
                <button className="btn ghost" data-nav onClick={jumpLive}>
                  Jump to live
                </button>
              </>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

const DIRECT_NOTE = "Playing straight from your provider: Jellytip can't see other devices on this connection.";

/** Why the native player gave up, in words (no links: a direct one carries the provider login). */
/** A From kick-off session that ends or fails before this far in never really played (the native player reports no frames). */
const KICKOFF_PLAYED_MS = 5_000;

function nativeFailureText(r: NativePlayerResult): string {
  if (r.httpStatus) return refusedText(r.httpStatus);
  if (r.errorCode === "AUTO_MATCH_FAILED" && r.error) return r.error;
  switch (r.errorCode) {
    case "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED":
    case "ERROR_CODE_DECODER_INIT_FAILED":
      return "This phone can't play this channel's video or audio.";
    case "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED":
    case "ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT":
      return "The stream kept dropping. Check the connection and try again.";
    default:
      return "The stream stopped playing.";
  }
}

/**
 * Phone app (plan "IPTV playback on phones", part A): /play here (the 409 pop-up and renewals stay in the web app),
 * then the full-screen ExoPlayer activity plays the link. Progress is saved from its reports; when it closes with an
 * error the link is renewed once (410 stale / 403 expired) or the reason is shown, and the error goes to
 * /v1/debug/report like the web player's.
 */
/** Each native open's id (useNativeChapters / PlayerPlugin.chapters): chapters only ever reach their own player. */
let nativeOpenSeq = 0;

function NativeIptvPlayer({ target, title, resume = 0, extras: extrasIn, channelId }: { target: PlayTarget; title: string; resume?: number; extras?: LiveExtras; channelId?: string | null; offSchedule?: boolean }) {
  // The native bridge has one matchId for the Companion and the alerts alike, so a merely guessed match is not passed to it.
  const detected = useChannelMatch(target.channel, !!target.channel && target.start == null && !extrasIn?.matchId && !extrasIn?.nospoil && !extrasIn?.replay);
  const extras = useMemo<LiveExtras | undefined>(() => (detected && !detected.maybe && !extrasIn?.matchId ? { ...extrasIn, matchId: detected.matchId } : extrasIn), [extrasIn, detected]);
  const curId = target.vod ?? target.episode;
  const keepPlace = useChannelPlace(channelId, curId, title, target.series);
  const nativeLen = useRef(0);
  const watch = usePlayWatch(signalMeta(target, channelId), () => nativeLen.current, curId ?? "");
  const outcome = useOutcome(target);
  const firstProgressAt = useRef<number | null>(null);
  const [state, setState] = useState<State>({ kind: "loading" });
  const alive = useRef(true);
  const renewed = useRef(false);
  const switchTo = useRef<string | null>(null);
  const openedAt = useRef(Date.now());
  // The user's alert settings go to the native player, which shows its own toasts and notifications
  const userPrefs = usePrefs({ defer: true }).prefs;
  const sportPrefsRef = useRef<{ fantasyAlerts?: boolean; flipAlerts?: boolean; panelStyle?: "docked" | "floating" }>({});
  sportPrefsRef.current = userPrefs ? { fantasyAlerts: userPrefs.fantasy.alerts, flipAlerts: userPrefs.sport.flipAlerts, panelStyle: userPrefs.sport.panelStyle } : {};
  const infoFor = useRef<string | null>(null);
  const isLive = !!target.channel && target.start == null;
  const key = progressKey(target);
  // Spoiler delay (sport.delaySec, or this channel's own) for the native live feed; language rules for ExoPlayer's track choice
  const revealClock = useRevealClock({ video: null, channelKey: isLive ? target.channel ?? null : null, isLive, replay: !!extras?.replay });
  const delayRef = useRef({ sec: revealClock.delaySec, withPrefs: !!userPrefs });
  delayRef.current = { sec: revealClock.delaySec, withPrefs: !!userPrefs };
  /** The delay at open(): the reveal clock's (his pref, or this channel's own) once it saw his prefs; else his pref read now. */
  const openDelay = () => (delayRef.current.withPrefs ? delayRef.current.sec : clampDelay(prefsNow()?.sport.delaySec ?? delayRef.current.sec));
  const playbackRef = useRef(userPrefs?.playback);
  playbackRef.current = userPrefs?.playback;
  /** Fresh-link retries after a 5xx / lost connection (nativeRetryDelayMs), per player screen. */
  const retries = useRef(0);
  const lastPosMs = useRef(0);
  const retryTimer = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(retryTimer.current), []);
  // Chapters + Skip intro / recap / credits in the native player (TV parity §5): asked here, drawn and acted on there
  const [openToken, setOpenToken] = useState<string | null>(null);
  useNativeChapters(target, !!(target.vod || target.episode), openToken, (p) => NativePlayer.chapters(p));
  // External subtitles (films & episodes only): web keeps the one IptvSubSession; native draws cues and emits actions
  const openInFlight = useRef(false);
  const subBridgeRef = useRef<NativeIptvSubBridge | null>(null);
  if (!subBridgeRef.current) {
    subBridgeRef.current = new NativeIptvSubBridge(
      NativePlayer,
      { search: iptvSubsSearch, get: iptvSubsGet, fetchVtt: iptvSubsFile, saveState: iptvSubsSaveState },
      {
        target,
        getSubtitleLangs: () => (playbackRef.current ?? prefsNow()?.playback)?.subtitleLangs,
        initialUnavailable: isIptvSubsUnavailable(),
        initialSyncUnavailable: isIptvSubSyncUnavailable(),
        onUnavailable: () => markIptvSubsUnavailable(),
        onSyncUnavailable: () => markIptvSubSyncUnavailable(),
        syncTransport: {
          directStop: (id, keepalive) => iptvDirectStop({ id }, keepalive),
          start: iptvSubSyncStart,
          status: iptvSubSyncStatus,
          cancel: iptvSubSyncCancel,
        },
        onSaveProgress: (posMs, durMs) => {
          if (posMs > 0) lastPosMs.current = posMs;
          if (key && !channelId && durMs > 0 && posMs > 5000) {
            void saveProgress(key, Math.floor(posMs / 1000), Math.floor(durMs / 1000), target.episode ? target.series : undefined);
          }
        },
        onFetchReopenLink: async () => {
          await sharedSubSyncGate.wait();
          const a = await play(playQuery(target, iptvDevice(), "ts", true));
          if (a.status === 200 && a.data?.url) {
            const lk = nativeLink(a.data, streamUrl);
            return { url: lk.url, mime: a.data.mime, direct: lk.direct, startOffsetMs: remuxOffset(a.data) * 1000 };
          }
          return { error: answerText(a.status, a.data) };
        },
      },
    );
  }
  const subBridge = subBridgeRef.current;
  useEffect(() => {
    subBridge.setTarget(target);
  }, [subBridge, target.vod, target.episode, target.series, target.channel, target.recording, target.start]);
  useEffect(() => {
    const onHide = () => subBridge.flushPending(true);
    window.addEventListener("pagehide", onHide);
    return () => {
      window.removeEventListener("pagehide", onHide);
      // In PiP exit() unmounts this route while NativePlayer.open() stays alive; session() tears down when open() ends.
      if (!openInFlight.current) subBridge.leave(true);
    };
  }, [subBridge]);

  // ---- Catch me up (web/TV port): joining 10+ min late, the choice and the recap come BEFORE the native player opens (it would cover them)
  const catchStartsAt = isLive ? extras?.startsAt ?? null : null;
  const [catchPhase, setCatchPhase] = useState<"deciding" | "choice" | "recap" | "done">(() =>
    isLive && !extras?.replay && extras?.matchId && catchStartsAt && Date.now() / 1000 - catchStartsAt >= LATE_SEC && !wasOffered(extras.matchId) && shouldShowLiveExtras(extras) ? "deciding" : "done",
  );
  const [catchCards, setCatchCards] = useState<CatchCard[]>([]);
  /** From kick-off as decided when the card opened: frozen, so the card cannot lose an option while it is up. */
  const [catchKick, setCatchKick] = useState(false);
  const spoilers = !!userPrefs?.sport.spoilers;
  const { source: feedSource } = useLiveFeed({ matchId: extras?.matchId, enabled: catchPhase === "deciding" || catchPhase === "choice", liveNow: true, spoilers, reveal: revealClock.reveal, noteMoment: revealClock.noteMoment });
  useEffect(() => {
    if (catchPhase !== "deciding" || !extras?.matchId) return;
    const id = extras.matchId;
    let settled = false;
    const decide = () => {
      if (settled) return;
      settled = true;
      const snap = feedSource.get();
      const fxStatus = snap.fixture?.status === "post" ? "post" : null;
      const ask = offer({ live: true, replay: false, status: snap.raw?.status ?? fxStatus, startsAt: catchStartsAt, nowSec: Date.now() / 1000 });
      // as the web player: decide what to offer first; only Live left = no card
      const cs = ask ? catchCards_(snap.shown, snap.raw, revealClock.reveal) : [];
      const canKick = !!(isLive && extras?.kickoff && Date.now() / 1000 < extras.kickoff.stop);
      const show = ask && catchChoices(canKick, cs.length).length > 0;
      if (ask && !show) debugEvent("iptv-player", "catch-up not offered", { kickoff: canKick, cards: cs.length }, "info");
      if (ask) markOffered(id);
      setCatchCards(cs);
      setCatchKick(canKick);
      setCatchPhase(show ? "choice" : "done");
    };
    const off = feedSource.subscribe(() => {
      if (feedSource.get().state !== "loading") decide();
    });
    if (feedSource.get().state !== "loading") decide();
    const t = window.setTimeout(decide, DECIDE_WAIT_MS);
    return () => {
      off();
      window.clearTimeout(t);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [catchPhase, extras?.matchId, catchStartsAt]);

  // ---- Full time (web/TV port): the native player covers the card, so it shows a note (after the spoiler delay) with what's next
  const ftOn = isLive && !!extras?.matchId && !extras?.replay && !extras?.nospoil && state.kind === "playing";
  const { data: fxData } = useFixtures(ftOn);
  useEffect(() => {
    if (!ftOn) return;
    const t = window.setInterval(() => void refreshFixtures(), 60_000);
    return () => window.clearInterval(t);
  }, [ftOn]);
  // a cached list may still say "in" for a game that ended before this screen opened: only a list that arrived after it counts
  // (`base` = the list held at open; a failed refresh leaves it in place, and the fixtures backoff brings the next one)
  const ft = useRef<{ sawLive: boolean; sent: boolean; timer?: number; base?: unknown; armed: boolean }>({ sawLive: false, sent: false, armed: false });
  useEffect(() => {
    if (!ftOn || ft.current.armed) return;
    ft.current.armed = true;
    ft.current.base = fixturesNow();
    void refreshFixtures(true).catch(() => undefined);
  }, [ftOn]);
  useEffect(() => () => window.clearTimeout(ft.current.timer), []);
  useEffect(() => {
    const id = extras?.matchId;
    const list = fixturesNow();
    const f = ftOn && ft.current.armed && id && list && list !== ft.current.base ? list.items.find((x) => x.matchId === id || x.fid === id) : undefined;
    if (!f || ft.current.sent) return;
    // only a game seen live in this session: opening a channel on the post-match show says nothing
    if (f.status !== "post") {
      ft.current.sawLive = true;
      return;
    }
    if (!ft.current.sawLive) return;
    ft.current.sent = true;
    ft.current.timer = window.setTimeout(() => {
      const now = Date.now() / 1000;
      const sp = userPrefs?.sport;
      const next = nextGame(fixturesNow()?.items ?? fxData?.items ?? [], new Set([f.fid, id!]), now, sp?.teamRefs ?? [], (g) => isMuted(g, sp?.muted));
      void NativePlayer.notice({ text: fullTimeNotice(f, next, now, !!sp?.spoilers), spoiler: true }).catch(() => undefined);
    }, openDelay() * 1000);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [fxData, ftOn, extras?.matchId]);

  const exit = useCallback(() => back(channelId ? "/channels" : target.recording ? "/recordings" : "/livetv"), [target.recording, channelId]);
  // From kick-off (catch-up of the programme on now) that never played: back to the live target with the honest note, not the
  // error screen (the server's 400 no_catchup, ExoPlayer failing on the provider's empty archive, or ending at once)
  const kickoffRun = useRef(!isLiveTarget(target) && !!target.channel && target.stop != null && target.stop * 1000 > Date.now());
  const kickoffBack = useRef(false);
  const kickoffFail = useCallback((why: string, played = false) => {
    if (kickoffBack.current || !target.channel) return;
    kickoffBack.current = true;
    debugEvent("iptv-player", "catch-up failed, back to live", { why, played, channel: target.channel, player: "exoplayer" });
    flashNote(played ? CATCHUP_STOPPED_TEXT : CATCHUP_FAILED_TEXT);
    go(livePath(target.channel, title, extrasIn), true);
  }, [target.channel, title, extrasIn]);

  // One native session: open the player, save progress while it plays, then act on how it closed
  const session = useCallback(
    async (a: PlayAnswer, resumeMs: number) => {
      const link = nativeLink(a, streamUrl);
      const live = isLive || a.kind === "live";
      debugEvent("iptv-player", "native attach", { player: "exoplayer", mime: a.mime ?? null, kind: a.kind, direct: link.direct, live }, "info");
      // Opened at a saved position: nothing lower is saved until the player has really got there (lib/nativeProgress.ts)
      let guard = newResumeGuard(live ? 0 : resumeMs);
      const maySave = (positionMs: number, durationMs: number, ended = false) => {
        const r = resumeGuardStep(guard, positionMs, durationMs, ended);
        guard = r.guard;
        return r.save;
      };
      // Events queued while the WebView was paused arrive in a burst: only the latest of a burst is posted (300 ms window)
      const saveNow = (p: { pos: number; dur: number }) => void saveProgress(key!, Math.floor(p.pos / 1000), Math.floor(p.dur / 1000), target.episode ? target.series : undefined);
      const pending = makeCoalescer<{ pos: number; dur: number }>(saveNow, 300);
      const subs = [
        await NativePlayer.addListener("progress", (e) => {
          if (e.positionMs > 0) lastPosMs.current = e.positionMs;
          if (e.durationMs > 0) nativeLen.current = e.durationMs / 1000;
          watch.tick(e.positionMs / 1000, 40); // the app reports every 30 s
          firstProgressAt.current ??= Date.now();
          outcome.played((Date.now() - firstProgressAt.current) / 1000); // a minute of playing = a good play (resets the failed-stream memory)
          if (channelId) keepPlace.current?.(e.positionMs / 1000, e.durationMs / 1000);
          if (key && !channelId && e.durationMs > 0 && e.positionMs > 5000 && maySave(e.positionMs, e.durationMs)) pending.push({ pos: e.positionMs, dur: e.durationMs });
        }),
        await NativePlayer.addListener("playerError", (e) => {
          debugEvent("iptv-player", "native player error", { player: "exoplayer", kind: a.kind, direct: link.direct, errorCode: e.errorCode ?? null });
          void sendDebugReport();
        }),
        // The player asks for a link when it fails over, starts over from kick-off or goes back to live; links never travel up front
        await NativePlayer.addListener("needUrl", (e) => {
          void (async () => {
            const t: PlayTarget = e.reason === "kickoff" ? { channel: e.channelId, start: e.start, stop: e.stop } : { channel: e.channelId };
            const r2 = await play(playQuery(t, iptvDevice(), "ts", true));
            if (r2.status === 200 && r2.data?.url) {
              await NativePlayer.provideUrl({ requestId: e.requestId, url: nativeLink(r2.data, streamUrl).url, mime: r2.data.mime });
            } else {
              const full = linkFailure(r2.status, r2.data?.code) === "full";
              await NativePlayer.provideUrl({ requestId: e.requestId, error: full ? "full" : answerText(r2.status, r2.data) });
            }
          })().catch(() => NativePlayer.provideUrl({ requestId: e.requestId, error: "unreachable" }).catch(() => undefined));
        }),
        // Pre-game card buttons: Remind me sets the reminder here; Other channels asks to reopen on the pick when the player closes
        await NativePlayer.addListener("pregameAction", (e) => {
          if (e.action === "remind" && extras?.eventKey && extras.startsAt) {
            void addReminderFor({ key: extras.eventKey, title, start: extras.startsAt, stop: extras.startsAt + 3 * 3600, channelId: e.channelId ?? target.channel!, channelName: title, matchId: extras.matchId }).then((err) =>
              flashNote(err ?? "We'll remind you before it starts"),
            );
          } else if (e.action === "channel" && e.channelId) switchTo.current = e.channelId;
        }),
        // The player's ⓘ: it stays open; the match info shows when it closes
        await NativePlayer.addListener("matchInfo", (e) => {
          infoFor.current = e.matchId;
        }),
        // Portrait Info tab: Remind me / Record for the match (the same handlers as the web modal)
        await NativePlayer.addListener("matchAction", (e) => {
          void (async () => {
            const m = await matchDetailCached(e.matchId);
            if (!m || m === "missing") return flashNote("Couldn't find that match.");
            const f = m.fixture;
            const channel = e.channelId ?? target.channel;
            if (!channel || !f.startsAt) return flashNote("Nothing to schedule yet.");
            if (e.action === "remind") {
              const err = await addReminderFor({ key: f.id, title: matchupTitle(f), start: f.startsAt, stop: f.startsAt + 3 * 3600, channelId: channel, channelName: title, matchId: f.id });
              flashNote(err ?? "We'll remind you before it starts");
            } else {
              const a = await scheduleRecording(channel, f.startsAt);
              flashNote(a.message);
            }
          })();
        }),
        // The player became the mini player: leave the player screen for the one before it. The session (this open() call and its
        // listeners) stays alive; when it ends later the component is gone (alive is false) and nothing navigates.
        await NativePlayer.addListener("pipChanged", (e) => {
          if (e.active && alive.current) exit();
        }),
        await NativePlayer.addListener("channelSwitch", (e) => debugEvent("iptv-player", "native channel switch", { from: e.from ?? null, to: e.to }, "info")),
        // Stalls, ends and channel moves: sent at once, so a freeze can be read afterwards without him doing anything
        await NativePlayer.addListener("failover", (e) => {
          debugEvent("iptv-player", "native failover", { from: e.from, to: e.to, why: e.why });
          void sendDebugReport();
        }),
        await NativePlayer.addListener("subtitleAction", (e) => subBridge.handleAction(e)),
      ];
      let r: NativePlayerResult;
      openedAt.current = Date.now();
      const openId = `o${++nativeOpenSeq}`;
      setOpenToken(openId);
      const subOpts = await subBridge.prepareOpen(openId, a.subtitle, remuxOffset(a) * 1000, link.direct);
      openInFlight.current = true;
      try {
        r = await NativePlayer.open({
          openId,
          url: link.url,
          title,
          mime: a.mime,
          live,
          growing: !live && !!a.growing,
          // From kick-off target: the native player watches it for stalls (10 s buffering = closes with an error -> back to live)
          ...(kickoffRun.current ? { catchUp: true } : {}),
          resumeMs,
          note: link.direct ? DIRECT_NOTE : undefined,
          // The portrait panel for anything that is not a match (description, what's next), and the user's alert settings
          description: extras?.nospoil ? undefined : extras?.desc ?? undefined,
          upNext: extras?.nospoil ? undefined : extras?.upNext,
          fantasyAlerts: sportPrefsRef.current?.fantasyAlerts,
          flipAlerts: sportPrefsRef.current?.flipAlerts,
          panelStyle: sportPrefsRef.current?.panelStyle,
          delaySec: live ? openDelay() : 0,
          audioLangs: (playbackRef.current ?? prefsNow()?.playback)?.audioLangs ?? [],
          subtitleLangs: (playbackRef.current ?? prefsNow()?.playback)?.subtitleLangs ?? [],
          alwaysSubs: getAlwaysSubs(getSession()?.userId ?? ""),
          ...(subOpts.subtitlesSupported ? { subtitlesSupported: true, extSubRestoring: subOpts.extSubRestoring } : {}),
          ...(subOpts.autoMatchSupported ? { autoMatchSupported: true } : {}),
          ...(subOpts.startOffsetMs > 0 ? { startOffsetMs: subOpts.startOffsetMs } : {}),
          // Live: the channel, its event's other channels and the programme on now (kick-off); the player asks for links itself
          ...(live && target.channel
            ? {
                channelId: target.channel,
                alternates: extras?.alternates?.map((x) => ({ id: x.id, name: x.name })),
                programmeStart: extras?.kickoff?.start,
                programmeStop: extras?.kickoff?.stop,
                // The match behind the listing: ⓘ, and the native Live drawer (which polls the companion itself)
                // A replay of an earlier game: no match id, or the phone would poll live stats and alert for the old game
                ...(extras?.matchId && !extras.replay && !extras.nospoil && getSession()?.token ? { matchId: extras.matchId, apiBase: COMPANION_BASE, token: getSession()!.token } : {}),
                // Before the real start the native overlay shows the pre-game card
                ...(isPre(extras?.startsAt, Date.now() / 1000) && !extras?.replay
                  ? { phase: "pre" as const, startsAt: new Date(extras!.startsAt! * 1000).toISOString(), altChannels: extras?.alternates?.map((x) => ({ id: x.id, name: x.name })) }
                  : {}),
              }
            : {}),
        });
      } catch (e) {
        r = { reason: "error", positionMs: 0, durationMs: 0, error: String((e as Error).message ?? e) };
      } finally {
        openInFlight.current = false;
        subs.forEach((s) => void s.remove());
      }
      if (r.positionMs > 0) lastPosMs.current = r.positionMs;
      if (channelId && (r.positionMs > 0 || r.reason === "ended")) keepPlace.current?.(r.positionMs / 1000, r.durationMs / 1000, r.reason === "ended");
      if (key && !channelId && r.durationMs > 0 && r.positionMs > 5000 && maySave(r.positionMs, r.durationMs, r.reason === "ended")) {
        pending.cancel(); // the close result is newer than anything still waiting
        saveNow({ pos: r.positionMs, dur: r.durationMs });
      } else pending.flush();
      // Another open() took over this player (a new match, the mini player): that session carries on, so this one ends quietly
      if (r.reason === "replaced") { subBridge.onOpenFinished(false); return; }
      if (!alive.current) { subBridge.onOpenFinished(false); return; }
      // "Other channels" on the pre-game card: reopen on the one picked (the rest of the event's channels, and this one, stay as alternates)
      if (switchTo.current && target.channel) {
        subBridge.onOpenFinished(false);
        const pick = extras?.alternates?.find((x) => x.id === switchTo.current);
        switchTo.current = null;
        if (pick) {
          go(livePath(pick.id, pick.name, switchExtras(extras ?? {}, pick.id, { id: target.channel, name: title })), true);
          return;
        }
      }
      // (a stale link is renewed once and "every connection is in use" keeps its pop-up, as below)
      const kickWhat = r.reason === "error" ? linkFailure(r.httpStatus ?? 0, r.iptvError) : null;
      // ended at once = never played; an error at any point = back to live ("stopped" once it had played a while)
      if (kickoffRun.current && ((r.reason === "ended" && r.positionMs < KICKOFF_PLAYED_MS) || r.reason === "error") && kickWhat !== "full" && !(kickWhat === "renew" && !renewed.current)) {
        subBridge.onOpenFinished(false);
        kickoffFail(`${r.reason} ${r.errorCode ?? r.httpStatus ?? ""}`.trim(), r.positionMs >= KICKOFF_PLAYED_MS);
        return;
      }
      if (r.reason === "ended") watch.end(true);
      // From kick-off played to its end (it ends where the programme was when it opened): on to live, as the web player does
      if (r.reason === "ended" && kickoffRun.current && target.channel && !kickoffBack.current) {
        subBridge.onOpenFinished(false);
        kickoffBack.current = true;
        flashNote("Back to live");
        go(livePath(target.channel, title, extrasIn), true);
        return;
      }
      if (r.reason === "ended" && channelId) {
        subBridge.onOpenFinished(false);
        // The film finished: on to what the clock says is next on the channel
        void nextChannelPath(channelId, curId, (Date.now() - openedAt.current) / 1000, resume).then((path) => {
          if (path) go(path, true);
          else {
            flashNote("This channel can't carry on right now.");
            exit();
          }
        });
        return;
      }
      if (r.reason !== "error") {
        subBridge.onOpenFinished(false);
        exit();
        // ⓘ was tapped in the player: show the match now that the web app is back
        const mid = infoFor.current;
        infoFor.current = null;
        if (mid) window.setTimeout(() => openMatchInfo(mid), 350);
        return;
      }
      const what = linkFailure(r.httpStatus ?? 0, r.iptvError);
      debugEvent("iptv-player", "native stream failed", {
        player: "exoplayer",
        kind: a.kind,
        mime: a.mime ?? null,
        direct: link.direct,
        errorCode: r.errorCode ?? null,
        errorClass: what,
        status: r.httpStatus ?? 0,
        time: r.positionMs / 1000,
        verdict: what,
      });
      void sendDebugReport();
      // A 5xx or a lost connection: a fresh link after a short wait, as the web player's recovery does (not remembered as a failure yet)
      if (Date.now() - openedAt.current >= NATIVE_STABLE_MS) retries.current = 0;
      const wait = what === "fatal" ? nativeRetryDelayMs(r, retries.current) : null;
      if (wait != null) {
        subBridge.onOpenFinished(true);
        retries.current++;
        debugEvent("iptv-player", "native retry", { attempt: retries.current, waitMs: wait, status: r.httpStatus ?? 0, errorCode: r.errorCode ?? null }, "info");
        setState({ kind: "loading" });
        retryTimer.current = window.setTimeout(() => {
          // eslint-disable-next-line @typescript-eslint/no-use-before-define
          if (alive.current) void start(false, live ? 0 : r.positionMs);
        }, wait);
        return;
      }
      if (what !== "renew" && what !== "full") {
        const perm = permanentReason(r.httpStatus ?? 0, r.iptvError); // auth / link / rate / no-catch-up are never the stream's fault
        const why = nativeFailReason(r, perm);
        if (why) outcome.fail(why, r.positionMs / 1000);
      }
      if (what === "renew" && !renewed.current) {
        subBridge.onOpenFinished(true);
        renewed.current = true;
        // eslint-disable-next-line @typescript-eslint/no-use-before-define
        void start(false, live ? 0 : r.positionMs);
        return;
      }
      subBridge.onOpenFinished(false);
      if (what === "full") setState({ kind: "full", text: "Every connection to this provider is in use." });
      else {
        debugEvent("iptv-player", "native failure", { errorCode: r.errorCode ?? null, httpStatus: r.httpStatus ?? null, error: r.error ?? null }, "info");
        setState({ kind: "error", text: failureText(r.iptvError, nativeFailureText(r)), code: r.iptvError });
      }
    },
    // start is declared below and stable for the target
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [isLive, key, title, exit, channelId, curId, resume, outcome],
  );

  /** `retry`: the second go after stopping a recording; keeps the pop-up up and turns a second refusal into the error. */
  const start = useCallback(
    async (retry = false, resumeMs = resume * 1000): Promise<boolean> => {
      if (!retry) setState({ kind: "loading" });
      await sharedSubSyncGate.wait();
      if (!alive.current) return false;
      const a = await play(playQuery(target, iptvDevice(), "ts", true));
      if (!alive.current) return false;
      if (a.status === 200 && a.data?.url) {
        // his delay and language rules go to the native player at open: give a cold start's prefs a moment (at most 1.5 s)
        if (!prefsNow()) await prefsSoon();
        if (!alive.current) return false;
        setState({ kind: "playing" });
        void session(a.data, resumeMs);
        return true;
      }
      const what = linkFailure(a.status, a.data?.code);
      if (kickoffRun.current && what !== "full") {
        kickoffFail(`play ${a.status} ${a.data?.code ?? ""}`.trim());
        return false;
      }
      const text = a.data?.error ?? (failureMessage(a.status));
      if (retry && what === "full") setState({ kind: "full", text: a.data?.error ?? "Every connection to this provider is in use.", connection: a.data?.connection });
      else if (retry) setState({ kind: "error", text });
      else if (what === "full") {
        const b = parseBlocker(a.data);
        const popup = b && (canStop(b) || (b.kind === "viewer" && (b.title || b.channel))) ? b : undefined;
        setState({ kind: "full", text: a.data?.error ?? "Every connection to this provider is in use.", connection: a.data?.connection, blocker: popup });
      } else setState({ kind: "error", text: failureText(a.data?.code, text), code: a.data?.code });
      return false;
    },
    [target, resume, session],
  );

  // Open the native player once per mount. `target` is a new object on every App render, so `start` changes identity often;
  // re-running it would call open() again and replace (or reopen) a player that is playing, or floating as the mini player.
  const opened = useRef(false);
  useEffect(() => {
    alive.current = true;
    renewed.current = false;
    return () => {
      alive.current = false;
    };
  }, [start]);
  // (held while the late-join choice / recap is up: the native player would cover it)
  useEffect(() => {
    if (catchPhase !== "done" || opened.current) return;
    opened.current = true;
    void start();
  }, [start, catchPhase]);

  return (
    <div className="player show iptv-player">
      {catchPhase === "choice" && catchStartsAt && (
        <CatchUpChoice
          fixture={feedSource.get().fixture}
          joining={joiningLine(catchStartsAt, Date.now() / 1000)}
          canKickOff={catchKick}
          plays={catchCards.length}
          onChoose={(c) => {
            const k = extras?.kickoff;
            if (c === "kickoff" && catchKick && k) go(`${targetPath({ channel: target.channel, start: k.start, stop: k.stop })}&t=${encodeURIComponent(title)}${liveExtrasQuery(extrasIn)}`, true);
            else if (c === "catchup") {
              // fresh cards when the feed has as many by now, else the ones the card was offered with (never an empty recap)
              const f = feedSource.get();
              const cs = catchCards_(f.shown, f.raw, revealClock.reveal);
              if (cs.length >= catchCards.length) setCatchCards(cs);
              setCatchPhase(cs.length || catchCards.length ? "recap" : "done");
            } else setCatchPhase("done");
          }}
        />
      )}
      {catchPhase === "recap" && catchCards.length > 0 && <CatchUpRecap fixture={feedSource.get().fixture} cards={catchCards} onDone={() => setCatchPhase("done")} />}
      {(state.kind === "loading" || state.kind === "playing") && catchPhase !== "choice" && catchPhase !== "recap" && <div className="spinner" />}
      {state.kind === "full" && state.blocker && <StreamBusy blocker={state.blocker} onRetry={() => start(true)} onClose={exit} />}
      {(state.kind === "error" || (state.kind === "full" && !state.blocker)) && (
        <div className="player-error">
          <p>{state.text}</p>
          {state.kind === "full" && state.connection?.active?.length ? (
            <ul className="iptv-holders">
              {state.connection.active.map((h, i) => (
                <li key={i}>
                  {h.kind === "recording" ? "Recording" : "Watching"} {h.label ?? ""}
                  {h.userName || h.user ? ` · ${h.userName ?? h.user}` : ""}
                </li>
              ))}
            </ul>
          ) : null}
          <div className="buttons">
            <button className="btn primary" data-nav data-autofocus onClick={() => void start(false, isLive ? 0 : lastPosMs.current || resume * 1000)}>
              Try again
            </button>
            <button className="btn" data-nav onClick={exit}>
              Back
            </button>
          </div>
        </div>
      )}
      <div className="player-top">
        <BackArrow onClick={exit} />
        <span className="player-title">{title}</span>
      </div>
    </div>
  );
}
