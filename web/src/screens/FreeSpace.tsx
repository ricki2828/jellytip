// #/freespace (admins only): the biggest watched titles and titles that are also on IPTV; tick, confirm, delete one at a
// time. Nothing is ticked for you, nothing is deleted that was not ticked on screen when you confirmed. Logic: lib/freeSpace.ts.
import { useCallback, useEffect, useRef, useState } from "react";
import { fetchSpace, requestStop, runDeletes, runningNow, takeLastRun } from "../api/freeSpace";
import { refreshRecs } from "../api/recStore";
import { LoadError } from "../components/LoadError";
import { SheetClose, useEscapeClose } from "../components/BackArrow";
import { failureMessage } from "../lib/loadError";
import { back } from "../lib/router";
import { GIB, cautionText, filmsText, floorShare, gbText, headline, isSafest, keepKnown, pendingDelayMs, reasonLine, runSummaryText, safestKeys, sizeLine, toggle, totals, type Candidate, type RunState, type SpaceData } from "../lib/freeSpace";
import "../screens/iptv/iptv.css";
import "./FreeSpace.css";

type Load = { kind: "loading" } | { kind: "pending" } | { kind: "ok"; data: SpaceData } | { kind: "denied" } | { kind: "signedout" } | { kind: "error"; status: number };

const ROW_WORDS: Record<string, string> = { queued: "Waiting", deleting: "Deleting…", deleted: "Deleted", failed: "Failed" };

const MAX_POLLS = 8; // 3, 6, 12, 24, 30 ... s, then stop (Refresh is still there)
export function FreeSpace() {
  const [load, setLoad] = useState<Load>({ kind: "loading" });
  const [ticked, setTicked] = useState<Set<string>>(new Set());
  const [run, setRun] = useState<RunState | null>(null);
  const [confirm, setConfirm] = useState<Candidate[] | null>(null);
  const [freed, setFreed] = useState<string | null>(null);
  const alive = useRef(true);
  const attempt = useRef(0);
  const polls = useRef(0); // the background-rescan poll: its own counter so a fresh answer doesn't restart the backoff
  const timer = useRef<number | undefined>(undefined);
  const dataRef = useRef<SpaceData | null>(null);

  const get = useCallback(async (refresh = false) => {
    window.clearTimeout(timer.current);
    const r = await fetchSpace(refresh);
    if (!alive.current) return;
    if (r.kind === "ok") {
      attempt.current = 0;
      dataRef.current = r.data;
      setLoad(r);
      setTicked((t) => keepKnown(t, r.data.candidates));
    } else if (r.kind === "pending") {
      setLoad(r);
      const wait = pendingDelayMs(attempt.current++);
      const again = () => {
        if (!alive.current) return;
        if (document.hidden) return void document.addEventListener("visibilitychange", onVisible);
        void get();
      };
      const onVisible = () => {
        if (document.hidden) return;
        document.removeEventListener("visibilitychange", onVisible);
        again();
      };
      timer.current = window.setTimeout(again, wait);
    } else setLoad(r);
  }, []);

  useEffect(() => {
    alive.current = true;
    void get();
    return () => {
      alive.current = false;
      window.clearTimeout(timer.current);
      requestStop(); // leaving the page: the delete in flight finishes, nothing new starts
    };
  }, [get]);
  // Coming back: say what an earlier run did, and wait out one that is still finishing its last delete
  const [note, setNote] = useState<string | null>(() => {
    const l = takeLastRun();
    return l && l.halted ? runSummaryText(l.deleted) : null;
  });
  const [finishing, setFinishing] = useState(() => runningNow());
  useEffect(() => {
    if (!finishing) return;
    const i = window.setInterval(() => {
      if (runningNow()) return;
      setFinishing(false);
      const l = takeLastRun();
      if (l && l.halted) setNote(runSummaryText(l.deleted));
      void get();
    }, 1000);
    return () => window.clearInterval(i);
  }, [finishing, get]);

  // After a delete the server answers at once and rescans in the background (refreshing: true): ask again until it lands
  const refreshing = load.kind === "ok" && load.data.refreshing;
  useEffect(() => {
    if (!refreshing) {
      polls.current = 0;
      return;
    }
    if (polls.current >= MAX_POLLS) return; // give up quietly: Refresh is still there
    const wait = pendingDelayMs(polls.current++);
    const t = window.setTimeout(() => !document.hidden && alive.current && void get(), wait);
    return () => window.clearTimeout(t);
  }, [refreshing, load, get]);
  const data = load.kind === "ok" ? load.data : dataRef.current;
  const cs = data?.candidates ?? [];
  const busy = (!!run && run.phase === "running") || finishing;
  const t = data ? totals(cs, ticked, data.space) : null;

  const start = async (batch: Candidate[]) => {
    if (runningNow()) return; // one run for the whole app, however many taps or visits
    setConfirm(null);
    setFreed(null);
    setNote(null);
    const end = await runDeletes(batch.map((c) => ({ key: c.key, itemId: c.itemId })), (s) => alive.current && setRun(s));
    if (!end) return;
    if (alive.current) {
      setTicked((tk) => {
        const n = new Set(tk);
        for (const k of end.order) if (end.rows[k].state === "deleted") n.delete(k);
        return n;
      });
      attempt.current = 0;
      await get();
    }
    void refreshRecs(true); // the recorder's pause state may have changed
    const gone = end.order.filter((k) => end.rows[k].state === "deleted").length;
    const bytes = end.order.reduce((n, k) => n + (end.rows[k].freedBytes ?? 0), 0);
    if (!alive.current) return;
    takeLastRun();
    if (end.halted) setNote(runSummaryText(gone));
    else if (gone) setFreed(`Deleted ${filmsText(gone)}${bytes ? `, ${gbText(bytes)} freed` : ""}.`);
  };

  if (load.kind === "signedout") return <div className="freespace"><LoadError title="You are signed out" message="Sign in again to free up space." onBack={() => back("/home")} /></div>;
  if (load.kind === "denied") return <div className="freespace"><LoadError title="Admins only" message="Only admins can free up space on the server." onBack={() => back("/home")} /></div>;
  if (load.kind === "error" && !data) return <div className="freespace"><LoadError title="Couldn't load your library sizes" message={failureMessage(load.status)} onRetry={() => void get()} onBack={() => back("/manage")} /></div>;

  return (
    <div className="freespace">
      <h1 className="page-title">Free up space</h1>
      {data && (
        <section className="fs-head" aria-label="Free space">
          <p className="fs-headline">{headline(data.space)}</p>
          <div className="fs-bar" aria-hidden>
            <span className={`fs-free${floorShare(data.space) >= 1 ? " full" : ""}`} style={{ width: `${floorShare(data.space) * 100}%` }} />
            <span className="fs-add" style={{ width: `${(floorShare(data.space, (t?.bytes ?? 0) / GIB) - floorShare(data.space)) * 100}%` }} />
          </div>
          <p className={`fs-ticked${t?.enough ? " ok" : ""}`} role="status">
            {t && t.count > 0
              ? `Ticked: ${filmsText(t.count)}, ${gbText(t.bytes)}${t.projectedFreeGb != null ? ` → about ${Math.round(t.projectedFreeGb)} GB free` : ""}${t.enough ? ". Recording can start again." : ""}`
              : data.space.canRecord === true
                ? "Recording is on. Nothing needs to go."
                : data.space.canRecord === null || data.space.needGb == null
                  ? "Can't tell right now whether recording is on. You can still tick titles to free space."
                  : `Recording is paused. Tick titles below to free about ${Math.ceil(data.space.needGb)} GB.`}
          </p>
        </section>
      )}
      {(load.kind === "loading" || load.kind === "pending") && !data && <p className="iptv-hint" role="status">{load.kind === "pending" ? "Working out what can go…" : "Loading…"}</p>}
      {load.kind === "error" && data && (
        <p className="iptv-hint warn">
          {failureMessage(load.status)} Showing the last list.{" "}
          <button className="btn small" data-nav onClick={() => void get()}>
            Try again
          </button>
        </p>
      )}
      {data && (
        <>
          <div className="fs-tools">
            <button className="btn small" data-nav disabled={busy || !cs.some(isSafest)} onClick={() => setTicked(safestKeys(cs))}>
              Safest picks
            </button>
            <button className="btn small" data-nav disabled={busy || ticked.size === 0} onClick={() => setTicked(new Set())}>
              Clear
            </button>
            <button className="btn small" data-nav disabled={busy} onClick={() => void get(true)}>
              {data.refreshing ? "Refreshing…" : "Refresh"}
            </button>
            <span className="iptv-hint">Safest picks = on IPTV and already watched.</span>
          </div>
          {note && <p className="iptv-hint warn" role="status">{note}</p>}
          {freed && <p className="fs-done" role="status">{freed} {data.space.freeGb != null ? `About ${Math.round(data.space.freeGb)} GB free now.` : ""}</p>}
          {run?.phase === "stopped" && !run.halted && <p className="iptv-err" role="alert">Stopped after a problem. Nothing else was deleted; the rest are still ticked.</p>}
          {cs.length === 0 ? (
            <p className="iptv-hint">Nothing to suggest right now: no watched titles that are also on IPTV.</p>
          ) : (
            <ul className="fs-list">
              {cs.map((c) => {
                const row = run?.rows[c.key];
                return (
                  <li key={c.key} className={`fs-row${row ? " " + row.state : ""}`}>
                    <label>
                      <input
                        type="checkbox"
                        data-nav
                        checked={ticked.has(c.key)}
                        disabled={busy}
                        onChange={() => setTicked((tk) => toggle(tk, c.key))}
                        onKeyDown={(e) => {
                          // A TV remote's OK sends Enter, which does not toggle a checkbox by itself
                          if (e.key === "Enter" && !busy) {
                            e.preventDefault();
                            setTicked((tk) => toggle(tk, c.key));
                          }
                        }}
                      />
                      <span className="fs-main">
                        <span className="fs-title">
                          {c.title}
                          {c.year ? ` (${c.year})` : ""}
                        </span>
                        <span className="fs-size">{sizeLine(c)}</span>
                        <span className="fs-why">{reasonLine(c)}</span>
                        {c.cautions.length > 0 && <span className="fs-caution">{c.cautions.map(cautionText).join(" · ")}</span>}
                        {row && row.state !== "queued" && (
                          <span className={`fs-state ${row.state}`} role="status">
                            {ROW_WORDS[row.state]}
                            {row.state === "failed" && row.error ? `: ${row.error}` : ""}
                          </span>
                        )}
                      </span>
                    </label>
                  </li>
                );
              })}
            </ul>
          )}
          {data.other.length > 0 && (
            <section className="fs-other">
              <h2>Other space you could reclaim</h2>
              <ul>
                {data.other.map((o) => (
                  <li key={o.kind}>
                    {gbText(o.bytes)} · {o.note || o.kind}
                  </li>
                ))}
              </ul>
              <p className="iptv-hint">These can't be cleared from here yet.</p>
            </section>
          )}
        </>
      )}
      {data && t && t.count > 0 && !busy && (
        <div className="fs-bar-actions">
          <button className="btn danger primary" data-nav onClick={() => setConfirm(cs.filter((c) => ticked.has(c.key)))}>
            Delete {filmsText(t.count)} ({gbText(t.bytes)})
          </button>
        </div>
      )}
      {confirm && <ConfirmBatch batch={confirm} onClose={() => setConfirm(null)} onGo={() => void start(confirm)} />}
    </div>
  );
}

function ConfirmBatch({ batch, onClose, onGo }: { batch: Candidate[]; onClose: () => void; onGo: () => void }) {
  useEscapeClose(onClose);
  const bytes = batch.reduce((n, c) => n + c.sizeBytes, 0);
  return (
    <div className="livetv-sheet-back" onClick={onClose}>
      <div className="livetv-sheet fs-confirm" role="alertdialog" data-modal aria-label={`Delete ${filmsText(batch.length)}`} onClick={(e) => e.stopPropagation()}>
        <SheetClose onClose={onClose} />
        <p className="iptv-hint">Delete from server</p>
        <h2>
          {filmsText(batch.length)}, {gbText(bytes)}
        </h2>
        <ul className="fs-confirm-list">
          {batch.map((c) => (
            <li key={c.key}>
              {c.title}
              {c.year ? ` (${c.year})` : ""} · {gbText(c.sizeBytes)}
            </li>
          ))}
        </ul>
        <p>
          <strong>This cannot be undone.</strong> Radarr will not download them again.
        </p>
        <div className="buttons">
          <button className="btn" data-nav data-autofocus autoFocus onClick={onClose}>
            Cancel
          </button>
          <button className="btn danger" data-nav onClick={onGo}>
            Delete {filmsText(batch.length)} for good
          </button>
        </div>
      </div>
    </div>
  );
}
