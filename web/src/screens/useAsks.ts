// "Get it" asks for a journey's steps, shared by the path page and the Journeys hub (hero button + strip chips). One ask per step
// at a time; the answer is kept per step of THIS journey (another journey starts clean) and an answer for another journey
// (navigated away and back) is dropped.
import { useEffect, useRef, useState } from "react";
import { getStep } from "../api/journeysV1";
import { canAsk, isCurrent, type JvAsk, type JvStep } from "../lib/journeysV1";

export const askKey = (st: JvStep, i: number): string => `${i}:${st.tmdbId ?? st.title}`;

export function useAsks(id: string, steps: JvStep[]) {
  const [asks, setAsks] = useState<Record<string, JvAsk>>({});
  const showing = useRef(id);
  showing.current = id;
  useEffect(() => setAsks({}), [id]);
  const ask = (i: number) => {
    const st = steps[i];
    if (!st) return;
    const key = askKey(st, i);
    if (!canAsk(asks[key])) return;
    setAsks((a) => ({ ...a, [key]: { state: "asking" } }));
    void getStep(id, steps, i)
      .catch((): JvAsk => ({ state: "error", reason: "Couldn't reach the server. Try again." }))
      .then((r) => {
        if (isCurrent(id, showing.current)) setAsks((a) => ({ ...a, [key]: r }));
      });
  };
  return { asks, ask };
}
