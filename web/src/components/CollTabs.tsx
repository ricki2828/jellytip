// Movies | TV Shows | All switch, shared by the Collections hub and Search. Choice persists via lib/collections (loadTab/saveTab).
import { useRef, useState } from "react";
import { loadTab, saveTab, startTab, type CollectionSection, type CollTab } from "../lib/collections";
import "../screens/Collections.css";

export const COLL_TAB_LABELS = [["movie", "Movies"], ["tv", "TV Shows"], ["all", "All"]] as const;

/**
 * The hub's filter: what the person picked (remembered across screens and sessions), else where it starts. That needs the list, so it
 * is decided when the list arrives (until then the page says Loading) and stays put when the list is refreshed.
 */
export function useCollTab(fromShows: boolean, hub: CollectionSection[] | null): [CollTab, (t: CollTab) => void] {
  const [picked, setPicked] = useState<CollTab | null>(() => loadTab(fromShows));
  const start = useRef<CollTab | null>(null);
  if (start.current === null && hub?.length) start.current = startTab(hub, fromShows);
  return [picked ?? start.current ?? "movie", (t) => { saveTab(t, fromShows); setPicked(t); }];
}

export function CollTabs({ tab, onChange }: { tab: CollTab; onChange: (t: CollTab) => void }) {
  return (
    <div className="coll-seg" role="tablist" aria-label="Type">
      {COLL_TAB_LABELS.map(([t, label]) => (
        <button key={t} role="tab" aria-selected={tab === t} className={`coll-seg-btn${tab === t ? " on" : ""}`} data-nav onClick={() => onChange(t)}>{label}</button>
      ))}
    </div>
  );
}
