import { useId, useLayoutEffect, useRef, useState } from "react";
import { JT_ACCENT, JtIcon, jtDrawing, type JtIconProps } from "./JtIcon.tsx";
import { JT_ICONS } from "./icons.gen.ts";
import { JT_DIP } from "./dip.gen.ts";
import { createDip, dipForm } from "./dip.ts";

interface Props extends JtIconProps {
  on: boolean;
  /** Turning off is instant, because another item took over. Set it for tabs and the rail; leave it off for a toggle. */
  offAtOnce?: boolean;
}

/**
 * JtIcon whose changes move (direction A, provisional). `on` dips the icon or lets the coat fall back; a new `name` swaps
 * the drawing at once and its coat comes up from the bottom. The first render is still. Both can change mid-move.
 */
export function JtDipIcon({ offAtOnce = false, ...icon }: Props) {
  const { name, on, size = 24 } = icon;
  const small = jtDrawing(name, size) !== JT_ICONS[name];
  const form = dipForm(name, small);
  const clip = `jt-dip-${useId().replace(/\W/g, "")}`;
  const svg = useRef<SVGSVGElement>(null);
  const shown = useRef({ name, on, small });
  const [dip] = useState(createDip);

  // Before paint, so the first frame of a change already shows the coat where it was
  useLayoutEffect(() => {
    const was = shown.current;
    shown.current = { name, on, small };
    if (was.name === name && was.on === on) {
      if (was.small !== small) dip.stop();
      return;
    }
    if (svg.current && form) {
      dip.change(svg.current, form, { iconChanged: was.name !== name, on, offAtOnce }, { form: dipForm(was.name, was.small), on: was.on });
    } else {
      dip.stop();
    }
  }, [name, on, small, form, offAtOnce, dip]);
  useLayoutEffect(() => dip.stop, [dip]);

  return (
    <JtIcon
      {...icon}
      ref={svg}
      under={
        form && (
          <g className="jt-dip" display="none" clipPath={`url(#${clip})`}>
            <clipPath id={clip}>
              <path d={form.d} />
            </clipPath>
            <path className="jt-dip-wave" d={small ? JT_DIP.waveSmall : JT_DIP.wave} fill={on ? JT_ACCENT : "currentColor"} />
          </g>
        )
      }
    />
  );
}
