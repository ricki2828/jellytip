// "Recommend to…": pick a friend, add an optional note (200 characters), send. Sender text is rendered as text only.
import { useEffect, useRef, useState } from "react";
import { loadFriends, resetSending, sendPending, sendRecommendation, useRecommendFeature } from "../api/recommend";
import { type Item } from "../api/jellyfin";
import { alreadySentText, clampNote, noteLeft, sentText, type Friend, type Media, type SendBody } from "../lib/recommend";
import { describeError } from "../lib/loadError";
import { LoadError } from "./LoadError";
import "./RecommendSheet.css";

/** What a details page can recommend: a film or a series with a TMDB id. */
export function recommendSubject(item: Item): { media: Media; tmdbId: number; title: string; year?: number } | null {
  const media: Media | null = item.Type === "Movie" ? "movie" : item.Type === "Series" ? "series" : null;
  const tmdb = Number(item.ProviderIds?.Tmdb ?? item.ProviderIds?.tmdb);
  if (!media || !Number.isInteger(tmdb) || tmdb <= 0 || !item.Name) return null;
  return { media, tmdbId: tmdb, title: item.Name, ...(item.ProductionYear ? { year: item.ProductionYear } : {}) };
}

/** The button on a film / series page. Absent for kids, before the server has the feature, and for titles without a TMDB id. */
export const RecommendButton = ({ item }: { item: Item }) => <RecommendSubjectButton subject={recommendSubject(item)} />;

export function RecommendSubjectButton({ subject }: { subject: ReturnType<typeof recommendSubject> }) {
  const feature = useRecommendFeature(!!subject);
  const [open, setOpen] = useState(false);
  if (!subject || feature !== "on") return null; // unknown (network, 5xx, signed out) is hidden too
  return (
    <>
      <button className="btn" data-nav aria-haspopup="dialog" onClick={() => setOpen(true)}>
        Recommend to…
      </button>
      {open && <RecommendSheet subject={subject} onClose={() => setOpen(false)} />}
    </>
  );
}

type Load = { kind: "loading" } | { kind: "ok"; friends: Friend[] } | { kind: "error"; status: number };

export function RecommendSheet({ subject, onClose }: { subject: NonNullable<ReturnType<typeof recommendSubject>>; onClose: () => void }) {
  const [load, setLoad] = useState<Load>({ kind: "loading" });
  const [to, setTo] = useState<Friend | null>(null);
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState<string | null>(null);
  const [fail, setFail] = useState<string | null>(null);
  const box = useRef<HTMLDivElement>(null);
  const alive = useRef(true);
  const gen = useRef(0);

  const get = (force = false) => {
    setLoad({ kind: "loading" });
    void loadFriends(force).then((r) => {
      if (!alive.current) return;
      setLoad(r.feature === "on" ? { kind: "ok", friends: r.friends } : { kind: "error", status: r.status });
    });
  };
  useEffect(() => {
    alive.current = true;
    get();
    const opener = document.activeElement as HTMLElement | null;
    return () => {
      alive.current = false;
      resetSending();
      opener?.focus?.({ preventScroll: true });
    };
  }, []);
  // Focus moves into the sheet when it has something to focus (keyboard / remote)
  useEffect(() => {
    if (!matchMedia("(hover: none) and (pointer: coarse)").matches) box.current?.querySelector<HTMLElement>("[data-autofocus]:not([disabled]), [data-nav]:not([disabled])")?.focus();
  }, [load.kind]);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      e.preventDefault();
      e.stopPropagation();
      // In the note, Escape only leaves the field (the text is kept); a second Escape closes the sheet
      if (e.target instanceof HTMLTextAreaElement) return void e.target.blur();
      onClose();
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [onClose]);

  const body: SendBody | null = to ? { to: to.id, ...subject, ...(note.trim() ? { note: note.trim() } : {}) } : null;
  const locked = !!body && sendPending(body); // after a "may not have sent" the same request is reused: the form stays as it was
  const send = async () => {
    if (!body || !to || busy) return;
    const n = ++gen.current;
    setBusy(true);
    setFail(null);
    const r = await sendRecommendation(body);
    if (!alive.current || n !== gen.current) return;
    setBusy(false);
    if (r.ok) setSent(r.existing ? alreadySentText(to.name) : sentText(to.name));
    else setFail(r.text);
  };

  return (
    <div className="rec-scrim" onClick={onClose}>
      <div ref={box} className="rec-sheet" role="dialog" aria-modal="true" aria-label={`Recommend ${subject.title}`} onClick={(e) => e.stopPropagation()}>
        <strong className="rec-title">
          Recommend {subject.title}
          {subject.year ? ` (${subject.year})` : ""}
        </strong>
        {sent ? (
          <>
            <p className="rec-sent" role="status">
              {sent}
            </p>
            <div className="buttons">
              <button className="btn primary" data-nav data-autofocus onClick={onClose}>
                Done
              </button>
            </div>
          </>
        ) : load.kind === "loading" ? (
          <div className="spinner" role="status" aria-label="Loading friends" />
        ) : load.kind === "error" ? (
          <LoadError inline title="Couldn't load your friends" message={describeError({ status: load.status })} onRetry={() => get(true)} onBack={onClose} />
        ) : load.friends.length === 0 ? (
          <>
            <p className="rec-note">There is nobody to send this to yet.</p>
            <div className="buttons">
              <button className="btn" data-nav data-autofocus onClick={onClose}>
                Close
              </button>
            </div>
          </>
        ) : (
          <>
            <div className="rec-friends" role="group" aria-label="Send to">
              {load.friends.map((f) => (
                <button key={f.id} className={`chip${to?.id === f.id ? " on" : ""}`} data-nav aria-pressed={to?.id === f.id} disabled={busy || (locked && to?.id !== f.id)} onClick={() => setTo(f)}>
                  {f.name}
                </button>
              ))}
            </div>
            <label className="rec-label" htmlFor="rec-note">
              Add a note (optional)
            </label>
            <textarea id="rec-note" className="rec-text" data-nav rows={3} maxLength={200} value={note} disabled={busy || locked} onChange={(e) => setNote(clampNote(e.target.value))} />
            <span className={`rec-count${noteLeft(note) < 20 ? " warn" : ""}`} aria-live="polite">
              {noteLeft(note)} left
            </span>
            {fail && (
              <p className="rec-fail" role="alert">
                {fail}
              </p>
            )}
            <div className="buttons">
              <button className="btn primary" data-nav disabled={!to || busy} onClick={() => void send()}>
                {busy ? "Sending…" : fail && locked ? "Send again" : "Send"}
              </button>
              <button className="btn" data-nav onClick={onClose}>
                Cancel
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
