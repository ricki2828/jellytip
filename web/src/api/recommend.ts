// Recommend to a friend: /v1/me/friends, /v1/me/recommend, /v1/me/recommendations. Companion calls only (the person's own
// token); nothing here touches a provider or opens a stream. The server answers 403 for kids and 404 before it is deployed:
// both mean "no button, no error".
import { useEffect, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { createSender, featureOf, parseFriends, parseInbox, parseOutbox, type Feature, type Friend, type RecIn, type RecOut, type SendBody } from "../lib/recommend";

const EVENT = "jellytip-recommend";
let feature: Feature | null = null; // null = not asked yet this session
let friendsCache: Friend[] | null = null;
let ask: Promise<void> | null = null;
let who = "";
let askedAt = 0;
const UNKNOWN_RETRY_MS = 5 * 60_000; // an unknown answer (network, 5xx, 401) is not asked again by every details page

const reset = () => {
  box = null;
  boxErr = null;
  boxAt = 0;
  boxP = null;
  boxGen++;
  askedAt = 0;
  feature = null;
  friendsCache = null;
  ask = null;
  who = getSession()?.userId ?? ""; // the person now signed in (a listener that re-asks must not reset again)
  sender.reset();
  window.dispatchEvent(new Event(EVENT));
};
window.addEventListener("jellytip-session", reset);

export type FriendsReply = { feature: Feature; status: number; friends: Friend[] };

/** One friends read per person per visit (the button, the picker and the Inbox share it). `force` asks again after a failure. */
export function loadFriends(force = false): Promise<FriendsReply> {
  const me = getSession()?.userId ?? "";
  if (!me) return Promise.resolve({ feature: "off", status: 401, friends: [] });
  if (who !== me) {
    reset();
    who = me;
  }
  if (!force && feature && feature !== "unknown" && friendsCache) return Promise.resolve({ feature, status: 200, friends: friendsCache });
  if (!force && feature === "unknown" && Date.now() - askedAt < UNKNOWN_RETRY_MS) return Promise.resolve({ feature, status: 0, friends: [] });
  if (!force && feature === "off") return Promise.resolve({ feature, status: 403, friends: [] });
  if (ask && !force) return ask.then(() => ({ feature: feature ?? "unknown", status: feature === "on" ? 200 : 0, friends: friendsCache ?? [] }));
  askedAt = Date.now();
  const run = companionCall("GET", "v1/me/friends", undefined, { timeoutMs: 15_000 }).then((a) => {
    if (who !== me) return;
    feature = featureOf(a.status);
    friendsCache = a.status === 200 ? parseFriends(a.data) : null;
    window.dispatchEvent(new Event(EVENT));
  });
  ask = run.finally(() => (ask = null));
  return run.then(() => ({ feature: feature ?? "unknown", status: feature === "on" ? 200 : feature === "off" ? 403 : 0, friends: friendsCache ?? [] }));
}

/** Whether to show the Recommend button at all. Asks once, only when a page that could show it opens. */
export function useRecommendFeature(enabled = true): Feature | null {
  const [f, setF] = useState<Feature | null>(feature);
  useEffect(() => {
    if (!enabled) return;
    let alive = true;
    const on = () => {
      if (!alive) return;
      setF(feature);
      // A person switch cleared it: ask again for the new person (kids / signed out still end as "off", so nothing shows)
      if (feature === null) void loadFriends().then((r) => alive && setF(r.feature));
    };
    window.addEventListener(EVENT, on);
    void loadFriends().then((r) => alive && setF(r.feature));
    return () => {
      alive = false;
      window.removeEventListener(EVENT, on);
    };
  }, [enabled]);
  return f;
}

const sender = createSender((body) => companionCall("POST", "v1/me/recommend", body, { timeoutMs: 20_000 }));
export const sendRecommendation = sender.send;
export const sendPending = sender.pending;
export const resetSending = sender.reset;
export type { SendBody };

export type Read<T> = { ok: true; data: T } | { ok: false; status: number };

// ---- the person's recommendations, read ONCE and shared by the Inbox page and the nav badge ----
export type Box = { inn: RecIn[]; out: RecOut[] };
let box: Box | null = null;
let boxErr: number | null = null;
let boxAt = 0;
let boxP: Promise<void> | null = null;
let boxGen = 0; // bumped on a person switch: a previous person's late answer must not fill the next person's list
const BOX_FRESH_MS = 15 * 60_000; // the same pace as the availability inbox

export function refreshRecBox(force = false): Promise<void> {
  if (boxP) return boxP;
  if (!force && box && Date.now() - boxAt < BOX_FRESH_MS) return Promise.resolve();
  const gen = boxGen;
  boxP = Promise.all([receivedRecs(), sentRecs()])
    .then(([a, b]) => {
      if (gen !== boxGen) return;
      if (a.ok && b.ok) {
        box = { inn: a.data.items, out: b.data };
        boxErr = null;
        boxAt = Date.now();
      } else boxErr = !a.ok ? a.status : !b.ok ? b.status : 0;
      window.dispatchEvent(new Event(EVENT));
    })
    .finally(() => {
      if (gen === boxGen) boxP = null;
    });
  return boxP;
}
/** Change the shared list in place (a row read, dismissed, retracted) without another read. */
export function patchRecBox(fn: (b: Box) => Box) {
  if (!box) return;
  box = fn(box);
  window.dispatchEvent(new Event(EVENT));
}
export const unreadRecs = (): number => (box ? box.inn.filter((r) => !r.read).length : 0);

/** The shared list. `err` = the last read failed (null when fine or not read yet). */
export function useRecBox(): { box: Box | null; err: number | null } {
  const [, tick] = useState(0);
  useEffect(() => {
    const on = () => tick((n) => n + 1);
    window.addEventListener(EVENT, on);
    return () => window.removeEventListener(EVENT, on);
  }, []);
  return { box, err: boxErr };
}

/** Unread count for the nav badge. Looks once at app start (at most every 15 min, like the inbox) and only when the feature is on:
 *  nothing for kids or a server without it. No polling. */
export function useRecUnread(): number {
  const feature = useRecommendFeature();
  const { box: b } = useRecBox();
  useEffect(() => {
    if (feature === "on") void refreshRecBox();
  }, [feature]);
  return feature === "on" && b ? b.inn.filter((r) => !r.read).length : 0;
}

/** The inbox side: null feature = off (no section, no error). */
async function receivedRecs(): Promise<Read<{ items: RecIn[]; unread: number }>> {
  const a = await companionCall("GET", "v1/me/recommendations?box=in", undefined, { timeoutMs: 15_000 });
  return a.status === 200 ? { ok: true, data: parseInbox(a.data) } : { ok: false, status: a.status };
}
async function sentRecs(): Promise<Read<RecOut[]>> {
  const a = await companionCall("GET", "v1/me/recommendations?box=out", undefined, { timeoutMs: 15_000 });
  return a.status === 200 ? { ok: true, data: parseOutbox(a.data) } : { ok: false, status: a.status };
}
/** read / dismiss (recipient) and retract (sender): repeating one is fine on the server. Returns the HTTP status. */
export async function actOnRec(id: string, what: "read" | "dismiss" | "retract"): Promise<number> {
  return (await companionCall("POST", `v1/me/recommendations/${encodeURIComponent(id)}/${what}`, {}, { timeoutMs: 15_000 })).status;
}
