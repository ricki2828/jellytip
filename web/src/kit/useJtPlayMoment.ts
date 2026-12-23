import { useLayoutEffect, useRef, type RefObject } from "react";
import { createPlayMoment, type JtPlayMoment } from "./play.ts";

/**
 * createPlayMoment for a component: `const play = useJtPlayMoment(surface)`, then
 * `play.current?.play(icon, () => setPage("player"))`. Keep both above what is swapped. On unmount a moment in flight swaps and goes.
 */
export function useJtPlayMoment(host: RefObject<HTMLElement | null>, { plainCut = false } = {}): RefObject<JtPlayMoment | null> {
  const moment = useRef<JtPlayMoment | null>(null);
  useLayoutEffect(() => {
    if (!host.current) return;
    const mine = (moment.current = createPlayMoment(host.current, { plainCut }));
    return () => {
      moment.current = null;
      mine.cancel();
    };
  }, [host, plainCut]);
  return moment;
}
