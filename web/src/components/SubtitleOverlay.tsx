// Shared text-subtitle overlay for the library and IPTV players.
// Driven by the video element's own timeupdate/seeked events so ticks never re-render the player.
// Untrusted subtitle text is rendered strictly as React text nodes (plus <i> / <br>), never innerHTML.
import { Fragment, useEffect, useState, type RefObject } from "react";
import { cuesAt, parseCueLines, type Cue } from "../lib/vtt.ts";

export interface SubtitleOverlayProps {
  videoRef: RefObject<HTMLVideoElement | null>;
  cues: Cue[];
  delay: number;
  /** Seconds into the title where the video element's clock starts (0 for direct files, remux.off for repackaged streams). */
  timeOffset?: number;
}

export function SubtitleOverlay({ videoRef, cues, delay, timeOffset = 0 }: SubtitleOverlayProps) {
  const [shown, setShown] = useState<Cue[]>(() => cuesAt(cues, videoRef.current?.currentTime ?? 0, delay, timeOffset));
  useEffect(() => {
    const update = () => {
      const next = cuesAt(cues, videoRef.current?.currentTime ?? 0, delay, timeOffset);
      setShown((prev) => (prev.length === next.length && prev.every((c, i) => c === next[i]) ? prev : next));
    };
    update();
    const v = videoRef.current;
    if (!v) return;
    v.addEventListener("timeupdate", update);
    v.addEventListener("seeked", update);
    return () => {
      v.removeEventListener("timeupdate", update);
      v.removeEventListener("seeked", update);
    };
  }, [videoRef, cues, delay, timeOffset]);

  if (!shown.length) return null;
  return (
    <div className="subs">
      {shown.map((c, i) => (
        <div key={i}>
          {parseCueLines(c.text).map((runs, li) => (
            <Fragment key={li}>
              {li > 0 && <br />}
              {runs.map((r, ri) => (r.italic ? <i key={ri}>{r.text}</i> : r.text))}
            </Fragment>
          ))}
        </div>
      ))}
    </div>
  );
}
