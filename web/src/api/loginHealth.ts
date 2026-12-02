// The person's IPTV login health: captured from the `login` key of any GET /v1/iptv/providers the app already makes
// (inbox, Live, Settings, IPTV lookups). This module makes NO request of its own. Per person; dropped on a session change.
import { useEffect, useState } from "react";
import { uid } from "./jellyfin";
import { dayOf, parseDismissal, parseLogin, type Dismissal, type LoginHealth } from "../lib/loginHealth";

const EVENT = "jellytip-loginhealth";
let current: LoginHealth | null = null;

/** Called with the `login` value of a providers answer (absent/unreadable = null). */
export function noteLogin(raw: unknown) {
  const next = parseLogin(raw);
  if (JSON.stringify(next) === JSON.stringify(current)) return;
  current = next;
  window.dispatchEvent(new Event(EVENT));
}
export const loginNow = () => current;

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
  current = null;
  window.dispatchEvent(new Event(EVENT));
});

export function useLoginHealth(): LoginHealth | null {
  const [v, setV] = useState(current);
  useEffect(() => {
    const on = () => setV(current);
    on();
    window.addEventListener(EVENT, on);
    return () => window.removeEventListener(EVENT, on);
  }, []);
  return v;
}

const key = () => `jellytip.loginwarn.${uid()}`;
export const readDismissal = (): Dismissal | null => {
  try {
    return parseDismissal(localStorage.getItem(key()));
  } catch {
    return null;
  }
};
export function dismissLogin(state: Dismissal["state"]) {
  try {
    localStorage.setItem(key(), JSON.stringify({ state, day: dayOf(Date.now()) }));
  } catch {
    /* private mode: it just shows again */
  }
}
