import { useEffect, useLayoutEffect, useRef, useState } from "react";
import type { Focal } from "../api/companion";
import { focalOrigin, focalPosition } from "../lib/art";
import { failedAfter, pictureToLoad } from "../lib/heroSize";

interface Layer {
  url: string;
  focal: Focal | null;
  w: number;
  h: number;
}

/**
 * Full-bleed cover image cropped around the companion's focal point (no cut heads), optional slow Ken Burns zoom.
 * The next image is preloaded and crossfaded over the current one, so changing items never flashes black.
 */
export function Backdrop({ url: wanted, fallback = null, clearOnFail = false, focal, kenBurns = false }: { url: string | null; /** Shown when `url` does not load. */ fallback?: string | null; /** Each url is another title: when it does not load, no picture rather than the last title's. */ clearOnFail?: boolean; focal: Focal | null; kenBurns?: boolean }) {
  const [failed, setFailed] = useState<string | null>(null);
  const url = pictureToLoad(wanted, fallback, failed);
  const box = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState<{ w: number; h: number }>({ w: 0, h: 0 });
  const [layers, setLayers] = useState<Layer[]>([]);
  const [offscreen, setOffscreen] = useState(false);

  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const ro = new ResizeObserver(() => setSize({ w: el.clientWidth, h: el.clientHeight }));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  useEffect(() => {
    if (!kenBurns || typeof IntersectionObserver === "undefined") {
      setOffscreen(false);
      return;
    }
    const el = box.current;
    if (!el) return;
    const io = new IntersectionObserver(
      (entries) => {
        const entry = entries[entries.length - 1];
        if (entry) setOffscreen(!entry.isIntersecting);
      },
      { threshold: 0 },
    );
    io.observe(el);
    return () => io.disconnect();
  }, [kenBurns]);

  useEffect(() => {
    if (!url) return;
    let alive = true;
    const img = new Image();
    img.decoding = "async";
    img.fetchPriority = "high"; // ahead of the tile images queued at the same moment
    img.onload = () => {
      if (!alive) return;
      setLayers((prev) => {
        const top = prev[prev.length - 1];
        if (top?.url === url) return prev.map((l, i) => (i === prev.length - 1 ? { ...l, focal } : l));
        return [...prev.slice(-1), { url, focal, w: img.naturalWidth, h: img.naturalHeight }];
      });
    };
    img.onerror = () => {
      if (!alive) return;
      if (url === wanted && fallback && fallback !== url) setFailed((f) => failedAfter(f, wanted, url));
      else if (clearOnFail) setLayers([]); // (else the picture there stays: it may be the same title's, before its ranking came)
    };
    img.src = url;
    return () => {
      alive = false;
      img.onload = null;
      img.onerror = null;
    };
  }, [url, focal]);

  return (
    <div className="backdrop" ref={box}>
      {layers.map((l, i) => (
        <img
          key={l.url}
          src={l.url}
          alt=""
          className={`backdrop-img in${i === layers.length - 1 ? " top" : ""}${kenBurns ? " kb" : ""}${kenBurns && offscreen ? " offscreen" : ""}`}
          style={{ objectPosition: focalPosition(l.focal, size.w, size.h, l.w, l.h), transformOrigin: focalOrigin(l.focal, size.w, size.h, l.w, l.h) }}
        />
      ))}
    </div>
  );
}
