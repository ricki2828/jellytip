import { useEffect, useRef, useState } from "react";
import type { Item } from "../api/jellyfin";
import { useIsPhone } from "../lib/device";
import { go } from "../lib/router";
import { Card, CARD_W, PHONE_CARD_W } from "./Card";
import { filmCount, PersonTile } from "./PersonTile";
import { PosterCard } from "./PosterCard";
import { signalOf } from "../api/me";
import { inOrder } from "../lib/rows";
import { DELETED_EVENT, isDeleted } from "../lib/libDelete";

const POSTER_W = 150;
const PHONE_POSTER_W = 112;

interface Props {
  title: string;
  /** Items, or a loader called once the row nears the viewport. */
  items?: Item[];
  load?: () => Promise<Item[]>;
  onFocusItem?: (item: Item) => void;
  autoFocusFirst?: boolean;
  onOpen?: (item: Item) => void;
  /** "poster" = 2:3 Primary posters; anything else the 16:9 titled tiles. */
  layout?: "standard" | "poster";
  /** Ids whose art has no title in it: those tiles draw the title. */
  untitled?: Set<string>;
  /** Header becomes a link (a person's filmography, a franchise page). */
  onTitle?: () => void;
  /** Person rows: a portrait tile first (same height as the row's tiles), opening the filmography. */
  person?: { id: string; name: string; imageTag?: string | null; count?: number } | null;
  /** More tiles after the items (My list: IPTV titles beside library ones). */
  extra?: { id: string; node: React.ReactNode }[];
  /** With `extra`: ids in display order (library ids undashed); items not named go last, library first. */
  order?: string[];
  /** One line under the title saying why (For you: "Because you like …"). */
  reason?: string | null;
  /** Stable id for Back (lib/scrollMemory); without one the title is the key. */
  rowId?: string;
}

/** Calls `load` once the element nears the viewport; null while waiting, [] when it failed or came back empty. */
export function useLazyItems(ref: React.RefObject<Element | null>, items?: Item[], load?: () => Promise<Item[]>): Item[] | null {
  const [loaded, setLoaded] = useState<Item[] | null>(items ?? null);
  const loadRef = useRef(load);
  loadRef.current = load;

  useEffect(() => {
    if (items) setLoaded(items);
  }, [items]);

  useEffect(() => {
    if (items || !loadRef.current || loaded) return;
    const el = ref.current;
    if (!el) return;
    const io = new IntersectionObserver(
      (es) => {
        if (!es.some((e) => e.isIntersecting)) return;
        io.disconnect();
        loadRef.current!()
          .then(setLoaded)
          .catch(() => setLoaded([]));
      },
      { rootMargin: "600px 0px" }, // one batched Jellyfin call covers the rows coming up next
    );
    io.observe(el);
    return () => io.disconnect();
  }, [ref, items, loaded]);
  return loaded;
}

export function RowTitle({ title, onTitle }: { title: string; onTitle?: () => void }) {
  if (!onTitle) return <h2 className="row-title">{title}</h2>;
  return (
    <h2 className="row-title">
      <button className="row-title-link" data-nav onClick={onTitle}>
        {title}
        <span className="row-title-more" aria-hidden>
          ›
        </span>
      </button>
    </h2>
  );
}

export function Row({ title, items, load, onFocusItem, autoFocusFirst, onOpen, layout, untitled, onTitle, person, extra, order, reason, rowId }: Props) {
  const ref = useRef<HTMLElement>(null);
  const lazy = useLazyItems(ref, items, load);
  // "Not interested" takes a title out of the row at once (the server drops it from tomorrow's rows)
  const [, bump] = useState(0);
  useEffect(() => {
    const on = () => bump((n) => n + 1);
    window.addEventListener("jellytip-signals", on);
    window.addEventListener(DELETED_EVENT, on); // deleted from the server: gone from every row at once
    return () => {
      window.removeEventListener("jellytip-signals", on);
      window.removeEventListener(DELETED_EVENT, on);
    };
  }, []);
  const loaded = lazy && lazy.filter((it) => !signalOf(it.Id).notInterested && !isDeleted(it.Id) && !isDeleted(it.SeriesId ?? ""));
  const phone = useIsPhone();
  const poster = layout === "poster";
  const posterW = phone ? PHONE_POSTER_W : POSTER_W;
  const cardH = Math.round(((phone ? PHONE_CARD_W : CARD_W) * 9) / 16);

  if (loaded && loaded.length === 0 && !extra?.length) return null;

  const libTile = (it: Item, i: number) =>
    poster ? (
      <PosterCard
        key={it.Id}
        item={it}
        width={posterW}
        onOpen={() => (onOpen ? onOpen(it) : go(`/item/${it.Id}`))}
        onFocus={onFocusItem && (() => onFocusItem(it))}
        autoFocus={autoFocusFirst && i === 0}
        untitled={untitled?.has(it.Id)}
      />
    ) : (
      <Card key={it.Id} item={it} onFocusItem={onFocusItem} autoFocus={autoFocusFirst && i === 0} onOpen={onOpen} untitled={untitled?.has(it.Id)} />
    );
  const tiles = (items: Item[] | null) => {
    if (!items)
      return Array.from({ length: 6 }, (_, i) => (
        <div key={i} className={poster ? "poster card-skeleton" : "card card-skeleton"} style={poster ? { width: phone ? PHONE_POSTER_W : POSTER_W } : undefined} />
      ));
    const all = [...items.map((it, i) => ({ id: it.Id.replace(/-/g, ""), node: libTile(it, i) })), ...(extra ?? [])];
    if (!extra?.length || !order?.length) return all.map((t) => t.node);
    // Mixed row: the server's interleaved order (newest first); anything it did not name keeps library-first order at the end
    return inOrder(all, order).map((t) => t.node);
  };
  return (
    <section className={poster ? "row poster-row" : "row"} ref={ref} data-row-id={rowId}>
      <RowTitle title={title} onTitle={onTitle} />
      {reason && <p className="row-reason">{reason}</p>}
      <div className="row-scroll">
        {person && (
          <PersonTile
            id={person.id}
            name={person.name}
            imageTag={person.imageTag}
            width={poster ? posterW : Math.round((cardH * 2) / 3)}
            sub={person.count ? filmCount(person.count) : undefined}
          />
        )}
        {tiles(loaded)}
      </div>
    </section>
  );
}
