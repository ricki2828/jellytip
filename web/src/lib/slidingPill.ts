// Stage 4: one compositor-driven pill that glides under the active tab. Measured only when the active tab (or the strip's size)
// changes; the glide itself is translate3d + scaleX, never layout, never blur.
import { useLayoutEffect, type RefObject } from "react";

/** The pill element is laid out PILL_BASE_W px wide; scaleX stretches it to the tab. */
export const PILL_BASE_W = 100;

export interface PillMetrics {
  x: number;
  s: number;
}

/** Tab box (offsetLeft/offsetWidth inside the strip) -> pill translate + scale. */
export function pillMetrics(left: number, width: number, inset = 0, baseW = PILL_BASE_W): PillMetrics | null {
  if (!(width > 0) || !Number.isFinite(left)) return null;
  const w = Math.max(width - inset * 2, 1);
  return { x: Math.round((left + inset) * 100) / 100, s: Math.round((w / baseW) * 1000) / 1000 };
}

export const pillTransform = (m: PillMetrics): string => `translate3d(${m.x}px,0,0) scaleX(${m.s})`;

/** Place `pillRef` under the strip's active tab (`a[aria-selected="true"]`, else `a.active`). `key` = whatever identifies the active tab. */
export function useSlidingPill(stripRef: RefObject<HTMLElement | null>, pillRef: RefObject<HTMLElement | null>, key: string, inset = 0): void {
  useLayoutEffect(() => {
    const strip = stripRef.current;
    const pill = pillRef.current;
    if (!strip || !pill) return;
    const place = () => {
      const a = strip.querySelector<HTMLElement>('a[aria-selected="true"]') ?? strip.querySelector<HTMLElement>("a.active");
      const m = a ? pillMetrics(a.offsetLeft, a.offsetWidth, inset) : null;
      if (!m) {
        strip.classList.remove("has-pill");
        return;
      }
      pill.style.transform = pillTransform(m);
      strip.classList.add("has-pill");
    };
    place();
    // first placement must not glide in from 0: enable the transition one frame later
    const raf = requestAnimationFrame(() => strip.classList.add("pill-ready"));
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(place) : null;
    ro?.observe(strip);
    strip.querySelectorAll("a").forEach((a) => ro?.observe(a)); // a badge or font swap resizes a tab without resizing a full-width strip
    return () => {
      cancelAnimationFrame(raf);
      ro?.disconnect();
    };
  }, [stripRef, pillRef, key, inset]);
}
