import { useEffect, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";

/**
 * System 2030 Unified CinemaSheet: frosted obsidian slide-over on Desktop, bottom sheet on Phone.
 * Consumes Escape / Android systemBack() cleanly before navigating back.
 */
export function CinemaSheet({ open, title, subtitle, onClose, children }: { open: boolean; title: string; subtitle?: string | null; onClose: () => void; children: ReactNode }) {
  const closeRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!open) return;
    const prev = document.activeElement as HTMLElement | null;
    closeRef.current?.focus({ preventScroll: true });
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        onClose();
      }
    };
    document.addEventListener("keydown", onKey, true);
    return () => {
      document.removeEventListener("keydown", onKey, true);
      prev?.focus?.({ preventScroll: true });
    };
  }, [open, onClose]);

  if (!open) return null;

  return createPortal(
    <>
      <div className="cs-scrim open" onClick={onClose} aria-hidden />
      <aside className="cs-sheet open" role="dialog" aria-modal="true" aria-label={title}>
        <div className="cs-head">
          <div className="cs-head-text">
            <h3 className="cs-title">{title}</h3>
            {subtitle && <div className="cs-sub">{subtitle}</div>}
          </div>
          <button ref={closeRef} className="cs-close" type="button" onClick={onClose} aria-label="Close">
            <svg viewBox="0 0 24 24" aria-hidden>
              <path d="M6 6l12 12M18 6 6 18" />
            </svg>
          </button>
        </div>
        <div className="cs-body">{children}</div>
      </aside>
    </>,
    document.body,
  );
}

export function CinemaSheetGroup({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="cs-group">
      <div className="cs-group-label">{label}</div>
      <div className="cs-list">{children}</div>
    </div>
  );
}
