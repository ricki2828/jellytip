// Search fixes 1-3 (contract ~/ai/plans/jellytip-searchfix-contract-20261218.md), client side. Pure and tested (web/test/searchFix.test.ts).
// Every field is additive: a server without it gives null / absent and the screen behaves as before.

/** Typeahead waits this long after the last keystroke before asking the server (Enter bypasses it). */
export const TYPEAHEAD_DEBOUNCE_MS = 250;
/** ask/chat answered `busy`: this many automatic re-sends, then "Chat is busy, try again". */
export const MAX_BUSY_RETRIES = 3;
export const BUSY_TEXT = "Chat is busy, try again";
export const BUSY_DEFAULT_MS = 2000;

const isObj = (x: unknown): x is Record<string, unknown> => !!x && typeof x === "object" && !Array.isArray(x);

/** `escalate` on /v1/search and /v1/find: the server says "no hits, ask the chat this instead". */
export interface Escalate {
  to: "ask";
  q: string;
}
export function parseEscalate(raw: unknown): Escalate | null {
  if (!isObj(raw) || raw.to !== "ask" || typeof raw.q !== "string") return null;
  const q = raw.q.replace(/\s+/g, " ").trim();
  return q ? { to: "ask", q } : null;
}
/** `qFixed`: the server's normalised query (null = nothing was changed). */
export const parseQFixed = (raw: unknown): string | null => (typeof raw === "string" && raw.trim() ? raw.trim() : null);

/** The auto-escalation text, or null: only when the server asked for it and nothing was found, once per text. */
export function escalationFor(escalate: Escalate | null, hasHits: boolean, already: string | null): string | null {
  if (!escalate || hasHits) return null;
  return already != null && already === escalate.q ? null : escalate.q;
}

/** `relaxedYears` on an ask/chat answer: the year range the server widened. */
export interface RelaxedYears {
  from: [number, number];
  to: [number, number];
}
const pair = (v: unknown): [number, number] | null =>
  Array.isArray(v) && v.length === 2 && v.every((n) => typeof n === "number" && Number.isFinite(n)) ? [v[0] as number, v[1] as number] : null;
export function parseRelaxedYears(raw: unknown): RelaxedYears | null {
  if (!isObj(raw)) return null;
  const from = pair(raw.from);
  const to = pair(raw.to);
  return from && to ? { from, to } : null;
}
const span = (p: [number, number]) => (p[0] === p[1] ? `${p[0]}` : `${p[0]}\u2013${p[1]}`);
/** "Showing 2025–2027 (you asked for 2026)". */
export const relaxedYearsText = (r: RelaxedYears): string => `Showing ${span(r.to)} (you asked for ${span(r.from)})`;

/** Delay before re-sending a busy turn: the server's hint, kept in a sane range. */
export const busyDelayMs = (retryAfterMs: unknown): number =>
  typeof retryAfterMs === "number" && Number.isFinite(retryAfterMs) ? Math.min(10_000, Math.max(500, Math.round(retryAfterMs))) : BUSY_DEFAULT_MS;

/**
 * The text to auto-ask the chat, or null. Only for an EXPLICIT submit of these words (Enter, deep link, recent/try chip, suggestion
 * pick), never for a typeahead pause (`explicit` is the last explicitly submitted text, `term` what was searched), only when the plain
 * results are showing and chat is on, and never for a text already asked or declined ("Just search for this" sets `already`).
 */
export function escalateGate(o: { escalate: Escalate | null; hasHits: boolean; explicit: boolean; already: string | null; chatOff: boolean; view: string; chatPending: boolean }): string | null {
  if (!o.explicit || o.chatOff || o.view !== "search" || o.chatPending) return null;
  return escalationFor(o.escalate, o.hasHits, o.already);
}

/** The server's own "years relaxed" note is on screen (then our relaxedYears line would repeat it). Exact code match. */
export const hasRelaxedNote = (notes: { code: string; text: string }[]): boolean => notes.some((n) => n.code === "relaxed_years" && n.text.trim() !== "");

/** "Showing results for ..." line for a corrected query (never when it equals what was typed). */
export const fixedLine = (typed: string, qFixed: string | null): string | null =>
  qFixed && qFixed.trim().toLowerCase() !== typed.trim().toLowerCase() ? `Showing results for \u201c${qFixed}\u201d` : null;
