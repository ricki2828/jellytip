import { JT_ICONS, type JtIconData, type JtIconName } from "./icons.gen.ts";

interface Props {
  name: JtIconName;
  /** Height in px. The width follows the drawing's own shape (icons are square, spot drawings are not). */
  size?: number;
  /** Only for an icon that stands alone. Next to a word, or inside a labelled button, leave it out. */
  title?: string;
  className?: string;
}

/**
 * One kit drawing in the text colour. Every part carries `jt-p jt-p-<part>` for CSS or jtAnimate. Stroked parts have
 * pathLength 1, so jtTrim (or stroke-dasharray) draws them on without measuring anything.
 */
export function JtIcon({ name, size = 24, title, className }: Props) {
  const { viewBox, parts }: JtIconData = JT_ICONS[name];
  return (
    <svg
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
      {parts.map((p, i) => (
        <path
          key={i}
          className={`jt-p jt-p-${p.part}`}
          d={p.d}
          opacity={p.alpha}
          {...(p.stroke
            ? { stroke: "currentColor", strokeWidth: p.width, strokeLinecap: p.cap, strokeLinejoin: p.join, pathLength: 1 }
            : { fill: "currentColor", fillRule: p.evenOdd ? "evenodd" : undefined })}
        />
      ))}
    </svg>
  );
}
