// Jellyfin REST client. The token is only ever sent to the Jellyfin server and its companion API (same origin on the
// website; the seedbox origin in the Android app).

import { limitedFromSignIn } from "../lib/splitNextFlow";
import { SERVER_ORIGIN } from "../lib/native";
import { versionString } from "../lib/buildInfo";
import { applySessionPatch, SESSION_META_EVENT } from "../lib/sessionPatch";
import { HOME_RESUME_CAP, homeVideoLibraryIds, idSet, withoutHomeVideos } from "../lib/homeVideos";
export { SESSION_META_EVENT };

export const JF_BASE = `${SERVER_ORIGIN}/jellyfin`;
const CLIENT = "Jellytip Web";
const VERSION = versionString(); // "0.1.0+<sha>": Jellyfin's session log shows which build a playback came from
const STORE_KEY = "jellytip.session";
const DEVICE_KEY = "jellytip.deviceId";

export interface Session {
  token: string;
  userId: string;
  userName?: string;
  isAdmin?: boolean;
  /** Policy.EnableSubtitleManagement (undefined on sessions stored before this was recorded). */
  canManageSubtitles?: boolean;
  /** A limited / kid profile (a parental ceiling, blocked tags or no unrated: the server's own test); undefined on older sessions. */
  limited?: boolean;
}

export interface UserData {
  PlaybackPositionTicks?: number;
  PlayedPercentage?: number;
  Played?: boolean;
  IsFavorite?: boolean;
  UnplayedItemCount?: number;
  LastPlayedDate?: string;
}

export interface Person {
  Id: string;
  Name: string;
  Role?: string;
  Type?: string;
  PrimaryImageTag?: string;
}

export interface MediaStream {
  Index: number;
  Type: "Video" | "Audio" | "Subtitle" | "EmbeddedImage" | string;
  Codec?: string;
  Language?: string;
  DisplayTitle?: string;
  Title?: string;
  Path?: string;
  IsDefault?: boolean;
  IsForced?: boolean;
  IsExternal?: boolean;
  IsTextSubtitleStream?: boolean;
  Width?: number;
  Height?: number;
  Channels?: number;
  VideoRangeType?: string;
  DeliveryMethod?: string;
  DeliveryUrl?: string;
}

export interface MediaSource {
  Id: string;
  Container?: string;
  Path?: string;
  ETag?: string;
  SupportsDirectPlay?: boolean;
  SupportsDirectStream?: boolean;
  SupportsTranscoding?: boolean;
  TranscodingUrl?: string;
  MediaStreams?: MediaStream[];
  DefaultAudioStreamIndex?: number;
  DefaultSubtitleStreamIndex?: number;
  RunTimeTicks?: number;
}

export interface Item {
  Id: string;
  Name: string;
  Type: string;
  SeriesId?: string;
  SeriesName?: string;
  SeasonId?: string;
  SeasonName?: string;
  ParentId?: string;
  /** False when the user's Jellyfin policy forbids downloading (sent on single-item fetches). */
  CanDownload?: boolean;
  IndexNumber?: number;
  ParentIndexNumber?: number;
  ProductionYear?: number;
  PremiereDate?: string;
  OfficialRating?: string;
  CommunityRating?: number;
  RunTimeTicks?: number;
  Overview?: string;
  Genres?: string[];
  ProductionLocations?: string[];
  People?: Person[];
  ProviderIds?: Record<string, string>;
  ImageTags?: Record<string, string>;
  BackdropImageTags?: string[];
  ParentBackdropItemId?: string;
  ParentBackdropImageTags?: string[];
  ParentLogoItemId?: string;
  ParentLogoImageTag?: string;
  ParentThumbItemId?: string;
  ParentThumbImageTag?: string;
  SeriesPrimaryImageTag?: string;
  UserData?: UserData;
  MediaSources?: MediaSource[];
  ChildCount?: number;
  LocalTrailerCount?: number;
  Status?: string;
  EndDate?: string;
  /** "Virtual" = a missing/unaired placeholder Jellyfin lists without a file. */
  LocationType?: string;
}

export interface ItemsResult {
  Items: Item[];
  TotalRecordCount?: number;
}

export function deviceId(): string {
  let id = localStorage.getItem(DEVICE_KEY);
  if (!id) {
    id = (crypto.randomUUID?.() ?? `${Date.now()}-${Math.random()}`).replace(/-/g, "");
    localStorage.setItem(DEVICE_KEY, id);
  }
  return id;
}

function deviceName(): string {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua) ? "Edge" : /Firefox\//.test(ua) ? "Firefox" : /Chrome\//.test(ua) ? "Chrome" : /Safari\//.test(ua) ? "Safari" : "Browser";
  const os = /Windows/.test(ua) ? "Windows" : /Mac OS X/.test(ua) ? "macOS" : /Linux/.test(ua) ? "Linux" : "";
  return os ? `${browser} on ${os}` : browser;
}

let session: Session | null = loadSession();

function loadSession(): Session | null {
  try {
    const raw = localStorage.getItem(STORE_KEY);
    const s = raw ? (JSON.parse(raw) as Session) : null;
    return s?.token && s?.userId ? s : null;
  } catch {
    return null;
  }
}

export function getSession(): Session | null {
  return session;
}

export function setSession(s: Session | null) {
  session = s;
  if (s) localStorage.setItem(STORE_KEY, JSON.stringify(s));
  else localStorage.removeItem(STORE_KEY);
  window.dispatchEvent(new Event("jellytip-session"));
}

/** Update fields of the CURRENT session (same token and user) without announcing a session change: a person
 * switching accounts is "jellytip-session" and resets every per-user cache; this is "jellytip-session-meta". */
export function patchSession(expect: { token: string; userId: string }, patch: Partial<Pick<Session, "isAdmin" | "canManageSubtitles" | "limited">>): boolean {
  const next = applySessionPatch(session, expect, patch);
  if (!next) return false;
  session = next;
  localStorage.setItem(STORE_KEY, JSON.stringify(session));
  window.dispatchEvent(new Event(SESSION_META_EVENT));
  return true;
}

export function authHeader(token = session?.token): string {
  const parts = [`Client="${CLIENT}"`, `Device="${deviceName()}"`, `DeviceId="${deviceId()}"`, `Version="${VERSION}"`];
  if (token) parts.push(`Token="${token}"`);
  return `MediaBrowser ${parts.join(", ")}`;
}

export class HttpError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export async function jf<T = unknown>(path: string, init: RequestInit & { json?: unknown } = {}): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set("Authorization", authHeader());
  let body = init.body;
  if (init.json !== undefined) {
    headers.set("Content-Type", "application/json");
    body = JSON.stringify(init.json);
  }
  const res = await fetch(JF_BASE + path, { ...init, headers, body });
  if (res.status === 401 && session) {
    setSession(null); // token revoked: back to login
  }
  if (!res.ok) throw new HttpError(res.status, `${res.status} ${path.split("?")[0]}`);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export function qs(params: Record<string, string | number | boolean | undefined | null>): string {
  const u = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== null && v !== "") u.set(k, String(v));
  const s = u.toString();
  return s ? `?${s}` : "";
}

export function uid(): string {
  return session?.userId ?? "";
}

// ---------- auth ----------

interface AuthResult {
  AccessToken: string;
  User: { Id: string; Name: string; Policy?: { IsAdministrator?: boolean; EnableSubtitleManagement?: boolean; MaxParentalRating?: number | null; BlockedTags?: string[] | null; BlockUnratedItems?: string[] | null } };
}

function storeAuth(r: AuthResult) {
  setSession({ token: r.AccessToken, userId: r.User.Id, userName: r.User.Name, isAdmin: !!r.User.Policy?.IsAdministrator, canManageSubtitles: !!r.User.Policy?.EnableSubtitleManagement, limited: limitedFromSignIn(r.User.Policy) });
}

export async function login(username: string, password: string) {
  storeAuth(await jf<AuthResult>("/Users/AuthenticateByName", { method: "POST", json: { Username: username, Pw: password } }));
}

export async function quickConnectEnabled(): Promise<boolean> {
  try {
    return await jf<boolean>("/QuickConnect/Enabled");
  } catch {
    return false;
  }
}

export async function quickConnectInitiate(): Promise<{ Secret: string; Code: string }> {
  return jf("/QuickConnect/Initiate", { method: "POST" });
}

/** True once the code was approved on another device; then exchanges the secret for a session. */
export async function quickConnectPoll(secret: string): Promise<boolean> {
  const st = await jf<{ Authenticated: boolean }>(`/QuickConnect/Connect${qs({ Secret: secret })}`);
  if (!st.Authenticated) return false;
  storeAuth(await jf<AuthResult>("/Users/AuthenticateWithQuickConnect", { method: "POST", json: { Secret: secret } }));
  return true;
}

export async function logout() {
  try {
    await jf("/Sessions/Logout", { method: "POST" });
  } catch {
    /* token may already be gone */
  }
  setSession(null);
}

// ---------- items ----------

export const LIST_FIELDS = "Overview,Genres,ProviderIds,PrimaryImageAspectRatio";
export const DETAIL_FIELDS = "Overview,Genres,People,ProviderIds,MediaSources,ProductionLocations,Studios,Taglines,ChildCount";

export function getItem(id: string): Promise<Item> {
  return jf<Item>(`/Users/${uid()}/Items/${id}${qs({ Fields: DETAIL_FIELDS })}`);
}

export function getItems(params: Record<string, string | number | boolean | undefined>): Promise<ItemsResult> {
  return jf<ItemsResult>(`/Users/${uid()}/Items${qs({ Fields: LIST_FIELDS, EnableUserData: true, ...params })}`);
}

// The user's home-videos libraries, asked once per person (concurrent callers share the one in-flight request). Only a successful
// answer is kept: a failed views lookup is dropped at once (retried on the next resume fetch), so it never empties the row or sticks.
let homeLibs: { user: string; p: Promise<string[]> } | null = null;
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => (homeLibs = null));

function homeVideoLibraries(user: string): Promise<string[]> {
  if (homeLibs && homeLibs.user === user) return homeLibs.p;
  const entry = { user, p: jf<ItemsResult>(`/Users/${user}/Views`).then((v) => homeVideoLibraryIds(v.Items)) };
  homeLibs = entry;
  entry.p.catch(() => {
    if (homeLibs === entry) homeLibs = null;
  });
  return entry.p;
}

async function homeVideoResumeIds(): Promise<Set<string>> {
  try {
    const user = uid();
    const libs = await homeVideoLibraries(user);
    if (!libs.length) return new Set(); // no home-videos library: no further request
    const lists = await Promise.all(
      libs.map((lib) => jf<ItemsResult>(`/Users/${user}/Items/Resume${qs({ ParentId: lib, Limit: HOME_RESUME_CAP, EnableImages: false, EnableUserData: false, EnableTotalRecordCount: false })}`)),
    );
    return idSet(lists.flatMap((r) => r.Items.map((i) => i.Id)));
  } catch {
    return new Set(); // lookup failed: unfiltered, retried next time
  }
}

export async function resumeItems(): Promise<Item[]> {
  const LIMIT = 20;
  const homeIds = await homeVideoResumeIds();
  const r = await jf<ItemsResult>(`/Users/${uid()}/Items/Resume${qs({ Limit: LIMIT + homeIds.size, MediaTypes: "Video", Fields: LIST_FIELDS, EnableUserData: true })}`);
  return withoutHomeVideos(r.Items, homeIds, LIMIT);
}

export async function nextUp(): Promise<Item[]> {
  const r = await jf<ItemsResult>(`/Shows/NextUp${qs({ UserId: uid(), Limit: 20, Fields: LIST_FIELDS, EnableUserData: true })}`);
  return r.Items;
}

export async function similar(id: string): Promise<Item[]> {
  const r = await jf<ItemsResult>(`/Items/${id}/Similar${qs({ UserId: uid(), Limit: 16, Fields: LIST_FIELDS })}`);
  return r.Items;
}

export async function seasons(seriesId: string): Promise<Item[]> {
  const r = await jf<ItemsResult>(`/Shows/${seriesId}/Seasons${qs({ UserId: uid(), EnableUserData: true })}`);
  return r.Items;
}

export async function episodes(seriesId: string, seasonId?: string): Promise<Item[]> {
  const r = await jf<ItemsResult>(
    `/Shows/${seriesId}/Episodes${qs({ UserId: uid(), SeasonId: seasonId, Fields: "Overview,MediaSources", EnableUserData: true })}`,
  );
  return r.Items;
}

/** Every episode of a season, with Jellyfin's missing/unaired placeholders (LocationType "Virtual") when the server lists them. */
export async function episodesComplete(seriesId: string, seasonId: string): Promise<Item[]> {
  const r = await jf<ItemsResult>(
    `/Shows/${seriesId}/Episodes${qs({ UserId: uid(), SeasonId: seasonId, Fields: "Overview,MediaSources,LocationType,PremiereDate", EnableUserData: true })}`,
  );
  return r.Items;
}

/** Every episode of a series (all seasons), with the missing/unaired placeholders when the server lists them (split-series next). */
export async function seriesEpisodesComplete(seriesId: string): Promise<Item[]> {
  const r = await jf<ItemsResult>(`/Shows/${seriesId}/Episodes${qs({ UserId: uid(), Fields: "LocationType,PremiereDate", EnableUserData: true })}`);
  return r.Items;
}

export async function localTrailers(id: string): Promise<Item[]> {
  try {
    return await jf<Item[]>(`/Users/${uid()}/Items/${id}/LocalTrailers`);
  } catch {
    return [];
  }
}

export async function search(term: string): Promise<Item[]> {
  const r = await getItems({ SearchTerm: term, IncludeItemTypes: "Movie,Series,Episode", Recursive: true, Limit: 60 });
  return r.Items;
}

export async function setPlayed(id: string, played: boolean) {
  await jf(`/Users/${uid()}/PlayedItems/${id}`, { method: played ? "POST" : "DELETE" });
  window.dispatchEvent(new Event("jellytip-watched")); // Home's Continue Watching memo is stale now
}

export async function setFavorite(id: string, fav: boolean) {
  await jf(`/Users/${uid()}/FavoriteItems/${id}`, { method: fav ? "POST" : "DELETE" });
}

// ---------- images ----------

export interface ImageOpts {
  maxWidth?: number;
  maxHeight?: number;
  fillWidth?: number;
  fillHeight?: number;
  tag?: string;
  index?: number;
  quality?: number;
}

export function imageUrl(id: string, type: string, o: ImageOpts = {}): string {
  const path = o.index !== undefined ? `/Items/${id}/Images/${type}/${o.index}` : `/Items/${id}/Images/${type}`;
  return JF_BASE + path + qs({ tag: o.tag, maxWidth: o.maxWidth, maxHeight: o.maxHeight, fillWidth: o.fillWidth, fillHeight: o.fillHeight, quality: o.quality ?? 90 });
}

export function personImage(p: Person, height = 360): string | null {
  return p.PrimaryImageTag ? imageUrl(p.Id, "Primary", { tag: p.PrimaryImageTag, fillHeight: height, fillWidth: Math.round(height * 0.75) }) : null;
}

export function logoUrl(item: Item, maxWidth = 760): string | null {
  if (item.ImageTags?.Logo) return imageUrl(item.Id, "Logo", { tag: item.ImageTags.Logo, maxWidth });
  if (item.ParentLogoItemId && item.ParentLogoImageTag) return imageUrl(item.ParentLogoItemId, "Logo", { tag: item.ParentLogoImageTag, maxWidth });
  return null;
}

export const TICKS_PER_SECOND = 10_000_000;

export function runtimeText(ticks?: number): string | null {
  if (!ticks) return null;
  const min = Math.round(ticks / TICKS_PER_SECOND / 60);
  if (min < 60) return `${min}m`;
  return `${Math.floor(min / 60)}h ${min % 60}m`;
}
