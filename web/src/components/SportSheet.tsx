// Shared frame for the full scorecard / box score sheets: scrim, title, tabs, scrolling body. Escape / Back closes the sheet first
// (useEscapeClose runs in the capture phase and stops the event, so the drawer and the player never see it); Left / Right on a tab
// switches tab. The body scrolls (both axes) inside the sheet, so a wide table never scrolls the page.
import { useEffect, useRef, useSyncExternalStore, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { SheetClose } from "./BackArrow";
import { markSportSheetOpen, sheetScrollStep, sportSheetIsOpen, sportSheetSubscribe } from "../lib/sportSheetOpen";
import { stepTab } from "../lib/sportSheets";
import "./SportSheet.css";

/** The player's (and the drawer's) own key handlers must not see the sheet's keys: Escape, Left / Right, Up / Down. */
export function useSportSheetOpen(): boolean {
  return useSyncExternalStore(sportSheetSubscribe, sportSheetIsOpen, () => false);
}

export function SportSheet({ title, hint, tabs, tab, onTab, onClose, children }: { title: string; hint: string; tabs: { key: string; label: string }[]; tab: number; onTab: (i: number) => void; onClose: () => void; children: ReactNode }) {
  const root = useRef<HTMLDivElement>(null);
  // One window-capture listener (window capture runs before the player's document capture), reading the latest values from a ref
  const live = useRef({ tab, size: tabs.length, onTab, onClose });
  live.current = { tab, size: tabs.length, onTab, onClose };
  useEffect(() => {
    const done = markSportSheetOpen();
    const was = document.activeElement as HTMLElement | null;
    root.current?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus({ preventScroll: true });
    const on = (e: KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      const k = e.key;
      const consume = () => {
        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();
      };
      if (k === "Escape" || k === "Backspace" || k === "GoBack" || k === "BrowserBack") {
        consume();
        live.current.onClose();
      } else if (k === "ArrowLeft" || k === "ArrowRight") {
        consume();
        const { tab: t, size, onTab: set } = live.current;
        const n = stepTab(t, k === "ArrowRight" ? 1 : -1, size);
        if (n === t) return;
        set(n);
        window.requestAnimationFrame(() => root.current?.querySelectorAll<HTMLElement>('[role="tab"]')[n]?.focus({ preventScroll: true }));
      } else if (k === "ArrowUp" || k === "ArrowDown") {
        consume();
        const body = root.current?.querySelector<HTMLElement>(".sportsheet-body");
        if (body) body.scrollBy({ top: (k === "ArrowDown" ? 1 : -1) * sheetScrollStep(body.clientHeight) });
      }
    };
    window.addEventListener("keydown", on, true);
    return () => {
      window.removeEventListener("keydown", on, true);
      done();
      // Focus goes back to the opener; if it is gone too (the sheet closed because its block went away) to the drawer's first tab
      window.requestAnimationFrame(() => {
        if (was && document.contains(was)) was.focus({ preventScroll: true });
        else if (!document.activeElement || document.activeElement === document.body) document.querySelector<HTMLElement>(".live-drawer .bc-tab, .live-drawer [data-nav]")?.focus({ preventScroll: true });
      });
    };
  }, []);
  return createPortal(
    <div className="sportsheet-scrim" onClick={onClose}>
      <div ref={root} className="sportsheet" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <div className="sportsheet-head">
          <h3>{title}</h3>
          <small>{hint}</small>
        </div>
        <SheetClose onClose={onClose} />
        <div className="sportsheet-tabs" role="tablist">
          {tabs.map((t, i) => (
            <button key={t.key} type="button" role="tab" data-nav aria-selected={i === tab} className={`sportsheet-tab${i === tab ? " on" : ""}`} onClick={() => onTab(i)}>
              {t.label}
            </button>
          ))}
        </div>
        <div className="sportsheet-body" tabIndex={0}>
          {children}
        </div>
      </div>
    </div>,
    document.body,
  );
}
