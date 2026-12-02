// The Inbox part of "Recommend to a friend": what friends sent (Open / Dismiss) and what the person sent (Retract).
// Nothing here is shown when the feature is off (kids 403, server without it): no error either.
import { useCallback, useEffect, useRef, useState } from "react";
import { actOnRec, receivedRecs, sentRecs, useRecommendFeature } from "../api/recommend";
import { iptvMovieFor } from "../api/movieIptv";
import { availabilityText, openTarget, type RecIn, type RecOut } from "../lib/recommend";
import { ago } from "../lib/inbox";
import { describeError } from "../lib/loadError";
import { vodPath } from "../lib/iptvVod";
import { go } from "../lib/router";
import { LoadError } from "./LoadError";
import "./RecommendSheet.css";

type State = { kind: "loading" } | { kind: "ok"; inn: RecIn[]; out: RecOut[] } | { kind: "error"; status: number };

export function RecommendInbox({ markAll }: { markAll?: number }) {
  const feature = useRecommendFeature();
  const [st, setSt] = useState<State>({ kind: "loading" });
  const [msg, setMsg] = useState<string | null>(null);
  const alive = useRef(true);
  const get = useCallback(async () => {
    const [a, b] = await Promise.all([receivedRecs(), sentRecs()]);
    if (!alive.current) return;
    if (a.ok && b.ok) setSt({ kind: "ok", inn: a.data.items, out: b.data });
    else setSt({ kind: "error", status: (!a.ok ? a.status : !b.ok ? b.status : 0) });
  }, []);
  useEffect(() => {
    alive.current = true;
    if (feature === "on") void get();
    return () => {
      alive.current = false;
    };
  }, [feature, get]);
  // "Mark all read" on the page marks these too
  useEffect(() => {
    if (!markAll || st.kind !== "ok") return;
    for (const r of st.inn) if (!r.read) void actOnRec(r.id, "read");
    setSt({ ...st, inn: st.inn.map((r) => ({ ...r, read: true })) });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [markAll]);

  if (feature !== "on") return null;
  if (st.kind === "loading") return null;
  if (st.kind === "error") {
    if (st.status === 403 || st.status === 404 || st.status === 501) return null;
    return <LoadError inline title="Couldn't load recommendations" message={describeError({ status: st.status })} onRetry={() => void get()} />;
  }
  if (st.inn.length === 0 && st.out.length === 0) return null;

  const drop = async (id: string, what: "dismiss" | "retract") => {
    const s = await actOnRec(id, what);
    if (!alive.current) return;
    // 404 = it is already gone (retracted or dismissed elsewhere): the same end state
    if (s === 200 || s === 404) {
      setMsg(null);
      setSt((cur) => (cur.kind === "ok" ? { ...cur, inn: cur.inn.filter((r) => r.id !== id), out: cur.out.filter((r) => r.id !== id) } : cur));
    } else setMsg(s === 0 || s >= 500 ? "That may not have gone through. Try again." : "Couldn't do that. Try again.");
  };
  const open = async (r: RecIn) => {
    void actOnRec(r.id, "read");
    setSt((cur) => (cur.kind === "ok" ? { ...cur, inn: cur.inn.map((x) => (x.id === r.id ? { ...x, read: true } : x)) } : cur));
    const t = openTarget(r);
    if (t.kind === "library") return go(`/item/${t.id}`);
    if (t.kind === "iptv") {
      // The person's own catalogue (a read of what is already stored: no provider contact, no stream)
      const m = await iptvMovieFor(r.title, String(r.tmdbId)).catch(() => null);
      if (m?.copies[0]) return go(vodPath(m.copies[0].id));
    }
    go(`/search?q=${encodeURIComponent(r.title)}`);
  };

  return (
    <section className="rec-inbox" aria-label="Recommendations">
      {st.inn.length > 0 && (
        <>
          <h2 className="rec-h">From friends</h2>
          <ul className="rec-list">
            {st.inn.map((r) => {
              const av = availabilityText(r.available);
              return (
                <li key={r.id} className={`rec-item${r.read ? "" : " unread"}`}>
                  <div className="rec-main">
                    <strong className="rec-name">
                      {r.title}
                      {r.year ? ` (${r.year})` : ""}
                    </strong>
                    <span className="rec-from">From {r.from.name} · {ago(r.createdAt * 1000)}</span>
                    {r.note && <p className="rec-quote">{r.note}</p>}
                    {av && <span className={`rec-av${av === "Available for you" ? " yes" : ""}`}>{av}</span>}
                  </div>
                  <div className="rec-acts">
                    <button className="btn small primary" data-nav onClick={() => void open(r)}>
                      Open
                    </button>
                    <button className="btn small" data-nav onClick={() => void drop(r.id, "dismiss")}>
                      Dismiss
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        </>
      )}
      {st.out.length > 0 && (
        <>
          <h2 className="rec-h">Sent</h2>
          <ul className="rec-list">
            {st.out.map((r) => (
              <li key={r.id} className="rec-item">
                <div className="rec-main">
                  <strong className="rec-name">
                    {r.title}
                    {r.year ? ` (${r.year})` : ""}
                  </strong>
                  <span className="rec-from">To {r.to.name} · {ago(r.createdAt * 1000)}</span>
                  {r.note && <p className="rec-quote">{r.note}</p>}
                </div>
                <div className="rec-acts">
                  <button className="btn small" data-nav onClick={() => void drop(r.id, "retract")}>
                    Retract
                  </button>
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
      {msg && (
        <p className="rec-fail" role="alert">
          {msg}
        </p>
      )}
    </section>
  );
}
