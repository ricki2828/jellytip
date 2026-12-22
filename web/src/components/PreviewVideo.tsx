// Muted backdrop trailer for details pages. Holds the single preview slot, pauses in a background tab, drops itself
// when it ends or fails (the still backdrop stays underneath).
import { useEffect, useRef, useState } from "react";
import { atTrailerEnd, previewStart } from "../lib/trailerStart";
import { usePreviewLifecycle } from "../lib/useTrailerPreview";

export function PreviewVideo({ url }: { url: string | null }) {
  const [stopped, setStopped] = useState<string | null>(null);
  useEffect(() => {
    if (!url) setStopped(null);
  }, [url]);
  const live = url && stopped !== url ? url : null;
  const { hidden } = usePreviewLifecycle("details", live, () => setStopped(url));
  const ref = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    if (hidden) el.pause();
    else el.play().catch(() => undefined);
  }, [hidden, live]);
  if (!live) return null;
  const stop = () => setStopped(live);
  const onMeta = (e: React.SyntheticEvent<HTMLVideoElement>) => {
    const s = previewStart(live, e.currentTarget.duration * 1000);
    if (s.seek) e.currentTarget.currentTime = s.offsetMs / 1000;
  };
  return <video ref={ref} key={live} className="hero-trailer" src={live} autoPlay muted playsInline onLoadedMetadata={onMeta} onTimeUpdate={(e) => atTrailerEnd(live, e.currentTarget.currentTime) && stop()} onEnded={stop} onError={stop} aria-hidden />;
}
