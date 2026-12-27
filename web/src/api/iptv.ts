// IPTV (companion /v1/iptv/*; contract: ~/ai/plans/jellytip-iptv.md). Needs the person's own Jellyfin token; providers
// are private to their owner. Credentials go up once and never come back (the server shows the host only).
import { CapacitorHttp } from "@capacitor/core";
import { parseMissing, type MissingTitles } from "../lib/personMissing";
import { noteLogin } from "./loginHealth";
import { failureMessage } from "../lib/loadError";
import { answerText } from "../lib/iptvPlay";
import { debugEvent } from "../lib/debugLog";
import { getSession, uid } from "./jellyfin";
import { outcomeBody, type Outcome } from "../lib/streamFail";
import { companionCall } from "./companionCall";
import { COMPANION_BASE } from "./companion";
import { isNative, nativeGetJson, nativePostJson } from "../lib/native";
import { parseTeams, type TeamHit } from "../lib/teams";
import { parsePrune, type Policy, type PruneList } from "../lib/channelPrune";
import { parseCredits, parseVodDetail, type VodDetail, type VodItem } from "../lib/iptvVod";
import { vodIdKind } from "../lib/vodId";
import { parseContinue, type ContinueEntry } from "../lib/continue";
import { classifyStatus } from "../lib/retry";
import { dashless, parseSeriesNext, type SeriesNextClaim } from "../lib/splitNext";
import { parseOnNow, type OnNow } from "../lib/onNow";
import { parseQualitySummary, parseSuggest, type Quality, type QualitySummary, type Suggestion } from "../lib/sport";
import { SUB_FILE_TIMEOUT_MS, type IptvPlaySubtitle } from "../lib/iptvSubtitles";
import { DOWNLOAD_TIMEOUT_MS, SEARCH_TIMEOUT_MS } from "../lib/remoteSubtitles";

export interface IptvError {
  error?: string;
  code?: string;
}

export interface Answer<T> {
  status: number;
  data: (T & IptvError) | null;
}

async function call<T>(method: "GET" | "POST", path: string, body?: unknown, timeoutMs = 0, keepalive = false, signal?: AbortSignal): Promise<Answer<T>> {
  const token = getSession()?.token;
  if (!token) return { status: 401, data: { code: "signed_out", error: "Signed out" } as T & IptvError };
  const url = `${COMPANION_BASE}/${path.replace(/^\//, "")}`;
  const headers = { Authorization: `MediaBrowser Token="${token}"` };
  let timedOut = false;
  try {
    if (isNative) {
      const r = method === "GET" ? await nativeGetJson<T & IptvError>(url, headers, timeoutMs || 15000) : await nativePostJson<T & IptvError>(url, headers, body ?? {}, timeoutMs || 15000);
      return { status: r.status, data: r.data };
    }
    const ctl = timeoutMs > 0 ? new AbortController() : null;
    const onOuter = ctl ? () => ctl.abort() : undefined;
    if (ctl && signal) {
      if (signal.aborted) ctl.abort();
      else signal.addEventListener("abort", onOuter!, { once: true });
    }
    const timer = ctl && !ctl.signal.aborted ? setTimeout(() => { timedOut = true; ctl.abort(); }, timeoutMs) : undefined;
    try {
      const res = await fetch(url, {
        signal: ctl ? ctl.signal : signal,
        ...(keepalive ? { keepalive: true } : {}), // a request that outlives the page (a tab closing)
        method,
        headers: method === "POST" ? { ...headers, "Content-Type": "application/json" } : headers,
        body: method === "POST" ? JSON.stringify(body ?? {}) : undefined,
      });
      return { status: res.status, data: ((await res.json().catch(() => null)) as (T & IptvError) | null) ?? null };
    } finally {
      clearTimeout(timer);
      if (signal && onOuter) signal.removeEventListener("abort", onOuter);
    }
  } catch (e) {
    if (timedOut) return { status: 0, data: { code: "timeout", error: "Timed out" } as T & IptvError };
    return { status: 0, data: { code: "network", error: String((e as Error).message ?? e) } as T & IptvError };
  }
}

export const iptvGet = <T>(path: string, timeoutMs = 0) => call<T>("GET", path, undefined, timeoutMs);
export const iptvPost = <T>(path: string, body?: unknown) => call<T>("POST", path, body);

/** Human text for a failed answer. */
export function errorText(a: Answer<unknown>): string {
  if (a.data?.code && a.data.error) debugEvent("iptv", "raw server error withheld", { code: a.data.code, status: a.status, error: a.data.error }, "info");
  return answerText(a.status, a.data);
}

// ---------- types ----------

export interface Holder {
  kind: "watch" | "recording";
  user?: string;
  userName?: string;
  label?: string;
  since?: number;
}

export interface SyncStage {
  at?: number | null;
  secs?: number | null;
  ok?: boolean | null;
  error?: string | null;
  requests?: number;
  bytes?: number;
  programmes?: number;
  matched?: number;
  none?: number;
  foreign?: number;
  mode?: string;
}

export interface Provider {
  id: number | string;
  name: string;
  kind: "xtream" | "m3u";
  owner: boolean;
  englishOnly: boolean;
  /** Owner's switch: TV and phone apps play straight from the provider. */
  direct?: boolean;
  server?: string;
  sharedWith?: string[];
  status: {
    ok?: boolean;
    state?: string;
    expDate?: number | string | null;
    maxConnections?: number | null;
    activeCons?: number | null;
    isTrial?: boolean;
    timezone?: string;
    checkedAt?: number;
    message?: string | null;
    authFailed?: boolean;
    /** Guide (EPG) and channel-list runs: when they last ran and whether one is running now. */
    guide?: { lastRun?: number | null; running?: boolean; programmes?: number | null } | null;
    channels?: { lastRun?: number | null; running?: boolean } | null;
    /** The server saw streams blocked while the API works: it suggests Direct (message says why). */
    directSuggested?: boolean | string | null;
  };
  sync: Partial<Record<"lists" | "optin" | "match" | "epg", SyncStage>>;
  syncing: boolean;
  counts: Partial<Record<"channels" | "movies" | "series" | "programmes" | "opted_live" | "opted_vod" | "opted_series", number>>;
  connections?: { max?: number; active?: Holder[] };
  /** The id of the earliest row sharing this row's login (they share one connection); absent / null on older servers (lib/dupLogin). */
  duplicateOf?: string | number | null;
}

export type CatType = "live" | "vod" | "series";

export interface Category {
  id: string | number;
  type: CatType;
  name: string;
  count: number;
  opted: boolean;
  lang: "en" | "foreign" | "unknown";
  english: boolean;
}

export interface CategoryList {
  providerId: number | string;
  englishOnly: boolean;
  listsSyncedAt?: number | null;
  categories: Category[];
  totals: Partial<Record<CatType, { categories: number; items: number; optedCategories: number; optedItems: number; englishCategories: number }>>;
}

export interface Preview {
  live?: { categories: number; items: number; englishItems?: number; stored?: number };
  vod?: { categories: number; items: number; englishItems?: number; stored?: { matched?: number; foreign?: number; none?: number; pending?: number }; inLibrary?: number };
  series?: { categories: number; items: number; englishItems?: number; stored?: { matched?: number; foreign?: number; none?: number; pending?: number } };
  epgEstimate?: { channels: number; programmes: number; requestsPerRefresh: number };
  englishOnly?: boolean;
  willFetch?: unknown;
}

export interface Recording {
  id: number | string;
  channelId: string;
  channel: string;
  title: string;
  desc?: string;
  start: number;
  stop: number;
  /** Stop plus the end padding, when the server sends it. */
  stopPadded?: number;
  began?: number | null;
  ended?: number | null;
  state: "scheduled" | "recording" | "done" | "failed" | "cancelled";
  bytes?: number;
  error?: string | null;
  watched?: boolean;
  playable?: boolean;
  deleteAt?: number | null;
  progress?: { position: number; duration: number; played?: boolean } | null;
}

export interface Space {
  usedGb: number;
  capGb: number;
  freeGb?: number;
  minFreeGb?: number;
  canRecord: boolean;
  reason?: string | null;
  /** OPTIONAL, NOT SENT BY THE SERVER TODAY: auto-recordings the recorder skipped for lack of space (count, since when,
   *  epoch seconds). The web shows "N skipped" only when this is present. See the sweep-UI report for the server change. */
  skippedForSpace?: { count: number; since?: number } | null;
}

export interface JfUser {
  id: string;
  name: string;
}

// ---------- calls ----------

export const providers = async () => {
  const asker = uid(); // who asked: an answer landing after a person switch is filed under THEM (or dropped), never the new person
  const a = await iptvGet<{ providers: Provider[]; login?: unknown }>("v1/iptv/providers");
  if (a.status === 200) noteLogin(a.data?.login, asker); // the additive login-health key rides on this existing call
  return a;
};
export const provider = (id: Provider["id"]) => iptvGet<Provider>(`v1/iptv/providers/${id}`);
export const addProvider = (body: Record<string, unknown>) => iptvPost<Provider>("v1/iptv/providers", body);
export const editProvider = (id: Provider["id"], body: Record<string, unknown>) => iptvPost<Provider>(`v1/iptv/providers/${id}`, body);
export const deleteProvider = (id: Provider["id"]) => iptvPost<{ ok: boolean }>(`v1/iptv/providers/${id}/delete`);
export const refreshProvider = (id: Provider["id"], what: "all" | "lists" | "categories" | "epg" | "match" = "all") =>
  iptvPost<{ started: string[] }>(`v1/iptv/providers/${id}/refresh`, { what });
export const categories = (id: Provider["id"], type: CatType, q = "") =>
  iptvGet<CategoryList>(`v1/iptv/providers/${id}/categories?type=${type}${q ? `&q=${encodeURIComponent(q)}` : ""}`);
export const optCategories = (id: Provider["id"], body: { type: CatType; opt?: Record<string, boolean>; all?: boolean; englishOnly?: boolean }) =>
  iptvPost<Preview>(`v1/iptv/providers/${id}/categories`, body);
export const preview = (id: Provider["id"]) => iptvGet<Preview>(`v1/iptv/providers/${id}/preview`);
export const users = () => iptvGet<{ users: JfUser[] }>("v1/iptv/users");
export const recordings = () => iptvGet<{ space: Space; recordings: Recording[] }>("v1/iptv/recordings");
export const cancelRecording = (id: Recording["id"]) => iptvPost<{ ok: boolean }>(`v1/iptv/recordings/${id}/cancel`);
export const deleteRecording = (id: Recording["id"]) => iptvPost<{ ok: boolean }>(`v1/iptv/recordings/${id}/delete`);

// ---------- live TV ----------

export interface LiveGroup {
  id: string;
  providerId?: number | string | null;
  providerName?: string;
  name: string;
  count?: number;
  /** The "Guide" view: every opted channel in group order, dark event feeds hidden. */
  default?: boolean;
  region?: string | null;
  events?: number;
  darkCount?: number;
  /** Admin-only "Hidden: not working" view. */
  hidden?: boolean;
  deadCount?: number;
}

export interface Channel {
  id: string;
  providerId: number | string;
  providerName?: string;
  streamId: string;
  num?: number | null;
  name: string;
  logo?: string | null;
  group: string;
  epgId?: string | null;
  catchupDays: number;
  favourite: boolean;
  /** PPV / event feed. */
  event?: boolean;
  guide?: "epg" | "name" | "event" | "none";
  guideNote?: string | null;
  region?: string | null;
  /** Stream check result (live-sport smarts); missing until the server has probed it. */
  quality?: (Quality & { checkedAt?: number }) | null;
  /** Favourite team / league playing on this channel now. */
  match?: { team?: string | null; league?: string | null } | null;
}

export interface Connection {
  max?: number;
  inUse?: number;
  active?: Holder[];
}

export interface PlayAnswer {
  url: string;
  mime?: string;
  kind: "live" | "cu" | "movie" | "ep" | "recording";
  expires?: number;
  growing?: boolean;
  connection?: Connection;
  /**
   * Direct from provider (plan part C, owner + native clients only): [url] is the provider's own absolute stream
   * link (credentials inside: never log it). The one-connection guard can't be enforced for it.
   */
  direct?: boolean;
  /** compat=web film/episode with AC-3/DTS audio: fMP4 + AAC from [startAt] seconds in (no byte ranges); [duration] is the title's length. */
  remux?: boolean;
  startAt?: number;
  duration?: number | null;
  /** Remembered external subtitle for this film or episode (step 4 of design.md). */
  subtitle?: IptvPlaySubtitle | null;
}

type GroupsAnswer = Answer<{ groups: LiveGroup[]; defaultGroup?: string }>;
let groupsCache: { at: number; p: Promise<GroupsAnswer> } | null = null;
/** Live groups. The nav's "has Live TV" check and the Live TV screen ask at the same moment: one request, kept 20 s. */
export const liveGroups = (): Promise<GroupsAnswer> => {
  if (groupsCache && Date.now() - groupsCache.at < 20_000) return groupsCache.p;
  const p = iptvGet<{ groups: LiveGroup[]; defaultGroup?: string }>("v1/iptv/live/groups");
  groupsCache = { at: Date.now(), p };
  void p.then((a) => {
    if (a.status !== 200 && groupsCache?.p === p) groupsCache = null; // a failure is not remembered
  });
  return p;
};
window.addEventListener("jellytip-iptv", () => (groupsCache = null));
window.addEventListener("jellytip-session", () => (groupsCache = null));
export const liveChannels = (group: string, offset = 0, limit = 500) =>
  iptvGet<{ total: number; offset: number; channels: Channel[] }>(`v1/iptv/live/channels?group=${encodeURIComponent(group)}&offset=${offset}&limit=${limit}`);
export const epg = (channels: string[], from: number, to: number) =>
  iptvGet<{ from: number; to: number; now: number; channels: Record<string, import("../lib/epg").Prog[]> }>(
    `v1/iptv/epg?channels=${channels.map(encodeURIComponent).join(",")}&from=${from}&to=${to}`,
  );
export const setFavourite = (channel: string, on: boolean) => iptvPost<{ ok: boolean }>("v1/iptv/favourites", { channel, on });
/** A hung /play must become a normal network fault (status 0) so recovery cannot wedge. */
export const play = (query: string) => iptvGet<PlayAnswer & { connection?: Connection }>(query, 15_000);
/** `own`: no guide programme starts then (a channel made for one event), so record these times under this title. */
export const addRecording = (channel: string, programme: number, own?: { stop: number; title: string } | null) =>
  iptvPost<{ recording: Recording; warning: string | null }>("v1/iptv/recordings", own ? { channel, start: programme, ...own } : { channel, programme });
/** `series`: the pid:s:sid id when `item` is an episode (so Next Up can find the show). */
export function saveProgress(item: string, position: number, duration: number, series?: string, played?: boolean, leaving = false) {
  window.dispatchEvent(new Event("jellytip-watched")); // Home's Continue Watching memo is stale now
  return call<{ ok: boolean }>("POST", "v1/iptv/progress", { item, position, duration, ...(series ? { series } : {}), ...(played ? { played: true } : {}) }, 0, leaving);
}
/** A play outcome for the companion's failed-stream memory (best effort: never throws, never blocks playback). */
export const reportOutcome = (o: Outcome) => { void iptvPost<unknown>("v1/iptv/play/outcome", outcomeBody(o)); };
/** Absolute address of a stream link (links are relative to the companion base). */
export const streamUrl = (rel: string) => `${COMPANION_BASE}/${rel.replace(/^\//, "")}`;

// ---------- "Live TV" in the nav: only when the person has opted-in channels ----------

let liveCheck: Promise<boolean> | null = null;
/** True when some provider the person can use has opted-in live channels (asked once; reset by iptvChanged()). */
export function hasLiveTv(): Promise<boolean> {
  return (liveCheck ??= liveGroups().then((a) => a.status === 200 && !!a.data?.groups.some((g) => g.id !== "fav" && !g.default && (g.count ?? 0) > 0)));
}
// A different account must not inherit the last one's answer (registered once, not per hook)
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => iptvChanged());
/** Settings changed what's opted in: ask again and tell the nav. */
export function iptvChanged() {
  liveCheck = null;
  window.dispatchEvent(new Event("jellytip-iptv"));
}

/** Channel logo / provider poster the page may load: only companion-proxied (relative `v1/iptv/img/…`) paths; raw
 * provider URLs are refused by the CSP and would hand the viewer's address to the panel. */
export const logoSrc = (logo?: string | null, size?: 96 | 192 | 480 | 960) =>
  logo && !/^[a-z][a-z0-9+.-]*:/i.test(logo) && !logo.startsWith("//") ? streamUrl(size ? `${logo}${logo.includes("?") ? "&" : "?"}s=${size}` : logo) : null;

// ---------- IPTV films / series ----------

export async function vodItem(id: string): Promise<Answer<VodDetail>> {
  // An episode id has no detail route (it always 404s there): never asked, and never read as "gone". Anything else goes to the server as before.
  if (vodIdKind(id) === "episode") return { status: 400, data: { error: "An episode has no page of its own." } as VodDetail & IptvError };
  const a = await iptvGet<unknown>(`v1/iptv/vod/${encodeURIComponent(id)}`);
  if (a.status !== 200) return a as Answer<VodDetail>;
  const d = parseVodDetail(a.data);
  return d ? { status: 200, data: d } : { status: 502, data: { error: "The server sent something unexpected." } as VodDetail & IptvError };
}

/** Add or remove an IPTV film / series from My list; the answer says where it stands, status 404 = the server has no My list. */
export const vodFavourite = (id: string, on: boolean) => iptvPost<{ favourite?: boolean }>(`v1/iptv/vod/${encodeURIComponent(id)}/favourite`, { on });

/** Channels with something on now (live sport first); [] when none or IPTV isn't set up. */
export async function onNow(limit = 40, sportOnly = false): Promise<OnNow[]> {
  const a = await iptvGet<unknown>(`v1/iptv/live/onnow?limit=${limit}${sportOnly ? "&sport=1" : ""}`);
  if (a.status !== 200) return [];
  return parseOnNow(a.data, Math.floor(Date.now() / 1000));
}

// ---------- live sport (contract: ~/ai/plans/jellytip-live-sport.md) ----------

/** Team and league names matching what was typed; [] when the server has no sport routes. */
export async function sportSuggest(q: string): Promise<Suggestion[]> {
  const a = await iptvGet<unknown>(`v1/iptv/sport/suggest?q=${encodeURIComponent(q)}`);
  return a.status === 200 ? parseSuggest(a.data) : [];
}

/** Counts per quality bucket and the onboarding pass; null when the server doesn't have them. */
export async function qualitySummary(): Promise<QualitySummary | null> {
  const a = await iptvGet<unknown>("v1/iptv/quality");
  return a.status === 200 ? parseQualitySummary(a.data) : null;
}

/** Admin: check every opted channel now (the server only probes when nobody is watching). */
export const probeNow = () => iptvPost<{ queued?: number }>("v1/iptv/quality/probe", {});

/** One recording (its times and state), or null when the server doesn't know it. */
export async function recordingById(id: string): Promise<Recording | null> {
  const a = await iptvGet<Recording | { recording: Recording }>(`v1/iptv/recordings/${encodeURIComponent(id)}`);
  if (a.status !== 200 || !a.data) return null;
  const d = a.data as { recording?: Recording } & Recording;
  return d.recording ?? (typeof d.start === "number" ? d : null);
}

/** IPTV titles in progress / up next for Home (empty on 404, errors or a server without the routes). */
export async function iptvContinue(): Promise<ContinueEntry[]> {
  return (await iptvContinueChecked()).items;
}
/** Like iptvContinue, and says whether the answer is real: ok = 200, or 404/501 (no such route: really nothing). Anything else is a failure to retry. */
export async function iptvContinueChecked(): Promise<{ ok: boolean; items: ContinueEntry[] }> {
  const a = await companionCall("GET", "v1/me/continue?limit=20");
  return { ok: classifyStatus(a.status) !== "retry", items: a.status === 200 ? parseContinue(a.data) : [] };
}
export async function iptvNext(): Promise<ContinueEntry[]> {
  return (await iptvNextAll()).items;
}
/** GET v1/me/next with the server's merged next per split series (`seriesNext`, lib/splitNext). */
export async function iptvNextAll(): Promise<{ items: ContinueEntry[]; claims: Map<string, SeriesNextClaim> }> {
  const { items, claims } = await iptvNextAllChecked();
  return { items, claims };
}
/** Like iptvNextAll, and says whether the answer is real (200, or 404/501); anything else is a failure to retry. */
export async function iptvNextAllChecked(): Promise<{ ok: boolean; items: ContinueEntry[]; claims: Map<string, SeriesNextClaim> }> {
  const a = await companionCall("GET", "v1/me/next");
  const ok = classifyStatus(a.status) !== "retry";
  return a.status === 200 ? { ok, items: parseContinue(a.data), claims: parseSeriesNext(a.data) } : { ok, items: [], claims: new Map() };
}
/**
 * The server's merged next for one series (GET v1/me/next?seriesId=, asked on every series page). Null = no claim: the server
 * has none for it, no such route, or the call failed (the page uses its own order rule; nothing is remembered).
 */
export async function seriesNextFor(seriesId: string, timeoutMs = 4000): Promise<SeriesNextClaim | null> {
  const id = dashless(seriesId);
  if (!/^[0-9a-f]{32}$/.test(id)) return null;
  const a = await companionCall("GET", `v1/me/next?seriesId=${id}`, undefined, { timeoutMs });
  return a.status === 200 ? parseSeriesNext(a.data).get(id) ?? null : null;
}

/** A person's titles on the caller's IPTV (not in the library); null when the server has no such route. */
export async function personCredits(jellyfinPersonId: string): Promise<{ iptvItems: VodItem[]; pending: boolean } | null> {
  const a = await companionCall("GET", `v1/people/${encodeURIComponent(jellyfinPersonId)}/credits`);
  return a.status === 200 ? parseCredits(a.data) : null;
}

export type CreditsCheck = { kind: "ok"; iptvItems: VodItem[]; missing: MissingTitles | null; pending: boolean } | { kind: "missing" } | { kind: "denied" } | { kind: "error" };

/** Like personCredits but tells "no such route" (404/501) from a failed call, and can be cancelled. */
export async function personCreditsChecked(jellyfinPersonId: string, signal?: AbortSignal): Promise<CreditsCheck> {
  const a = await companionCall("GET", `v1/people/${encodeURIComponent(jellyfinPersonId)}/credits`, undefined, { signal });
  if (a.status === 404 || a.status === 501) return { kind: "missing" };
  if (a.status === 401 || a.status === 403) return { kind: "denied" };
  const c = a.status === 200 ? parseCredits(a.data) : null;
  return c ? { kind: "ok", ...c, missing: parseMissing(a.data) } : { kind: "error" };
}

// ---------- channel pruning inside a group ----------

/** A group's channels with sport levels and hidden flags; "missing" when the server has no such route. */
export async function groupChannels(pid: string | number, catId: string | number): Promise<{ list: PruneList } | "missing" | { error: string }> {
  const a = await companionCall("GET", `v1/iptv/providers/${pid}/groups/${encodeURIComponent(String(catId))}/channels`);
  if (a.status === 404) return "missing";
  const list = a.status === 200 ? parsePrune(a.data) : null;
  return list ? { list } : { error: failureMessage(a.status) };
}

/** Bulk hide / show (≤ 5,000) and / or the group's policy; returns an error text or null. */
export async function saveGroupChannels(pid: string | number, catId: string | number, body: { hide?: Record<string, boolean>; policy?: Policy }): Promise<string | null> {
  const a = await companionCall("PUT", `v1/iptv/providers/${pid}/groups/${encodeURIComponent(String(catId))}/channels`, body);
  if (a.status === 200 || a.status === 204) return null;
  const e = a.data && typeof a.data === "object" ? (a.data as { error?: unknown }).error : null;
  return typeof e === "string" && e ? e : failureMessage(a.status);
}

/** GET v1/iptv/chapters for a film or an episode (TV parity §5): the raw status + body, read by lib/skipParts' chaptersOutcome. */
export async function iptvChapters(q: string): Promise<{ status: number; data: unknown }> {
  return companionCall("GET", `v1/iptv/chapters?${q}`, undefined, { timeoutMs: 15_000 });
}

/** Teams matching what was typed, from the catalogue (best first, at most 20); null when the server has no such route. */
export async function sportTeams(q: string): Promise<TeamHit[] | null> {
  const a = await iptvGet<unknown>(`v1/sport/teams?q=${encodeURIComponent(q)}`);
  return a.status === 200 ? parseTeams(a.data) : null;
}

// ---------- IPTV external subtitles (films & episodes; design.md step 4) ----------

let subsUnavailable = false;
let subSyncUnavailable = false;
if (typeof window !== "undefined") {
  window.addEventListener("jellytip-session", () => {
    subsUnavailable = false;
    subSyncUnavailable = false;
  });
}

export const isIptvSubsUnavailable = () => subsUnavailable;
export const markIptvSubsUnavailable = () => { subsUnavailable = true; };
export const isIptvSubSyncUnavailable = () => subSyncUnavailable;
export const markIptvSubSyncUnavailable = () => { subSyncUnavailable = true; };

// POST v1/iptv/direct/stop {id} (direct-from-provider playback stop before auto-match)
export const iptvDirectStop = (body: { id: string }, keepalive = false) =>
  call<unknown>("POST", "v1/iptv/direct/stop", body, 10_000, keepalive);

// POST v1/iptv/subs/sync {item, series?, subId, positionMs}
export const iptvSubSyncStart = (body: Record<string, unknown>) =>
  call<unknown>("POST", "v1/iptv/subs/sync", body, 15_000);

// GET v1/iptv/subs/sync/<jobId>
export const iptvSubSyncStatus = (jobId: string) =>
  call<unknown>("GET", `v1/iptv/subs/sync/${encodeURIComponent(jobId)}`, undefined, 10_000);

// POST v1/iptv/subs/sync/<jobId>/cancel (supports keepalive on leave and CapacitorHttp on Android)
export const iptvSubSyncCancel = (jobId: string, keepalive = false) =>
  call<unknown>("POST", `v1/iptv/subs/sync/${encodeURIComponent(jobId)}/cancel`, {}, 10_000, keepalive);

/** GET v1/iptv/subs/search?item=…[&series=…]&lang=… */
export const iptvSubsSearch = (path: string, signal?: AbortSignal) =>
  call<unknown>("GET", path, undefined, SEARCH_TIMEOUT_MS, false, signal);

/** POST v1/iptv/subs/get {item, series?, language, remoteId?} */
export const iptvSubsGet = (body: Record<string, unknown>, signal?: AbortSignal) =>
  call<unknown>("POST", "v1/iptv/subs/get", body, DOWNLOAD_TIMEOUT_MS, false, signal);

/** POST v1/iptv/subs/state {item, series?, subId, language?, label?, offsetMs} */
export const iptvSubsSaveState = (body: Record<string, unknown>, keepalive = false) =>
  call<unknown>("POST", "v1/iptv/subs/state", body, 15_000, keepalive);

/** GET v1/iptv/subs/file/<subId>?fmt=vtt as UTF-8 text (with Jellyfin token auth and a 15 s timeout). */
export async function iptvSubsFile(path: string, signal?: AbortSignal): Promise<{ status: number; text: string | null; code?: string }> {
  const token = getSession()?.token;
  if (!token) return { status: 401, text: null };
  const url = `${COMPANION_BASE}/${path.replace(/^\//, "")}`;
  const headers = { Authorization: `MediaBrowser Token="${token}"` };
  let timedOut = false;
  try {
    if (isNative) {
      const r = await CapacitorHttp.get({ url, headers, responseType: "text", connectTimeout: SUB_FILE_TIMEOUT_MS, readTimeout: SUB_FILE_TIMEOUT_MS });
      return { status: r.status, text: r.status === 200 && typeof r.data === "string" ? r.data : null };
    }
    const ctl = new AbortController();
    const onOuter = () => ctl.abort();
    if (signal) {
      if (signal.aborted) ctl.abort();
      else signal.addEventListener("abort", onOuter, { once: true });
    }
    const timer = !ctl.signal.aborted ? setTimeout(() => { timedOut = true; ctl.abort(); }, SUB_FILE_TIMEOUT_MS) : undefined;
    try {
      const res = await fetch(url, { method: "GET", headers, signal: ctl.signal });
      return { status: res.status, text: res.ok ? await res.text() : null };
    } finally {
      clearTimeout(timer);
      if (signal) signal.removeEventListener("abort", onOuter);
    }
  } catch {
    return { status: 0, text: null, code: timedOut ? "timeout" : "network" };
  }
}
