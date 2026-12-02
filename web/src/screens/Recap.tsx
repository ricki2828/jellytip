// #/recap: "Your month on Jellytip". The caller's own month: counts, an estimate of hours (always "about"), most-watched show /
// genre / director, thumbs, journeys, a favourite. A month picker limited to what the server allows. Titles are text.
import { useCallback, useEffect, useRef, useState } from "react";
import { loadRecap } from "../api/recap";
import { iptvMovieFor } from "../api/movieIptv";
import { LoadError } from "../components/LoadError";
import { describeError } from "../lib/loadError";
import { vodPath } from "../lib/iptvVod";
import { go } from "../lib/router";
import { heading, monthLabel, monthOf, monthOptions, notEnoughText, openTarget, partialLine, prevMonth, recapLines, recapNotes, S, type Line, type RecapReply } from "../lib/recap";
import "./Recap.css";

type State = { kind: "loading" } | { kind: "done"; r: RecapReply };

export function Recap({ month: asked }: { month?: string | null }) {
  const options = monthOptions(new Date());
  const [month, setMonth] = useState(asked && options.includes(asked) ? asked : prevMonth(monthOf(new Date())));
  const [st, setSt] = useState<State>({ kind: "loading" });
  const seq = useRef(0);
  const get = useCallback((m: string, fresh = false) => {
    const n = ++seq.current;
    setSt({ kind: "loading" });
    void loadRecap(m, { fresh }).then((r) => {
      if (n === seq.current && r) setSt({ kind: "done", r }); // null = the person changed: drop it
    });
  }, []);
  // The address can change under the page (Back into another ?month=): follow it without a remount, so focus stays put
  useEffect(() => {
    if (asked && options.includes(asked) && asked !== month) setMonth(asked);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [asked]);
  useEffect(() => get(month), [month, get]);
  useEffect(() => () => void ++seq.current, []);

  // The picked month goes into the address (replace, not push) so a reload or Back lands on it and Back leaves in one press
  const pick = (m: string) => {
    setMonth(m);
    go(`/recap?month=${m}`, true);
  };

  const open = async (o: NonNullable<Line["open"]>) => {
    const t = openTarget(o);
    if (t.kind === "library") return go(`/item/${t.id}`);
    if (t.kind === "iptv-film") {
      // The person's own catalogue (stored titles: no provider contact, no stream)
      const m = await iptvMovieFor(t.title, String(t.tmdbId)).catch(() => null);
      if (m?.copies[0]) return go(vodPath(m.copies[0].id));
    }
    go(`/search?q=${encodeURIComponent(o.title)}`);
  };

  const r = st.kind === "done" ? st.r : null;
  return (
    <div className="recap">
      <div className="recap-head">
        <h1 className="page-title">Your month</h1>
        <label className="recap-pick">
          <span className="recap-pick-label">Month</span>
          <select data-nav value={month} onChange={(e) => pick(e.target.value)} aria-label="Month">
            {options.map((m) => (
              <option key={m} value={m}>
                {monthLabel(m)}
              </option>
            ))}
          </select>
        </label>
      </div>
      {st.kind === "loading" && <div className="spinner" role="status" aria-label="Loading your month" />}
      {r?.kind === "error" && <LoadError inline title={S.loadTitle} message={describeError({ status: r.status })} onRetry={() => get(month, true)} onBack={() => go("/")} />}
      {r?.kind === "signedout" && <LoadError inline title={S.loadTitle} message="You're signed out. Sign in again." onBack={() => go("/")} />}
      {r?.kind === "missing" && <p className="empty">Your month isn't available on this server yet.</p>}
      {r?.kind === "ok" &&
        (!r.recap.enough ? (
          <>
            <h2 className="recap-h">{heading(r.recap)}</h2>
            {partialLine(r.recap) && <p className="recap-sub">{partialLine(r.recap)}</p>}
            <p className="empty">{notEnoughText(r.recap)}</p>
          </>
        ) : (
          <>
            <h2 className="recap-h">{heading(r.recap)}</h2>
            {partialLine(r.recap) && <p className="recap-sub">{partialLine(r.recap)}</p>}
            <dl className="recap-list">
              {recapLines(r.recap).map((l) => (
                <div key={l.label} className="recap-row">
                  <dt>{l.label}</dt>
                  <dd>
                    {l.open ? (
                      <button className="btn small" data-nav onClick={() => void open(l.open!)}>
                        {l.value}
                      </button>
                    ) : (
                      l.value
                    )}
                  </dd>
                </div>
              ))}
            </dl>
            <div className="recap-notes">
              {recapNotes(r.recap).map((t) => (
                <p key={t}>{t}</p>
              ))}
            </div>
          </>
        ))}
    </div>
  );
}
