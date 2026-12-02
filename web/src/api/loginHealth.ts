// The person's IPTV login health: captured from the `login` key of any GET /v1/iptv/providers the app already makes
// (inbox, Live, Settings, IPTV lookups). This module makes NO request of its own. Per person; dropped on a session change.
import { useEffect, useState } from "react";
import { uid } from "./jellyfin";
import { createLoginStore, type Dismissal, type LoginHealth } from "../lib/loginHealth";

const EVENT = "jellytip-loginhealth";
const store = createLoginStore({ uid, storage: localStorage, now: Date.now });

/** `login` of a providers answer plus the person who made the request (captured BEFORE it was sent). */
export function noteLogin(raw: unknown, asker: string) {
  if (store.note(raw, asker)) window.dispatchEvent(new Event(EVENT));
}
export const loginNow = (): LoginHealth | null => store.now();

let askedAt = 0;
const ASK_EVERY_MS = 30 * 60_000;
/** Home asks the existing providers route at most once per 30 minutes when nothing else has (read-only: the server only reports what it already stored, it never calls the provider for this). */
export function shouldAsk(now: number): boolean {
  if (now - askedAt < ASK_EVERY_MS) return false;
  askedAt = now;
  return true;
}

window.addEventListener("jellytip-session", () => {
  askedAt = 0;
  store.clear();
  window.dispatchEvent(new Event(EVENT));
});

export function useLoginHealth(): LoginHealth | null {
  const [v, setV] = useState(() => store.now());
  useEffect(() => {
    const on = () => setV(store.now());
    on();
    window.addEventListener(EVENT, on);
    return () => window.removeEventListener(EVENT, on);
  }, []);
  return v;
}

export const readDismissal = (): Dismissal | null => store.readDismissal();
export const dismissLogin = (state: Dismissal["state"]) => store.dismiss(state);
