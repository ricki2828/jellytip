// The wide series page (card b_4b9ef090a063): who is where in the show, one line about the source, and the season as a grid whose
// episodes carry their name and a line of the story. Used by the library's series page and the internet TV one.
import { useEffect, useState } from "react";
import { getSession } from "../api/jellyfin";
import { showUsers, type ShowUser } from "../api/household";
import { firstName } from "../lib/household";
import { firstShown, otherProgress } from "../lib/showProgress";
import { JtIcon } from "../kit/JtIcon.tsx";
import type { EpisodeEntry } from "./DetailsScaffold";
import "./ShowPanel.css";

/** You, then everybody else who has begun. Others only for an administrator, and only when every record could be read. */
export function ShowWatchers({ seriesId, mine, files, seasons }: { seriesId: string | null; mine: string | null; files: number; seasons: number }) {
  const [users, setUsers] = useState<ShowUser[] | null>(null);
  useEffect(() => {
    let alive = true;
    setUsers(null);
    if (seriesId) void showUsers(seriesId).then((u) => alive && setUsers(u));
    return () => {
      alive = false;
    };
  }, [seriesId]);
  const s = getSession();
  const others = files
    ? (users ?? []).flatMap((u) => {
        const note = u.id === s?.userId ? null : otherProgress({ files, unplayed: u.data.UnplayedItemCount, played: !!u.data.Played, at: u.at, seasons });
        return note ? [{ key: u.id, name: firstName(u.name), note }] : [];
      })
    : [];
  if (!mine && !others.length) return null;
  return (
    <ul className="show-watchers" aria-label="Who is watching this show">
      {mine && (
        <li className="me">
          <i aria-hidden>{firstName(s?.userName ?? "You").charAt(0)}</i>
          <span>
            <b>You:</b> {mine}
          </span>
        </li>
      )}
      {others.map((o) => (
        <li key={o.key}>
          <i aria-hidden>{o.name.charAt(0)}</i>
          <span>
            <b>{o.name}:</b> {o.note}
          </span>
        </li>
      ))}
    </ul>
  );
}

/** "Playing from Own library · Sharp HD", with the way to the other place when there is one. */
export function ShowSource({ from, words, other, onOther }: { from: string; words: readonly (string | null)[]; other: string | null; onOther: () => void }) {
  return (
    <div className="show-source">
      <span>
        <em aria-hidden />
        {["Playing from ", <b key="b">{from}</b>]}
        {words.filter(Boolean).map((w) => ` · ${w}`)}
      </span>
      {other && (
        <button type="button" data-nav onClick={onOther}>
          {other}
        </button>
      )}
    </div>
  );
}

const STATE = { seen: "Watched", unseen: "Unseen" } as const;

/** The season. Null = still loading. The "Up next" mark is words in the episode's own line, so its arrival moves nothing. */
export function EpisodeGrid({ entries, season }: { entries: readonly EpisodeEntry[] | null; season: string | null }) {
  const [all, setAll] = useState<string | null>(null);
  if (!entries)
    return (
      <div className="show-grid" aria-hidden>
        {Array.from({ length: 6 }, (_, i) => (
          <div key={i} className="show-ep card-skeleton" />
        ))}
      </div>
    );
  const open = all === season;
  const shown = open ? entries.length : firstShown(entries.length, entries.findIndex((e) => e.next));
  return (
    <>
      <div className="show-grid" data-row-id="episodes">
        {entries.slice(0, shown).map((r) => {
          if ("slot" in r)
            return (
              <div key={r.key} className={`show-ep show-ep-slot${r.next ? " is-next" : ""}`}>
                {r.slot}
                {r.next && <span className="show-next">Up next</span>}
              </div>
            );
          const c = r.cell;
          return (
            <div key={r.key} className={`show-ep${r.next ? " is-next" : ""}`}>
              {r.card(true)}
              {/* A second way in for the mouse; keys and screen readers have the picture's button */}
              <div className="show-ep-text" onClick={r.onOpen}>
                <span className="show-ep-name">{c?.title ?? r.name}</span>
                {c && (
                  <span className={`show-ep-meta ${c.state}`}>
                    {c.length && <span>{c.length}</span>}
                    {c.state === "seen" && !r.next ? (
                      <span className="state">
                        <JtIcon name="check" size={13} /> {STATE.seen}
                      </span>
                    ) : r.next ? (
                      <span className="show-next">{c.left ? `Up next, ${c.left}` : "Up next"}</span>
                    ) : (
                      <span className="state">{c.left ?? STATE.unseen}</span>
                    )}
                  </span>
                )}
                {r.overview && <span className="show-ep-story">{r.overview}</span>}
              </div>
              {r.extra}
            </div>
          );
        })}
      </div>
      {shown < entries.length && (
        <button type="button" className="btn show-all" data-nav onClick={() => setAll(season)}>
          Show all {entries.length} episodes
        </button>
      )}
    </>
  );
}
