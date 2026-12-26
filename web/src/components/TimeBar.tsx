// Playback time shown outside the player root: the element's own timeupdate drives these small children, so a tick
// re-renders a scrubber or a clock rather than the whole player (and the live drawer under it).
import { useEffect, useState, type RefObject } from "react";
import { Scrubber, type ScrubThumbs } from "./Scrubber";
import type { ChapterMark } from "../lib/chapters";

/** The video element's current time, re-read on timeupdate/seeked. Only the component that calls this re-renders. */
export function useVideoTime(videoRef: RefObject<HTMLVideoElement | null>, wholeSeconds = false, offset = 0): number {
  const [time, setTime] = useState(() => (videoRef.current?.currentTime ?? 0) + offset);
  useEffect(() => {
    const v = videoRef.current;
    if (!v) return;
    const read = () => setTime((t) => (wholeSeconds && Math.floor(t) === Math.floor(v.currentTime + offset) ? t : v.currentTime + offset));
    read();
    v.addEventListener("timeupdate", read);
    v.addEventListener("seeked", read);
    return () => {
      v.removeEventListener("timeupdate", read);
      v.removeEventListener("seeked", read);
    };
  }, [videoRef, wholeSeconds, offset]);
  return time;
}

export function TimeBarScrubber({ videoRef, max, fmt, onActivity, onSeek, offset = 0, chapters, thumbs, pending, onHold }: { onHold?: (held: boolean) => void; offset?: number; videoRef: RefObject<HTMLVideoElement | null>; max: number; fmt: (s: number) => string; onActivity?: () => void; onSeek: (to: number) => void; chapters?: ChapterMark[]; thumbs?: ScrubThumbs | null; pending?: number | null }) {
  const time = useVideoTime(videoRef, false, offset);
  return <Scrubber time={time} max={max} fmt={fmt} onActivity={onActivity} onSeek={onSeek} chapters={chapters} thumbs={thumbs} pending={pending} onHold={onHold} />;
}

export function TimeBarClock({ videoRef, fmt, length, seekable, growing, offset = 0 }: { offset?: number; videoRef: RefObject<HTMLVideoElement | null>; fmt: (s: number) => string; length: number; seekable: boolean; growing: boolean }) {
  const time = useVideoTime(videoRef, true, offset);
  return (
    <span className="clock">
      {fmt(time)}
      {seekable ? ` / ${fmt(length)}${growing ? "+" : ""}` : ""}
    </span>
  );
}
