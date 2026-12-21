import { WATCH_TAB_LABEL, watchTabFor, watchTabHref, type WatchTabKey } from "../lib/navModel";
import { hubNow, loadHub, onHubChange } from "../api/collections";
import { afterStartup } from "../lib/startup";
import { useEffect, useRef, useState } from "react";
import { useSlidingPill } from "../lib/slidingPill";

const BASE_TABS: WatchTabKey[] = ["movies", "shows", "collections", "mylist"];

/** Sub-tab strip shown above Watch room screens (Movies · Shows · Collections · My List). */
export function WatchTabs({ current }: { current: string }) {
  const active = watchTabFor(current);
  const [, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    void afterStartup().then(() => {
      if (alive) void loadHub();
    });
    const off = onHubChange(() => setTick((n) => n + 1));
    return () => {
      alive = false;
      off();
    };
  }, []);
  const hasHub = (hubNow()?.length ?? 0) > 0;
  const tabs = BASE_TABS.filter((k) => k !== "collections" || hasHub || current === "collections" || current === "collectionrow");
  const strip = useRef<HTMLDivElement>(null);
  const pill = useRef<HTMLSpanElement>(null);
  useSlidingPill(strip, pill, `${active}|${tabs.join(",")}`);
  return (
    <div className="sub-tabs watch-tabs" role="tablist" aria-label="Watch" ref={strip}>
      <span className="tab-pill" ref={pill} aria-hidden />
      {tabs.map((k) => (
        <a key={k} href={watchTabHref(k)} role="tab" aria-selected={active === k} data-nav className={active === k ? "active" : ""}>
          {WATCH_TAB_LABEL[k]}
        </a>
      ))}
    </div>
  );
}
