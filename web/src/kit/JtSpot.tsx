import { useId, useLayoutEffect, useRef } from "react";
import { JtIcon, type JtIconProps } from "./JtIcon.tsx";
import { JT_ACCENT } from "./dip.ts";
import { JT_DIP } from "./dip.gen.ts";
import { JT_EASINGS, prefersReducedMotion } from "./motion.ts";
import { JT_MOVES, JT_SPOT_FORMS } from "./moves.gen.ts";

interface Props extends Omit<JtIconProps, "name" | "on"> {
  name?: JtIconProps["name"];
  /** False, or turned false on the way: at rest. */
  arrive?: boolean;
}

const down = (y: number) => `translateY(${y}px)`;

/**
 * An empty-state drawing that arrives once: it fades in, then the coat runs down it (0.8 s from its first render), and rests as
 * JtIcon draws it. It never plays again while it stays mounted. Under reduced motion it is simply there.
 */
export function JtSpot({ name = "spot", size = 120, arrive = true, ...icon }: Props) {
  const form = JT_SPOT_FORMS[name];
  const clip = `jt-spot-${useId().replace(/\W/g, "")}`;
  const svg = useRef<SVGSVGElement>(null);
  const arrived = useRef(false);

  // Before paint, so the finished drawing is never seen before it arrives
  useLayoutEffect(() => {
    const root = svg.current;
    const coat = root?.querySelector<SVGElement>(".jt-p-coat");
    const layer = root?.querySelector<SVGElement>(".jt-spot");
    const slab = root?.querySelector<SVGElement>(".jt-spot-slab");
    if (arrived.current || !root || !coat || !layer || !slab || !form) return;
    if (!arrive || prefersReducedMotion() || typeof root.animate !== "function") {
      arrived.current = true;
      return;
    }
    const { delayMs, ms, split, overshoot, fallEasing, fadeDelayMs, fadeMs } = JT_MOVES.spot;
    const fade = root.animate([{ opacity: 0 }, { opacity: 1 }], { delay: fadeDelayMs, duration: fadeMs, easing: JT_EASINGS.cinema, fill: "backwards" });
    const run = slab.animate(
      [
        { transform: down(0), easing: fallEasing },
        { transform: down(form.dip + overshoot), offset: split, easing: JT_DIP.setEasing },
        { transform: down(form.dip) },
      ],
      { delay: delayMs, duration: ms, fill: "both" },
    );
    layer.style.display = "inline";
    coat.style.opacity = "0";
    const stop = () => {
      run.onfinish = null;
      fade.cancel();
      run.cancel();
      layer.style.display = coat.style.opacity = "";
    };
    run.onfinish = () => {
      arrived.current = true;
      stop();
    };
    return stop;
  }, [arrive, form]);

  return (
    <JtIcon
      {...icon}
      name={name}
      size={size}
      ref={svg}
      under={
        form && (
          <g className="jt-spot" display="none" clipPath={`url(#${clip})`}>
            <clipPath id={clip}>
              <path d={form.d} />
            </clipPath>
            <path className="jt-spot-slab" d={form.slab} fill={JT_ACCENT} />
          </g>
        )
      }
    />
  );
}
