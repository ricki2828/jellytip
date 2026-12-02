// "Free up space" (admin page): parse the server's list, say why each title is listed, selection and totals, and the
// sequential delete runner as a small state machine. Pure; tested in test/freeSpace.test.ts. Contract:
// GET /v1/admin/space (jellytip-freespace-server-report.md). Deletes use the existing per-title delete, one at a time.

export interface SpaceInfo {
  freeGb: number | null;
  usedGb: number | null;
  quotaGb: number | null;
  minFreeGb: number | null;
  /** null = the server could not tell (quota unavailable). */
  canRecord: boolean | null;
  needGb: number | null;
}
export interface Candidate {
  key: string;
  itemId: string;
  title: string;
  year: number | null;
  sizeBytes: number;
  resolution: string | null;
  hdr: string | null;
  rules: ("iptv" | "watched")[];
  lastPlayed: string | null;
  playedDateUnknown: boolean;
  iptvQuality: string | null;
  cautions: string[];
}
export interface OtherSpace {
  kind: string;
  bytes: number;
  note: string;
}
export interface SpaceData {
  space: SpaceInfo;
  candidates: Candidate[];
  safestBytes: number;
  allBytes: number;
  other: OtherSpace[];
  refreshing: boolean;
}
export type SpaceReply = { kind: "ok"; data: SpaceData } | { kind: "pending" } | { kind: "denied" } | { kind: "signedout" } | { kind: "error"; status: number };

const obj = (v: unknown): Record<string, unknown> | null => (v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null);
const numOrNull = (v: unknown) => (typeof v === "number" && isFinite(v) ? v : null);

export function parseSpaceInfo(raw: unknown): SpaceInfo {
  const s = obj(raw) ?? {};
  return { freeGb: numOrNull(s.freeGb), usedGb: numOrNull(s.usedGb), quotaGb: numOrNull(s.quotaGb), minFreeGb: numOrNull(s.minFreeGb), canRecord: typeof s.canRecord === "boolean" ? s.canRecord : null, needGb: numOrNull(s.needGb) };
}

function parseCandidate(raw: unknown): Candidate | null {
  const c = obj(raw);
  if (!c || typeof c.itemId !== "string" || !/^[0-9a-f]{32}$/i.test(c.itemId) || typeof c.title !== "string" || !c.title) return null;
  const size = numOrNull(c.sizeBytes);
  if (size == null || size <= 0) return null;
  const rules = (Array.isArray(c.rules) ? c.rules : []).filter((r): r is "iptv" | "watched" => r === "iptv" || r === "watched");
  const best = obj(c.iptvBest);
  return {
    key: typeof c.key === "string" && c.key ? c.key : c.itemId,
    itemId: c.itemId.toLowerCase(),
    title: c.title,
    year: numOrNull(c.year),
    sizeBytes: size,
    resolution: typeof c.resolution === "string" ? c.resolution : null,
    hdr: typeof c.hdr === "string" ? c.hdr : null,
    rules,
    lastPlayed: typeof c.lastPlayed === "string" ? c.lastPlayed : null,
    playedDateUnknown: c.playedDateUnknown === true,
    iptvQuality: best && typeof best.quality === "string" ? best.quality : rules.includes("iptv") ? "" : null,
    cautions: (Array.isArray(c.cautions) ? c.cautions : []).filter((x): x is string => typeof x === "string"),
  };
}

export function parseSpace(status: number, data: unknown): SpaceReply {
  if (status === 401) return { kind: "signedout" };
  if (status === 403) return { kind: "denied" };
  const d = obj(data);
  if (status === 202 || (status === 200 && d?.pending === true)) return { kind: "pending" };
  if (status !== 200 || !d) return { kind: "error", status };
  const cands = (Array.isArray(d.candidates) ? d.candidates : []).map(parseCandidate).filter((c): c is Candidate => !!c);
  cands.sort((a, b) => b.sizeBytes - a.sizeBytes);
  const t = obj(d.totals);
  return {
    kind: "ok",
    data: {
      space: parseSpaceInfo(d.space),
      candidates: cands,
      allBytes: numOrNull(t?.allBytes) ?? cands.reduce((n, c) => n + c.sizeBytes, 0),
      safestBytes: numOrNull(t?.safestBytes) ?? cands.filter(isSafest).reduce((n, c) => n + c.sizeBytes, 0),
      other: (Array.isArray(d.other) ? d.other : []).flatMap((o) => {
        const x = obj(o);
        return x && typeof x.kind === "string" && numOrNull(x.bytes) ? [{ kind: x.kind, bytes: x.bytes as number, note: typeof x.note === "string" ? x.note : "" }] : [];
      }),
      refreshing: d.refreshing === true,
    },
  };
}

// ---------- words ----------

/** The server's freeGb / needGb / minFreeGb come from the seedbox quota command in binary units (1024-based), so a "GB"
 *  is a GiB everywhere on this page; sizeBytes are plain bytes. Using one unit keeps the running total honest. */
export const GIB = 1024 ** 3;

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
/** "2024-03-03" -> "3 Mar 2024" (no locale: the same everywhere); null when not a date. */
export function dateText(iso: string | null): string | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? "");
  if (!m || +m[2] < 1 || +m[2] > 12) return null;
  return `${+m[3]} ${MONTHS[+m[2] - 1]} ${m[1]}`;
}

export const gbText = (bytes: number) => {
  const gb = bytes / GIB;
  return gb >= 10 ? `${Math.round(gb)} GB` : `${gb.toFixed(1)} GB`;
};

/** Why it is listed, in one plain line. */
export function reasonLine(c: Candidate): string {
  const parts: string[] = [];
  if (c.rules.includes("iptv")) parts.push(c.iptvQuality ? `Also on IPTV at ${c.iptvQuality}` : "Also on IPTV");
  if (c.rules.includes("watched")) {
    const d = dateText(c.lastPlayed);
    parts.push(d ? `Watched, last played ${d}` : "Watched, date unknown");
  }
  return parts.join(" · ");
}

/** Cautions, shown plainly (the server's words, tidied). */
export function cautionText(raw: string): string {
  const fav = /^favourite for (\d+) user/i.exec(raw);
  if (fav) return +fav[1] === 1 ? "Someone's favourite" : `A favourite of ${fav[1]} people`;
  if (/kids or family/i.test(raw)) return "Kids or family title";
  const col = /^part of collection:\s*(.+)$/i.exec(raw);
  if (col) return `Part of the ${col[1]} collection`;
  return raw.charAt(0).toUpperCase() + raw.slice(1);
}

export const isSafest = (c: Candidate) => c.rules.includes("iptv") && c.rules.includes("watched");
export const sizeLine = (c: Candidate) => [gbText(c.sizeBytes), c.resolution, c.hdr].filter(Boolean).join(" · ");

// ---------- selection and totals ----------

export const toggle = (ticked: ReadonlySet<string>, key: string): Set<string> => {
  const n = new Set(ticked);
  if (n.has(key)) n.delete(key);
  else n.add(key);
  return n;
};
export const safestKeys = (cs: Candidate[]): Set<string> => new Set(cs.filter(isSafest).map((c) => c.key));
/** Ticked keys that still exist in the list (a refresh may drop some). */
export const keepKnown = (ticked: ReadonlySet<string>, cs: Candidate[]): Set<string> => {
  const known = new Set(cs.map((c) => c.key));
  return new Set([...ticked].filter((k) => known.has(k)));
};

export interface Totals {
  count: number;
  bytes: number;
  /** Free space after deleting them (GB), null when free is unknown. */
  projectedFreeGb: number | null;
  /** True once the recorder's floor (plus the game allowance the server counted in needGb) is reached. */
  enough: boolean;
}
export function totals(cs: Candidate[], ticked: ReadonlySet<string>, space: SpaceInfo): Totals {
  let count = 0;
  let bytes = 0;
  for (const c of cs) if (ticked.has(c.key)) (count++, (bytes += c.sizeBytes));
  const projected = space.freeGb == null ? null : space.freeGb + bytes / GIB;
  const enough = space.needGb != null ? bytes / GIB >= space.needGb : space.minFreeGb != null && projected != null ? projected >= space.minFreeGb : false;
  return { count, bytes, projectedFreeGb: projected, enough };
}
export const filmsText = (n: number) => `${n} film${n === 1 ? "" : "s"}`;

/** The header sentence: "14 GB free; recording needs 40 GB". */
export function headline(s: SpaceInfo): string {
  if (s.freeGb == null) return "The server can't tell how much space is free right now.";
  const free = `${Math.round(s.freeGb)} GB free`;
  return s.minFreeGb != null ? `${free}; recording needs ${Math.round(s.minFreeGb)} GB` : free;
}
/** 0..1 share of the floor reached (for the bar). */
export function floorShare(s: SpaceInfo, extraGb = 0): number {
  if (s.freeGb == null || !s.minFreeGb) return 0;
  return Math.max(0, Math.min(1, (s.freeGb + extraGb) / s.minFreeGb));
}

// ---------- the sequential delete runner ----------

export type RowState = "queued" | "deleting" | "deleted" | "failed";
export interface RunState {
  /** The run was cut short (page left, tab hidden) rather than finished or failed. */
  halted?: boolean;
  order: string[]; // keys, snapshotted when the person confirmed
  rows: Record<string, { state: RowState; error?: string; freedBytes?: number }>;
  phase: "running" | "done" | "stopped";
}
export type DeleteResult = { ok: true; freedBytes: number } | { ok: false; error: string; status: number };

export const startRun = (keys: string[]): RunState => ({ order: [...keys], rows: Object.fromEntries(keys.map((k) => [k, { state: "queued" as RowState }])), phase: keys.length ? "running" : "done" });

/** The next key to delete, or null when none is left / the run stopped. */
export const nextKey = (r: RunState): string | null => (r.phase === "running" ? r.order.find((k) => r.rows[k].state === "queued") ?? null : null);

export function markDeleting(r: RunState, key: string): RunState {
  return { ...r, rows: { ...r.rows, [key]: { state: "deleting" } } };
}

/** A 404 means it is already gone: that counts as deleted. Any other failure stops the run and leaves the rest queued. */
export function applyResult(r: RunState, key: string, res: DeleteResult): RunState {
  let rows = r.rows;
  let phase: RunState["phase"] = r.phase;
  if (res.ok) rows = { ...rows, [key]: { state: "deleted", freedBytes: res.freedBytes } };
  else if (res.status === 404) rows = { ...rows, [key]: { state: "deleted", freedBytes: 0 } };
  else {
    rows = { ...rows, [key]: { state: "failed", error: res.error } };
    phase = "stopped";
  }
  const next: RunState = { ...r, rows, phase };
  if (next.phase === "running" && !next.order.some((k) => next.rows[k].state === "queued")) next.phase = "done";
  return next;
}

export const deletedKeys = (r: RunState) => r.order.filter((k) => r.rows[k].state === "deleted");

/** Run it: strictly one delete at a time. `del` throwing counts as an unexpected failure. `onState` sees every step. */
export async function runSequential(keys: string[], del: (key: string) => Promise<DeleteResult>, onState: (r: RunState) => void, shouldStop: () => boolean = () => false): Promise<RunState> {
  let r = startRun(keys);
  onState(r);
  for (let k = nextKey(r); k !== null; k = nextKey(r)) {
    if (shouldStop()) {
      r = { ...r, phase: "stopped", halted: true }; // checked before each next delete: the one in flight finishes, nothing new starts
      onState(r);
      break;
    }
    r = markDeleting(r, k);
    onState(r);
    let res: DeleteResult;
    try {
      res = await del(k);
    } catch {
      res = { ok: false, error: "The server can't be reached.", status: 0 };
    }
    r = applyResult(r, k, res);
    onState(r);
  }
  return r;
}

/** Words for a run that ended: "A delete run was stopped. 2 films were deleted." */
export function runSummaryText(deleted: number): string {
  return `A delete run was stopped. ${deleted === 1 ? "1 film was" : `${deleted} films were`} deleted.`;
}

/** Wait before asking again while the first scan runs: 3 s, doubling to 30 s. */
export const pendingDelayMs = (attempt: number) => Math.min(30_000, 3000 * 2 ** Math.max(0, attempt));

/** The note about the last delete run, kept for the next visit. A person switch clears it and bumps a generation so a run
 *  that finishes LATER cannot leave its note for the next person. */
export function createLastRun() {
  let last: { deleted: number; halted: boolean } | null = null;
  let gen = 0;
  return {
    begin(): number {
      last = null;
      return gen;
    },
    finish(token: number, v: { deleted: number; halted: boolean }) {
      if (token === gen) last = v;
    },
    onSession() {
      gen++;
      last = null;
    },
    take() {
      const l = last;
      last = null;
      return l;
    },
  };
}
