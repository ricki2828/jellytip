// IPTV login health (feature B): what the server's additive `login` key on GET /v1/iptv/providers says, in words, and when
// to say it. Pure; tested in test/loginHealth.test.ts. We only READ the field: no probe, no retry, no stream open. The
// server's own `message` is not used (the web writes the same plain sentences as the TV app) and never names a login or host.

export type LoginState = "ok" | "expiring" | "expired" | "refused" | "down" | "unknown";
export interface LoginHealth {
  state: LoginState;
  daysLeft: number | null;
  expiresAt: number | null;
  checkedAt: number | null;
}

const STATES: LoginState[] = ["ok", "expiring", "expired", "refused", "down", "unknown"];

/** null = the field is absent or unreadable (an older server): show nothing. */
export function parseLogin(raw: unknown): LoginHealth | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  if (!STATES.includes(o.state as LoginState)) return null;
  const n = (v: unknown) => (typeof v === "number" && isFinite(v) ? v : null);
  return { state: o.state as LoginState, daysLeft: n(o.daysLeft), expiresAt: n(o.expiresAt), checkedAt: n(o.checkedAt) };
}

/** "Your IPTV login expires in 5 days." */
export function expiringText(daysLeft: number | null): string {
  const d = daysLeft == null ? 0 : Math.max(0, Math.floor(daysLeft));
  return d < 1 ? "Your IPTV login expires in less than a day." : d === 1 ? "Your IPTV login expires in 1 day." : `Your IPTV login expires in ${d} days.`;
}

const EXPIRED = "Your IPTV login has expired. Live TV and IPTV films are off until it is renewed.";
const REFUSED = "Your IPTV login was refused. Live TV and IPTV films are off until it is fixed.";
const DOWN = "The IPTV provider isn't answering right now.";

/** A state that needs a card where IPTV content would be (not just a line). */
export const isBlocking = (l: LoginHealth | null): l is LoginHealth => !!l && (l.state === "expired" || l.state === "refused" || l.state === "down");
/** Expired or refused: no automatic stream retries; only the person's own Try again. */
export const stopsAutoRetry = (l: LoginHealth | null, nowMs: number = Date.now()): boolean => !!l && (l.state === "expired" || l.state === "refused") && recent(l, nowMs);

/** The check is recent enough to speak for the login today. The server does not refresh a stored refusal after a successful play
 *  (it clears only when the login is edited), so an old one must not silence a login that works. checkedAt is epoch seconds. */
export const RECENT_S = 12 * 3600;
export const recent = (l: LoginHealth, nowMs: number): boolean => l.checkedAt != null && nowMs / 1000 - l.checkedAt < RECENT_S;

/** Does this failure sentence get replaced by the login card text? Only a login failure the server already told apart
 *  (provider_auth: refused/expired; provider_unreachable: down), and only on a recent check. A decode fault never is. */
export function explainsFailure(l: LoginHealth | null, code: string | null | undefined, nowMs: number = Date.now()): l is LoginHealth {
  if (!l || !recent(l, nowMs)) return false;
  if (code === "provider_auth") return l.state === "expired" || l.state === "refused";
  if (code === "provider_unreachable") return l.state === "down";
  return false;
}

/** `shared`: the login belongs to someone else (a friend's), so it is "The IPTV login", not "Your". */
export function cardText(l: LoginHealth, shared = false): { title: string; message: string } {
  const r = cardTextOwn(l);
  return shared ? { ...r, message: r.message.replace("Your IPTV login", "The IPTV login") } : r;
}
function cardTextOwn(l: LoginHealth): { title: string; message: string } {
  if (l.state === "expired") return { title: "IPTV is off", message: EXPIRED };
  if (l.state === "refused") return { title: "IPTV is off", message: REFUSED };
  return { title: "IPTV provider is down", message: DOWN };
}

/** Home: only the expiring line (the blocking states have their own cards where the content would be). */
export function homeText(l: LoginHealth | null): string | null {
  return l && l.state === "expiring" ? expiringText(l.daysLeft) : null;
}

/** Settings: always something once we know; "Not checked yet" for unknown or absent. */
export function settingsText(l: LoginHealth | null): string {
  if (!l || l.state === "unknown") return "Not checked yet";
  if (l.state === "ok") return "Your IPTV login is working.";
  if (l.state === "expiring") return expiringText(l.daysLeft);
  return cardText(l).message;
}

// ---------- the dismissable Home line: once per day per state per person ----------

export interface Dismissal {
  state: LoginState;
  day: string;
}
/** Local calendar day, "2026-12-02". */
export const dayOf = (now: number): string => {
  const d = new Date(now);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
};
export function showHomeLine(l: LoginHealth | null, dismissed: Dismissal | null, now: number): boolean {
  if (!homeText(l)) return false;
  return !(dismissed && dismissed.state === l!.state && dismissed.day === dayOf(now));
}
export function parseDismissal(raw: string | null): Dismissal | null {
  try {
    const o = raw ? (JSON.parse(raw) as Partial<Dismissal>) : null;
    return o && STATES.includes(o.state as LoginState) && typeof o.day === "string" ? { state: o.state as LoginState, day: o.day } : null;
  } catch {
    return null;
  }
}

/** Dismissal keys to delete when writing today's: any other day's, and unreadable ones (other people's keys included, so the store never grows). */
export function staleKeys(entries: [string, string | null][], today: string): string[] {
  return entries.filter(([, raw]) => parseDismissal(raw)?.day !== today).map(([k]) => k);
}

export interface Store {
  getItem(k: string): string | null;
  setItem(k: string, v: string): void;
  removeItem(k: string): void;
  key(i: number): string | null;
  readonly length: number;
}
const PREFIX = "jellytip.loginwarn.";
/** Login health per signed-in person. `uid` is read live; an answer is filed under the person who asked, never the current one. */
export function createLoginStore(d: { uid: () => string; storage: Store; now: () => number }) {
  let held: { owner: string; health: LoginHealth | null } | null = null;
  const mine = (): LoginHealth | null => (held && held.owner === d.uid() ? held.health : null);
  return {
    /** Returns true when the visible state changed. A late answer for a person who is no longer signed in is dropped. */
    note(raw: unknown, asker: string): boolean {
      if (!asker || asker !== d.uid()) return false;
      const next = parseLogin(raw);
      if (held && held.owner === asker && JSON.stringify(next) === JSON.stringify(held.health)) return false;
      held = { owner: asker, health: next };
      return true;
    },
    now: mine,
    clear() {
      held = null;
    },
    readDismissal(): Dismissal | null {
      try {
        return d.uid() ? parseDismissal(d.storage.getItem(PREFIX + d.uid())) : null;
      } catch {
        return null;
      }
    },
    dismiss(state: LoginState) {
      try {
        if (!d.uid()) return;
        const today = dayOf(d.now());
        const keys: [string, string | null][] = [];
        for (let i = 0; i < d.storage.length; i++) {
          const k = d.storage.key(i);
          if (k && k.startsWith(PREFIX)) keys.push([k, d.storage.getItem(k)]);
        }
        for (const k of staleKeys(keys, today)) d.storage.removeItem(k);
        d.storage.setItem(PREFIX + d.uid(), JSON.stringify({ state, day: today }));
      } catch {
        /* private mode: it just shows again */
      }
    },
  };
}
