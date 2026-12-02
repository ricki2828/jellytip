// Shared frame for the full scorecard / box score sheets: scrim, title, tabs, scrolling body. Escape / Back closes the sheet first
// (useEscapeClose runs in the capture phase and stops the event, so the drawer and the player never see it); Left / Right on a tab
// switches tab. The body scrolls (both axes) inside the sheet, so a wide table never scrolls the page.
import { useEffect, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { stepTab } from "../lib/sportSheets";
import "./SportSheet.css";

export function SportSheet({ title, hint, tabs, tab, onTab, onClose, children }: { title: string; hint: string; tabs: { key: string; label: string }[]; tab: number; onTab: (i: number) => void; onClose: () => void; children: ReactNode }) {
  useEscapeClose(onClose);
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // Focus lands on the selected tab; the opener gets it back when the sheet closes
    const was = document.activeElement as HTMLElement | null;
    root.current?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus({ preventScroll: true });
    return () => was?.focus?.({ preventScroll: true });
  }, []);
  const onKey = (e: React.KeyboardEvent) => {
    if (e.key !== "ArrowLeft" && e.key !== "ArrowRight") return;
    const n = stepTab(tab, e.key === "ArrowRight" ? 1 : -1, tabs.length);
    if (n === tab) return;
    e.preventDefault();
    e.stopPropagation();
    onTab(n);
    window.requestAnimationFrame(() => root.current?.querySelectorAll<HTMLElement>('[role="tab"]')[n]?.focus({ preventScroll: true }));
  };
  return createPortal(
    <div className="sportsheet-scrim" onClick={onClose}>
      <div ref={root} className="sportsheet" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()} onKeyDown={onKey}>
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
