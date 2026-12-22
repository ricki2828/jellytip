import type { ReactNode, Ref } from "react";
import { JT_ICONS, type JtIconData, type JtIconName, type JtIconPart } from "./icons.gen.ts";

/** At this height and below an icon uses its small drawing: fewer details, heavier line. */
export const JT_SMALL_MAX = 18;

export const JT_ACCENT = "var(--accent-jelly)";

export interface JtIconProps {
  name: JtIconName;
  /** Height in px. The width follows the drawing's own shape (icons are square, spot drawings are not). */
  size?: number;
  /** Selected, in the list, watched: the drawing's "on" look, with its accent. The change is instant; JtDipIcon moves. */
  on?: boolean;
  /** Only for an icon that stands alone. Next to a word, or inside a labelled button, leave it out. */
  title?: string;
  className?: string;
}

interface Internal {
  ref?: Ref<SVGSVGElement>;
  /** Drawn beneath every part: for a motion that needs a layer of its own. */
  under?: ReactNode;
}

export function jtDrawing(name: JtIconName, size: number): Omit<JtIconData, "small"> {
  const icon: JtIconData = JT_ICONS[name];
  return (size <= JT_SMALL_MAX && icon.small) || icon;
}

function paint(p: JtIconPart, on: boolean) {
  const colour = p.accent === "always" || (on && p.accent === "on") ? JT_ACCENT : "currentColor";
  return p.stroke
    ? { stroke: colour, strokeWidth: p.width, strokeLinecap: p.cap, strokeLinejoin: p.join, pathLength: 1 }
    : { fill: colour, fillRule: p.evenOdd ? ("evenodd" as const) : undefined };
}

/**
 * One kit drawing in the text colour. Every part carries `jt-p jt-p-<part>` for CSS or jtAnimate. Stroked parts have
 * pathLength 1, so jtTrim (or stroke-dasharray) draws them on without measuring anything.
 */
export function JtIcon({ name, size = 24, on = false, title, className, ref, under }: JtIconProps & Internal) {
  const { viewBox, parts } = jtDrawing(name, size);
  return (
    <svg
      ref={ref}
      className={className ? `jt-icon ${className}` : "jt-icon"}
      viewBox={viewBox.join(" ")}
      width={(size * viewBox[2]) / viewBox[3]}
      height={size}
      fill="none"
      role={title ? "img" : undefined}
      aria-label={title}
      aria-hidden={title ? undefined : true}
      focusable="false"
    >
      {title && <title>{title}</title>}
      {under}
      {parts.map((p, i) => (
        <path key={i} className={`jt-p jt-p-${p.part}`} d={p.d} opacity={on ? (p.onAlpha ?? p.alpha) : p.alpha} {...paint(p, on)} />
      ))}
    </svg>
  );
}
