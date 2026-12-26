// The next episode under the picture at the end of an episode, on an upright phone (rules: lib/episodeEnd).
import { useEffect, useRef, useState, type RefObject } from "react";
import { getItem, imageUrl, TICKS_PER_SECOND, type Item } from "../api/jellyfin";
import { clock } from "../lib/clock";
import { episodeLength } from "../lib/epLength";
import { startCount, tickCount, type Count } from "../lib/episodeEnd";
import type { NextTarget } from "../lib/playerNext";
import { JtIcon } from "../kit/JtIcon.tsx";
import "./EpisodeEnd.css";

export function EpisodeEnd({
  videoRef,
  next,
  nextTv,
  counting,
  held,
  credits,
  onNext,
  onStay,
}: {
  videoRef: RefObject<HTMLVideoElement | null>;
  next: Item | null;
  nextTv: Extract<NextTarget, { kind: "iptv" }> | null;
  counting: boolean;
  /** Asked at every reading: a menu, a finger on the seek bar, a change of sound... The countdown waits. */
  held: () => boolean;
  credits: boolean;
  onNext: () => void;
  onStay: () => void;
}) {
  const [left, setLeft] = useState<number | null>(null);
  const heldRef = useRef(held);
  heldRef.current = held;
  const go = useRef(onNext);
  go.current = onNext;
  useEffect(() => {
    const v = videoRef.current;
    if (!counting || !v) return setLeft(null);
    let count: Count = startCount(v.currentTime);
    let gone = false;
    setLeft(count.left);
    const read = () => {
      if (gone) return;
      count = tickCount(count, v.currentTime, heldRef.current() || document.hidden || v.paused || v.seeking);
      setLeft(count.left);
      if (count.left > 0) return;
      gone = true;
      go.current();
    };
    v.addEventListener("timeupdate", read);
    return () => v.removeEventListener("timeupdate", read);
  }, [counting, videoRef, next?.Id]);

  // The merged list of a split show has no stories
  const [story, setStory] = useState<{ id: string; text: string } | null>(null);
  const nextId = next?.Id;
  const known = next?.Overview;
  useEffect(() => {
    if (!nextId || known) return;
    let alive = true;
    getItem(nextId).then((i) => alive && i.Overview && setStory({ id: nextId, text: i.Overview }), () => undefined);
    return () => {
      alive = false;
    };
  }, [nextId, known]);

  const season = nextTv ? nextTv.season : next?.ParentIndexNumber;
  const episode = nextTv ? nextTv.episode : next?.IndexNumber;
  const at = [season != null ? `S${season}` : null, episode != null ? `E${episode}` : null].filter(Boolean).join(" ");
  const seconds = next?.RunTimeTicks ? (next.RunTimeTicks - (next.UserData?.Played ? 0 : next.UserData?.PlaybackPositionTicks ?? 0)) / TICKS_PER_SECOND : 0;
  const art = next?.ImageTags?.Primary ? imageUrl(next.Id, "Primary", { tag: next.ImageTags.Primary, maxWidth: 720 }) : null;
  const [broken, setBroken] = useState<string | null>(null);
  const overview = known ?? (story && story.id === nextId ? story.text : null);
  // Filled just after it appears: a line that arrives already filled is not read out by every screen reader
  const [said, setSaid] = useState(false);
  useEffect(() => {
    const t = setTimeout(() => setSaid(true), 100);
    return () => clearTimeout(t);
  }, []);
  const label = `${credits ? "Skip credits · " : "Play "}${episode != null ? `E${episode}` : "next"}`;
  return (
    <section className="end-card" aria-label="Up next" onClick={(e) => e.stopPropagation()}>
      <p className="end-say" role="status">
        {said && `Up next: ${at} ${nextTv ? nextTv.name : next?.Name ?? ""}.${counting ? " It starts in a few seconds." : ""}`}
      </p>
      {art && broken !== art && <img src={art} alt="" onError={() => setBroken(art)} />}
      <p className="end-where">Up next{at && ` · ${at}`}</p>
      <h2>{nextTv ? nextTv.name : next?.Name}</h2>
      <p className="end-meta">{[nextTv ? nextTv.length : next && episodeLength(next), seconds > 0 ? `Ends at ${clock(Date.now() + seconds * 1000)}` : null, nextTv ? "Internet TV" : null].filter(Boolean).join(" · ")}</p>
      {overview && <p className="end-story">{overview}</p>}
      <div className="end-actions">
        <button type="button" className="btn primary" data-nav onClick={onNext}>
          <JtIcon name="next" size={20} />
          <span>
            {label}
            <span aria-hidden>{left != null && ` (${Math.ceil(left)}s)`}</span>
          </span>
        </button>
        <button type="button" className="btn" data-nav onClick={onStay}>
          {credits ? "Stay on credits" : "Hide"}
        </button>
      </div>
    </section>
  );
}
