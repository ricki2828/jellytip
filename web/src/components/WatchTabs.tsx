import { navActive, pageTabFor, pageTabs, type Place } from "../lib/navModel";
import { hubNow, loadHub, onHubChange } from "../api/collections";
import { fetchHome, onJourneysChange, peekHome } from "../api/journeysV1";
import { uid } from "../api/jellyfin";
import { createJourneysTab } from "../lib/journeysTab";
import { afterStartup } from "../lib/startup";
import { useEffect, useRef, useState } from "react";
import { useSlidingPill } from "../lib/slidingPill";

const journeysTab = createJourneysTab({ peek: peekHome, fetch: fetchHome, user: uid });

/** The Movies tabs (Movies · Collections · Favorites · Journeys) or the Shows tabs (Shows · Collections · Favorites). */
export function WatchTabs({ place }: { place: Place }) {
  const active = pageTabFor(place.name);
  const page = navActive(place) === "shows" ? "Shows" : "Movies";
  const [, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    const bump = () => setTick((n) => n + 1);
    void afterStartup().then(() => {
      if (!alive) return;
      void loadHub();
      if (page === "Movies" && place.name !== "journeys") void journeysTab.opened(); // the Journeys page asks by itself
    });
    const offs = [onHubChange(bump), onJourneysChange(bump), journeysTab.onChange(bump)];
    return () => {
      alive = false;
      for (const off of offs) off();
    };
  }, [page, place.name]);
  const tabs = pageTabs(place, { collections: (hubNow()?.length ?? 0) > 0, journeys: journeysTab.shown() });
  const strip = useRef<HTMLDivElement>(null);
  const pill = useRef<HTMLSpanElement>(null);
  const shown = `${active}|${tabs.map((t) => t.key).join(",")}`;
  useSlidingPill(strip, pill, shown);
  // Large text can make the strip wider than the screen: the current tab stays in view
  useEffect(() => {
    const el = strip.current;
    const a = el?.querySelector<HTMLElement>("a.active");
    if (el && a && el.scrollWidth > el.clientWidth) el.scrollLeft = a.offsetLeft - (el.clientWidth - a.offsetWidth) / 2;
  }, [shown]);
  return (
    <div className="sub-tabs watch-tabs" role="tablist" aria-label={page} ref={strip}>
      <span className="tab-pill" ref={pill} aria-hidden />
      {tabs.map((t) => (
        <a key={t.key} href={t.href} role="tab" aria-selected={active === t.key} data-nav className={active === t.key ? "active" : ""}>
          {t.label}
        </a>
      ))}
    </div>
  );
}
