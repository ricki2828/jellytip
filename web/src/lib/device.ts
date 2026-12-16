import { useSyncExternalStore } from "react";

/**
 * Phone layout: narrow screens, plus phones turned landscape (wide but short, touch). Keep in step with the
 * `@media` block at the end of styles.css; desktop never matches.
 */
export const PHONE_QUERY = "(max-width: 760px), (hover: none) and (pointer: coarse) and (max-height: 520px)";

const mq = typeof window !== "undefined" && typeof window.matchMedia === "function" ? window.matchMedia(PHONE_QUERY) : null;

export const isPhone = () => !!mq?.matches;

const listeners = new Set<() => void>();
let attached = false;
const onChange = () => {
  for (const fn of listeners) fn();
};

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (mq && !attached) {
    mq.addEventListener("change", onChange);
    attached = true;
  }
  return () => {
    listeners.delete(listener);
    if (mq && attached && listeners.size === 0) {
      mq.removeEventListener("change", onChange);
      attached = false;
    }
  };
}

const getServerSnapshot = () => false;

export function useIsPhone(): boolean {
  return useSyncExternalStore(subscribe, isPhone, getServerSnapshot);
}
