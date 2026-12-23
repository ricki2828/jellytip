import { useState } from "react";
import { JtDipIcon } from "../kit/JtDipIcon.tsx";

/** Skip back or forward in the player: the arrow and the number of seconds; each press ticks the icon once. */
export function SkipButton({ seconds, onSkip }: { seconds: number; onSkip: (seconds: number) => void }) {
  const [ticks, setTicks] = useState(0);
  const back = seconds < 0;
  const label = `${back ? "Back" : "Forward"} ${Math.abs(seconds)} seconds`;
  return (
    <button
      className="btn ghost"
      data-nav
      aria-label={label}
      title={label}
      onClick={() => {
        setTicks((n) => n + 1);
        onSkip(seconds);
      }}
    >
      <JtDipIcon name={back ? "seek-back" : "seek-forward"} on={false} ticks={ticks} />
      {Math.abs(seconds)}
    </button>
  );
}
