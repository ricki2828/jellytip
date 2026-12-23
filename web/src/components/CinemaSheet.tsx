import { useCallback, useEffect, useLayoutEffect, useRef, useState, type PointerEvent as RPointerEvent, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { dragOffset, exitMs, prefersReducedMotion, releaseVelocity, shouldDismiss, SHEET_OUT_MS, type DragSample } from "../lib/sheetPhysics";

const PHONE_SHEET = "(max-width: 767px), (hover: none) and (pointer: coarse) and (max-height: 520px)";

/**
 * System 2030 Unified CinemaSheet: frosted obsidian slide-over on Desktop, bottom sheet on Phone.
 * Consumes Escape / Android systemBack() cleanly before navigating back.
 * Stage 4: stays mounted for the exit (asymmetric ~320ms in / 220ms out) and, on phones, drags down from the grabber / header with
 * the finger (ref + rAF, one translate3d per frame, no React renders), rubber-banding upward and flick-dismissing.
 */
export function CinemaSheet({ open, title, subtitle, onClose, children }: { open: boolean; title: string; subtitle?: string | null; onClose: () => void; children: ReactNode }) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const sheetRef = useRef<HTMLElement>(null);
  const [mounted, setMounted] = useState(open);
  const [dragOut, setDragOut] = useState(false);
  const drag = useRef<{ id: number; y0: number; dy: number; base: number; target: HTMLElement; samples: DragSample[]; raf: number } | null>(null);

  // open -> mount at once; close -> keep mounted for the exit, then unmount
  useEffect(() => {
    if (open) {
      setMounted(true);
      setDragOut(false);
      if (sheetRef.current) sheetRef.current.style.transform = "";
      return;
    }
    const t = window.setTimeout(() => setMounted(false), exitMs(prefersReducedMotion()));
    return () => window.clearTimeout(t);
  }, [open]);

  const paint = useCallback(() => {
    const d = drag.current;
    if (!d) return;
    d.raf = 0;
    if (sheetRef.current) sheetRef.current.style.transform = `translate3d(0, ${d.base + dragOffset(d.dy)}px, 0)`;
  }, []);
  const endDrag = useCallback(() => {
    const d = drag.current;
    if (!d) return;
    drag.current = null;
    cancelAnimationFrame(d.raf);
    try {
      d.target.releasePointerCapture?.(d.id);
    } catch {
      /* already released */
    }
    sheetRef.current?.classList.remove("dragging");
  }, []);
  // closing (Escape, scrim, programmatic) or unmounting mid-drag: drop the gesture so it cannot move a reopened sheet
  useEffect(() => {
    if (!open) endDrag();
    return endDrag;
  }, [open, endDrag]);
  const onDown = (e: RPointerEvent<HTMLElement>) => {
    if (!open || !e.isPrimary || (e.pointerType === "mouse" && e.button !== 0) || !matchMedia(PHONE_SHEET).matches) return;
    if ((e.target as HTMLElement).closest("button")) return;
    e.currentTarget.setPointerCapture?.(e.pointerId);
    // a drag that starts during the entrance takes over from where the animation is: read the rendered offset, cancel the animation, keep it
    const el = sheetRef.current;
    let base = 0;
    if (el) {
      base = typeof DOMMatrixReadOnly !== "undefined" ? new DOMMatrixReadOnly(getComputedStyle(el).transform).m42 : 0;
      el.getAnimations?.().forEach((a) => a.cancel());
      if (base) el.style.transform = `translate3d(0, ${base}px, 0)`;
      el.classList.add("dragging");
    }
    drag.current = { id: e.pointerId, y0: e.clientY, dy: 0, base, target: e.currentTarget, samples: [{ y: e.clientY, t: e.timeStamp }], raf: 0 };
  };
  const onMove = (e: RPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || d.id !== e.pointerId) return;
    d.dy = e.clientY - d.y0;
    d.samples.push({ y: e.clientY, t: e.timeStamp });
    if (d.samples.length > 8) d.samples.shift();
    if (!d.raf) d.raf = requestAnimationFrame(paint);
  };
  const onUp = (e: RPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || d.id !== e.pointerId) return;
    endDrag();
    // the release itself is a sample: a finger that stopped before lifting has no flick velocity
    d.dy = e.clientY - d.y0;
    d.samples.push({ y: e.clientY, t: e.timeStamp });
    const el = sheetRef.current;
    const h = el?.offsetHeight ?? 0;
    if (e.type !== "pointercancel" && shouldDismiss(d.base + d.dy, releaseVelocity(d.samples), h, d.dy)) {
      // fly out from where the finger left it, then let the normal close unmount it
      if (el) el.style.transform = `translate3d(0, ${h}px, 0)`;
      setDragOut(true);
      onClose();
    } else if (el) {
      el.style.transform = "";
    }
  };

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

  // the closing sheet is inert: no focus, no taps, no AT while it slides away (focus went back to the opener already)
  // layout effect: runs before the focus effect above, so a reopen inside the exit window is focusable again
  useLayoutEffect(() => {
    const el = sheetRef.current;
    if (!el) return;
    el.inert = !open;
    if (!open && el.contains(document.activeElement)) (document.activeElement as HTMLElement).blur();
  }, [open, mounted]);

  if (!open && !mounted) return null;
  const closing = !open;

  return createPortal(
    <>
      <div className={`cs-scrim ${closing ? "closing" : "open"}`} onClick={closing ? undefined : onClose} aria-hidden />
      <aside ref={sheetRef} className={`cs-sheet ${closing ? "closing" : "open"}${dragOut ? " drag-out" : ""}`} style={{ ["--cs-out-ms" as string]: `${SHEET_OUT_MS}ms` }} role={closing ? "presentation" : "dialog"} aria-modal={closing ? undefined : "true"} aria-label={title}>
        <div className="cs-grab" aria-hidden onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp} />
        <div className="cs-head" onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp}>
          <div className="cs-head-text">
            <h3 className="cs-title">{title}</h3>
            {subtitle && <div className="cs-sub">{subtitle}</div>}
          </div>
          <button ref={closeRef} className="cs-close" type="button" data-nav onClick={onClose} aria-label="Close">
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
