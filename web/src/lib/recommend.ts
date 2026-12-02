// Recommend to a friend (pure; tested in test/recommend.test.ts). Server contract: jellytip-recommend-server-report.md.
// Title and note are SENDER text: they are only ever rendered as text by React, never as HTML.
export const NOTE_MAX = 200;

export type Media = "movie" | "series";
export interface Friend {
  id: string;
  name: string;
}
export interface Available {
  library: string | null;
  iptv: boolean;
}
export interface RecIn {
  id: string;
  from: Friend;
  media: Media;
  tmdbId: number;
  title: string;
  year: number | null;
  note: string;
  createdAt: number;
  read: boolean;
  /** null = the lookup failed: say nothing about it. */
  available: Available | null;
}
export interface RecOut {
  id: string;
  to: Friend;
  media: Media;
  tmdbId: number;
  title: string;
  year: number | null;
  note: string;
  createdAt: number;
}

const str = (v: unknown): string => (typeof v === "string" ? v : "");
const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);
const person = (v: unknown): Friend | null => {
  const o = v as { id?: unknown; name?: unknown } | null;
  return o && typeof o.id === "string" && o.id ? { id: o.id, name: str(o.name) || "A friend" } : null;
};
const media = (v: unknown): Media | null => (v === "movie" ? "movie" : v === "series" || v === "tv" || v === "show" ? "series" : null);
const arr = (v: unknown): unknown[] => (Array.isArray(v) ? v : []);

export function parseFriends(data: unknown): Friend[] {
  return arr((data as { friends?: unknown } | null)?.friends).map(person).filter((f): f is Friend => !!f);
}

function base(o: Record<string, unknown>) {
  const m = media(o.media);
  const tmdb = num(o.tmdbId);
  const id = str(o.id);
  if (!m || !tmdb || !id || !str(o.title)) return null;
  return { id, media: m, tmdbId: tmdb, title: str(o.title), year: num(o.year), note: str(o.note), createdAt: num(o.createdAt) ?? 0 };
}

export function parseInbox(data: unknown): { items: RecIn[]; unread: number } {
  const items: RecIn[] = [];
  for (const r of arr((data as { recommendations?: unknown } | null)?.recommendations)) {
    const o = r as Record<string, unknown>;
    const b = base(o);
    const from = person(o.from);
    if (!b || !from) continue;
    const a = o.available as { library?: unknown; iptv?: unknown } | null | undefined;
    const available: Available | null = a && typeof a === "object" ? { library: typeof a.library === "string" && a.library ? a.library : null, iptv: a.iptv === true } : null;
    items.push({ ...b, from, read: o.read === true, available });
  }
  return { items, unread: items.filter((i) => !i.read).length };
}

export function parseOutbox(data: unknown): RecOut[] {
  const out: RecOut[] = [];
  for (const r of arr((data as { recommendations?: unknown } | null)?.recommendations)) {
    const o = r as Record<string, unknown>;
    const b = base(o);
    const to = person(o.to);
    if (b && to) out.push({ ...b, to });
  }
  return out;
}

// ---------- the form ----------
export const clampNote = (s: string): string => s.slice(0, NOTE_MAX);
export const noteLeft = (s: string): number => NOTE_MAX - s.length;

/** "on" = the route answered; "off" = kids (403) or a server without it (404/501): no button, no error; "unknown" = could not tell. */
export type Feature = "on" | "off" | "unknown";
export const featureOf = (status: number): Feature => (status === 200 ? "on" : status === 403 || status === 404 || status === 501 ? "off" : "unknown");

// ---------- words ----------
export const availabilityText = (a: Available | null): string | null => (a == null ? null : a.library || a.iptv ? "Available for you" : "Not in your library yet");
export const sentText = (name: string): string => `Sent to ${name}`;
/** The server already had it (a repeat of a live one): say so, not "Sent". */
export const alreadySentText = (name: string): string => `You already sent this to ${name}.`;

/** `maybeSent`: a timeout or 5xx can arrive after the server saved it, so the person may retry (the same request is reused). */
export function sendFailure(status: number, serverError?: string | null): { text: string; maybeSent: boolean } {
  if (status === 0 || status >= 500) return { text: "It may not have sent. Tap Send again: it won't send twice.", maybeSent: true };
  if (status === 429) return { text: "You've sent a lot of recommendations today. Try again tomorrow.", maybeSent: false };
  if (status === 400) return { text: badRequestText(serverError), maybeSent: false };
  if (status === 401) return { text: "You're signed out. Sign in again.", maybeSent: false };
  if (status === 403 || status === 404) return { text: "Recommending isn't available right now.", maybeSent: false };
  return { text: "Couldn't send. Try again.", maybeSent: false };
}

/** The server's 400 says which field it refused (its own words, never shown): friend, note, title; anything else is neutral. */
export function badRequestText(e?: string | null): string {
  const t = (e ?? "").toLowerCase();
  if (/pick a friend/.test(t)) return "That friend can't be picked. Choose someone else.";
  if (/\bnote\b/.test(t)) return "That note is too long.";
  if (/\btitle\b/.test(t)) return "That title can't be sent.";
  return "Couldn't send that.";
}

// ---------- opening a received one ----------
export type Target = { kind: "library"; id: string } | { kind: "iptv" } | { kind: "search"; q: string };
export function openTarget(r: RecIn): Target {
  if (r.available?.library) return { kind: "library", id: r.available.library };
  if (r.available?.iptv && r.media === "movie") return { kind: "iptv" };
  return { kind: "search", q: r.title };
}

// ---------- one send at a time ----------
export interface SendBody {
  to: string;
  media: Media;
  tmdbId: number;
  title: string;
  year?: number;
  note?: string;
}
export type SendResult = { ok: true; existing: boolean } | { ok: false; status: number; text: string; maybeSent: boolean };
type Post = (body: SendBody) => Promise<{ status: number; data?: unknown }>;

/** Double tap = one POST (same friend + title share the pending promise). After a timeout/5xx the SAME body is kept and a retry
 *  reuses it; after success a further tap answers from memory. `reset()` when the sheet closes. */
export function createSender(post: Post) {
  type E = { body: SendBody; p: Promise<SendResult> | null; done: SendResult | null };
  const m = new Map<string, E>();
  const key = (b: SendBody) => `${b.to}|${b.media}|${b.tmdbId}`;
  function send(body: SendBody): Promise<SendResult> {
    const k = key(body);
    let e = m.get(k);
    if (e?.done) return Promise.resolve(e.done);
    if (e?.p) return e.p;
    if (!e) m.set(k, (e = { body, p: null, done: null }));
    const entry = e;
    entry.p = post(entry.body).then(
      (a): SendResult => {
        entry.p = null;
        if (a.status === 200) {
          const r: SendResult = { ok: true, existing: (a.data as { existing?: unknown } | null)?.existing === true };
          entry.done = r;
          return r;
        }
        const f = sendFailure(a.status, (a.data as { error?: unknown } | null)?.error as string | undefined);
        if (!f.maybeSent) m.delete(k);
        return { ok: false, status: a.status, ...f };
      },
      () => {
        entry.p = null;
        return { ok: false, status: 0, ...sendFailure(0) };
      },
    );
    return entry.p;
  }
  return { send, reset: () => m.clear(), pending: (b: SendBody) => !!m.get(key(b)) && !m.get(key(b))!.done };
}
