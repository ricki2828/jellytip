// Play on a phone: the jelly rises from the button, the page changes behind it, and the player is there when it has passed.
// The kit draws it (kit/play.ts); this owns the surface, which sits above the pages because the page with the button goes away.
import { createPlayMoment, type JtPlayMoment } from "../kit/play.ts";
import { isPhone } from "./device.ts";
import { go } from "./router.ts";

let surface: { el: HTMLElement; moment: JtPlayMoment } | null = null;

function getSurface() {
  if (!surface) {
    const el = document.createElement("div");
    el.className = "jt-play-surface";
    document.body.append(el);
    surface = { el, moment: createPlayMoment(el) };
  }
  return surface;
}

/**
 * Open the player at `path`. `icon` is the play icon on the pressed button. On anything but a phone, and under reduced motion, this
 * is `go(path)`. The app's Back (Escape, see systemBack) while the jelly rises takes it away and stays on the page, as Back from a
 * player that has just opened did. If the page changes under it, the jelly goes too and the player does not open. A second press while
 * it rises does nothing, and neither do other keys.
 */
export function playFrom(icon: Element | null, path: string) {
  if (!isPhone()) return go(path);
  let settled = false;
  let left = false;
  const settle = () => {
    if (settled) return;
    settled = true;
    window.removeEventListener("hashchange", leave);
    window.removeEventListener("keydown", onKey, true);
    surface?.el.classList.remove("rising");
    if (!left) go(path);
  };
  const leave = () => {
    left = true;
    surface?.moment.cancel();
    settle();
  };
  const onKey = (e: KeyboardEvent) => {
    if (e.ctrlKey || e.metaKey || e.altKey) return; // the browser's own
    e.preventDefault(); // like the taps: the page under the jelly is on its way out
    e.stopImmediatePropagation();
    if (e.key === "Escape" || e.key === "Backspace") leave();
  };
  try {
    const { el, moment } = getSurface();
    void import("../screens/Player").catch(() => undefined); // its code loads while the jelly rises, not after
    if (!moment.play(icon, settle) || settled) return;
    el.classList.add("rising");
    window.addEventListener("hashchange", leave);
    window.addEventListener("keydown", onKey, true);
  } catch {
    // Whatever goes wrong with the drawing, Play plays, now and the next time
    try {
      surface?.moment.cancel();
    } catch {
      surface?.el.remove();
      surface = null;
    }
    settle();
  }
}
