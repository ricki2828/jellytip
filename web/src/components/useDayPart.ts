import { useEffect, useState } from "react";
import { msToChange, partAt, type DayPart } from "../lib/dayPart";

/** "Today" / "Tonight" now; changes by itself at 5 am and 5 pm, and is right again when the page comes back from the background. */
export function useDayPart(): DayPart {
  const [part, setPart] = useState(() => partAt(Date.now()));
  useEffect(() => {
    let t: ReturnType<typeof setTimeout>;
    const tick = () => {
      clearTimeout(t);
      const now = Date.now();
      setPart(partAt(now));
      t = setTimeout(tick, msToChange(now) + 50);
    };
    const seen = () => {
      if (!document.hidden) tick();
    };
    tick();
    document.addEventListener("visibilitychange", seen);
    return () => {
      clearTimeout(t);
      document.removeEventListener("visibilitychange", seen);
    };
  }, []);
  return part;
}
