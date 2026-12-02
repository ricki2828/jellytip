// The "Recording is paused" notice (lib/recPause.ts words), one look everywhere it appears.
import type { RecPause } from "../lib/recPause";
import "./RecPauseNote.css";

export function RecPauseNote({ pause, action }: { pause: RecPause; action?: { label: string; onClick: () => void } }) {
  const [head, ...rest] = pause.line.split(": ");
  return (
    <div className="rec-pause" role="status">
      <p>
        <strong>{head}.</strong> {rest.join(": ")} {pause.advice && <span className="rec-pause-advice">{pause.advice}</span>}
        {pause.skipped && <span className="rec-pause-advice"> {pause.skipped}</span>}
      </p>
      {action && (
        <button className="btn small" data-nav onClick={action.onClick}>
          {action.label}
        </button>
      )}
    </div>
  );
}
