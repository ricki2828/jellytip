// The phone's film page below the buttons: where it plays from in plain words, then who has
// seen it. Used by the library film page and the internet TV one.
import { useEffect, useState, type ReactNode } from "react";
import { getSession, JF_BASE, qs, type UserData } from "../api/jellyfin";
import { homeUsers, seenElsewhere } from "../api/household";
import { seenCount, viewerNote, viewers, type HomeUser, type SeenElsewhere } from "../lib/household";
import { pictureWords, type SourceChoice, type SourceKey } from "../lib/plainSource";
import { clock } from "../lib/clock";
import { FailNote } from "./FailNote";
import { JtIcon } from "../kit/JtIcon.tsx";
import "./FilmPanel.css";

/** "Ends at 9:58 pm" if it starts now; moves on with the clock. */
export function EndsAt({ leftMs }: { leftMs: number }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 20_000);
    return () => clearInterval(t);
  }, []);
  return leftMs > 0 ? <span className="film-ends">Ends at {clock(now + leftMs)}</span> : null;
}

/** The source and its switch. [picture] and [sound] = what the library file that plays says about itself. */
export function SourceStrip({ choices, picked, onPick, picture, sound, online, onCopies }: { choices: readonly SourceChoice[]; picked: SourceChoice; onPick: (k: SourceKey) => void; picture: string | null; sound: string | null; online: boolean; onCopies: () => void }) {
  const w = picked.way;
  const here = w.kind === "downloaded";
  const ready = online || here;
  const words = [here ? "Saved on this phone" : null, here ? null : picked.key === "library" ? picture : pictureWords(w.quality), picked.key === "library" ? sound : null].filter(Boolean);
  return (
    <section className="film-source" aria-label="Where it plays from">
      <div className="film-source-top">
        <span className={`film-ready${ready ? "" : " off"}`}>{!ready ? "No connection" : picked.key === "library" ? "Ready to play" : "Available"}</span>
        {choices.length > 1 ? (
          <div className="film-switch" role="group" aria-label="Play from">
            {choices.map((c) => (
              <button key={c.key} type="button" data-nav aria-pressed={c.key === picked.key} onClick={() => onPick(c.key)}>
                {c.label}
              </button>
            ))}
          </div>
        ) : (
          <span className="film-from">{picked.label}</span>
        )}
      </div>
      {words.length > 0 && <p className="film-source-words">{words.join(" · ")}</p>}
      {w.iptvId && <FailNote id={w.iptvId} className="film-source-words fail-note" />}
      {picked.copies > 1 && (
        <button type="button" className="film-copies" data-nav onClick={onCopies}>
          {picked.copies} copies: choose one
        </button>
      )}
    </section>
  );
}

const NOTHING_YET: SeenElsewhere = new Map();

/** Everyone's circle. Draws nothing until all records are in, and never for somebody who is not an administrator. */
export function SeenRow({ itemId, tmdb, mine, runtimeTicks }: { itemId: string; tmdb: number | null; mine: UserData | undefined; runtimeTicks: number | undefined }) {
  const [users, setUsers] = useState<HomeUser[] | null>(null);
  const [elsewhere, setElsewhere] = useState<SeenElsewhere | null>(null);
  useEffect(() => {
    let alive = true;
    setUsers(null);
    setElsewhere(null);
    void homeUsers(itemId).then((u) => {
      if (!alive) return;
      setUsers(u);
      if (u && u.length > 1) void seenElsewhere(u.map((x) => x.id)).then((n) => alive && setElsewhere(n));
    });
    return () => {
      alive = false;
    };
  }, [itemId]);
  if (!users || users.length < 2) return null;
  const me = getSession()?.userId ?? "";
  const list = viewers(users.map((u) => (u.id === me && mine ? { ...u, data: mine } : u)), elsewhere ?? NOTHING_YET, me, { itemId, tmdb, runtimeTicks });
  return (
    <section className="film-part film-seen" aria-label="Who has seen it">
      <div className="film-part-head">
        <h2>Who has seen it</h2>
        {seenCount(list) && <span>{seenCount(list)}</span>}
      </div>
      <ul>
        {list.map((v) => (
          <li key={v.id} className={`${v.state}${v.me ? " me" : ""}`}>
            <span className="film-face" aria-hidden>
              {v.imageTag ? <img src={`${JF_BASE}/UserImage${qs({ userId: v.id, tag: v.imageTag, width: 120, quality: 90 })}`} alt="" loading="lazy" /> : v.name.charAt(0)}
              {v.state === "seen" && (
                <i>
                  <JtIcon name="check" size={12} />
                </i>
              )}
            </span>
            <b>{v.me ? "You" : v.name}</b>
            {/* Empty until the companion has answered too, so "Unseen" is never said and then taken back */}
            <small>{viewerNote(v) || "\u00a0"}</small>
          </li>
        ))}
      </ul>
    </section>
  );
}

export interface CastFace {
  key: string;
  name: string;
  role?: string | null;
  img?: string | null;
}

export function Starring({ people, director, title = "Starring" }: { people: readonly CastFace[]; director?: string | null; title?: string }) {
  if (!people.length && !director) return null;
  return (
    <section className="film-part film-cast" aria-label="Cast">
      <div className="film-part-head">
        <h2>{people.length ? title : "Director"}</h2>
        {director && <span>{people.length ? `Directed by ${director}` : director}</span>}
      </div>
      {people.length > 0 && (
        <ul>
          {people.map((p) => (
            <li key={p.key}>
              <span className="film-face" aria-hidden>
                {p.img ? <img src={p.img} alt="" loading="lazy" /> : p.name.charAt(0)}
              </span>
              <b>{p.name}</b>
              {p.role && <small>{p.role}</small>}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

export const FilmPanel = ({ children }: { children: ReactNode }) => <div className="film-panel">{children}</div>;
