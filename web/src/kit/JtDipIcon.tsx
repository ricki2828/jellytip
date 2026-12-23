import { useId, useLayoutEffect, useRef, useState } from "react";
import { JtIcon, jtDrawing, type JtIconProps } from "./JtIcon.tsx";
import { JT_ICONS } from "./icons.gen.ts";
import { JT_DIP } from "./dip.gen.ts";
import { JT_ACCENT, createDip, dipForm, type JtTurnOn } from "./dip.ts";

interface Props extends JtIconProps {
  on: boolean;
  /** Turning off is instant, because another item took over. Set it for tabs and the rail; leave it off for a toggle. */
  offAtOnce?: boolean;
  /** The control this icon belongs to has focus. The coat follows when it arrives; nothing plays when it goes. */
  focused?: boolean;
  /** Add one for each press of "skip 10 seconds", and the coat goes up and comes back. */
  ticks?: number;
  turnOn?: JtTurnOn;
}

/**
 * JtIcon whose changes move. `on` dips the icon or lets the coat fall back; a new `name` swaps the drawing at once and its coat
 * comes up from the bottom. The first render is still. Any of them can change mid-move; when several change at once, the
 * change of name or on is the one that plays.
 */
export function JtDipIcon({ offAtOnce = false, focused = false, ticks = 0, turnOn = "dip", ...icon }: Props) {
  const { name, on, size = 24 } = icon;
  const small = jtDrawing(name, size) !== JT_ICONS[name];
  const form = dipForm(name, small);
  const clip = `jt-dip-${useId().replace(/\W/g, "")}`;
  const svg = useRef<SVGSVGElement>(null);
  const shown = useRef({ name, on, small, focused, ticks });
  const [dip] = useState(createDip);

  // Before paint, so the first frame of a change already shows the coat where it was
  useLayoutEffect(() => {
    const was = shown.current;
    shown.current = { name, on, small, focused, ticks };
    if (!svg.current || !form) {
      dip.stop();
    } else if (was.name !== name || was.on !== on) {
      const change = { iconChanged: was.name !== name, on, offAtOnce, turnOn };
      dip.change(svg.current, form, change, { form: dipForm(was.name, was.small), on: was.on }, small);
    } else if (was.small !== small) {
      dip.stop();
    } else if (was.ticks !== ticks) {
      dip.tick(svg.current, form, on, small);
    } else if (focused && !was.focused) {
      dip.surge(svg.current, form, on, small);
    }
  }, [name, on, small, focused, ticks, form, offAtOnce, turnOn, dip]);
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
