// Search's tiles: the best match, posters with a line under them (no source badge: what you can do is the group's heading and the
// button), and the rows for people, collections and lists.
import { useEffect, useMemo, useReducer, useState, type ReactNode } from "react";
import { imageUrl, uid, type Item } from "../api/jellyfin";
import { useIsPhone } from "../lib/device";
import { ItemStore } from "../lib/itemStore";
import { vodTech } from "../lib/iptvVod";
import { OpenLater } from "../lib/openLater";
import { go } from "../lib/router";
import type { ListHit, SearchEntry } from "../lib/search";
import { episodeLine, playWord, plural, titleLine, type EpisodeHit } from "../lib/searchPage";
import { episodePath, playPathOf, quickPathOf, showAtSeason, showPath, titlePath } from "../screens/searchPlay";
import { Backdrop } from "./Backdrop";
import { stateText } from "./GetItSheet";
import { menuSubject, safeArt } from "./IptvTile";
import { PosterCard } from "./PosterCard";
import { itemsByIds } from "./ServerRow";

// ---------- the library's own items (pictures, watched marks), kept for the session per person ----------

const store = new ItemStore<Item>(uid);
/** `asker`: the person when these were asked for. */
export const keepItems = (list: Item[], asker: string) => store.keep(list, asker);

export interface LibItems {
  get: (id: string) => Item | undefined;
  /** The server doesn't give this person the item (deleted, or not theirs to see): no tile. */
  gone: (id: string) => boolean;
}
export function useLibItems(ids: string[]): LibItems {
  const [version, bump] = useReducer((x: number) => x + 1, 0);
  const key = ids.join(",");
  useEffect(() => {
    let alive = true;
    if (key) void store.load(key.split(","), itemsByIds).then((changed) => alive && changed && bump());
    return () => {
      alive = false;
    };
  }, [key]);
  // a new object when something came in: what is worked out from it is worked out again
  return useMemo(() => ({ get: (id) => store.get(id), gone: (id) => store.gone(id) }), [version]);
}

/** Everything here that opens after a lookup goes through this; Search drops it when the words change or the page is left. */
export const opener = new OpenLater(go);

/** A title's page; a library show at the season the words named. */
function openTitle(e: SearchEntry): void {
  if (e.source === "library" && e.kind === "series" && e.season != null) return opener.open(showAtSeason("library", e.id!, e.season), titlePath(e));
  opener.cancel();
  go(titlePath(e));
}

// ---------- posters ----------

export const usePosterWidth = () => (useIsPhone() ? 112 : 150);

function Tile({ poster, title, line, children, onClick }: { poster: ReactNode; title: string; line: string; children?: ReactNode; onClick: () => void }) {
  const width = usePosterWidth();
  return (
    <div className="sr-tile" style={{ width }}>
      {poster}
      {/* the poster (or the button below) is the control and says all of this; a tap on the words does the same */}
      <div className="sr-cap" aria-hidden onClick={onClick}>
        <strong>{title}</strong>
        <span>{line}</span>
      </div>
      {children}
    </div>
  );
}

export interface TileProps {
  e: SearchEntry;
  itemKey?: string;
  lib: LibItems;
  untitled?: boolean;
  /** A small honest note on the picture ("Language not confirmed"). */
  note?: string | null;
  onOpened?: () => void;
  onGetIt?: (e: SearchEntry) => void;
  /** Added from this page a moment ago. */
  requested?: boolean;
}

export function TitleTile({ e, itemKey, lib, untitled, note, onOpened, onGetIt, requested }: TileProps) {
  const width = usePosterWidth();
  const line = titleLine(e);
  const label = `${e.title}, ${line}${note ? `, ${note}` : ""}`;
  if (e.source === "discover") {
    const word = e.original ? "Get the original" : "Get it";
    const now = e.requested ?? (requested ? "requested" : null);
    const state = stateText(now, e.progress);
    // a film on its way is done; a show can still get more seasons, so its button keeps opening the sheet
    const done = !!state && e.kind !== "series";
    const open = () => {
      if (done) return;
      opener.cancel(); // the sheet is what they want now
      onGetIt?.({ ...e, requested: now });
    };
    return (
      <Tile title={e.title} line={line} onClick={open} poster={<div aria-hidden onClick={open}><PosterCard width={width} src={e.posterUrl} name={e.title} /></div>}>
        <button className="btn sr-get" data-nav data-key={itemKey} data-fkey={itemKey} aria-disabled={done || undefined} aria-label={!state ? `${word}: ${label}` : `${label}, ${state}${done ? "" : ". Get more seasons"}`} onClick={open}>
          {state ?? word}
        </button>
      </Tile>
    );
  }
  const open = () => {
    onOpened?.();
    openTitle(e);
  };
  const it = e.source === "library" ? lib.get(e.id!) : undefined;
  if (e.source === "library" && lib.gone(e.id!)) return null;
  const iptv = e.source === "iptv" ? { id: e.iptvId!, title: e.title, year: e.year, quality: e.quality, tech: e.tech, poster: e.poster ?? null, backdrop: e.backdrop ?? null, tmdbId: e.tmdbId, played: e.played } : null;
  return (
    <Tile
      title={e.title || it?.Name || ""}
      line={line}
      onClick={open}
      poster={
        iptv ? (
          <PosterCard width={width} src={safeArt(iptv.poster ?? iptv.backdrop, 480)} name={e.title} label={label} tag={note ?? undefined} tech={vodTech(iptv)} watched={!!e.played} iptvMenu={menuSubject(iptv)} onOpen={open} />
        ) : (
          <PosterCard width={width} item={it} name={e.title || it?.Name} label={e.title ? label : `${it?.Name ?? ""}, ${line}`} untitled={untitled} onOpen={open} />
        )
      }
    />
  );
}

export function EpisodeTile({ ep, lib, onOpened }: { ep: EpisodeHit; lib: LibItems; onOpened: () => void }) {
  const width = usePosterWidth();
  if (ep.source === "library" && lib.gone(ep.showId)) return null;
  const line = episodeLine(ep);
  const open = () => {
    onOpened();
    opener.open(episodePath(ep), showPath(ep));
  };
  const label = `${ep.title}, episode, ${line}`;
  return (
    <Tile
      title={ep.title}
      line={line}
      onClick={open}
      poster={ep.source === "library" ? <PosterCard width={width} item={lib.get(ep.showId)} name={ep.show ?? ep.title} label={label} onOpen={open} /> : <PosterCard width={width} src={safeArt(ep.poster, 480)} name={ep.show ?? ep.title} label={label} onOpen={open} />}
    />
  );
}

// ---------- the best match ----------

const mins = (it?: Item) => {
  const m = it?.RunTimeTicks ? Math.round(it.RunTimeTicks / 600_000_000) : 0;
  return m ? `${m >= 60 ? `${Math.floor(m / 60)} h ` : ""}${m % 60} min` : null;
};

export function BestMatch({ e, itemKey, lib, onOpened }: { e: SearchEntry; itemKey: string; lib: LibItems; onOpened: () => void }) {
  const [starting, setStarting] = useState(false);
  const it = e.source === "library" ? lib.get(e.id!) : undefined;
  if (e.source === "library" && lib.gone(e.id!)) return null;
  const tag = it?.BackdropImageTags?.[0];
  const art = e.source === "iptv" ? safeArt(e.backdrop ?? e.poster, 960) : it && tag ? imageUrl(it.Id, "Backdrop", { tag, fillWidth: 1280, quality: 80 }) : null;
  const word = playWord(e.source);
  const details = () => {
    onOpened();
    openTitle(e);
  };
  const play = () => {
    if (starting) return;
    onOpened();
    setStarting(true);
    opener.open(playPathOf(e), quickPathOf(e), () => setStarting(false));
  };
  return (
    <section className="sr-best" aria-label="Best match">
      {art && <Backdrop url={art} focal={null} />}
      <div className="sr-best-shade" onClick={details} />
      <div className="sr-best-text">
        <h2>
          <button className="sr-best-title" data-nav data-key={itemKey} onClick={details} aria-label={`${e.title}, details`}>
            {e.title}
          </button>
        </h2>
        <p>{[titleLine(e), e.kind === "film" ? mins(it) : null].filter(Boolean).join(" · ")}</p>
        <button className="btn primary sr-play" data-nav data-key={itemKey} data-fkey="search-play" aria-busy={starting} aria-label={`${word} ${e.title}`} onClick={play}>
          <svg className="btn-play-ic" viewBox="0 0 24 24" aria-hidden>
            <path d="M6.5 4.8v14.4L19 12Z" />
          </svg>
          {word}
        </button>
      </div>
    </section>
  );
}

// ---------- people, collections, lists ----------

const ICON = {
  person: <path d="M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8ZM4.5 20a7.5 7.5 0 0 1 15 0" />,
  collection: <path d="M4 9h16v11H4zM6 5.5h12M8 2.5h8" />,
  list: <path d="M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01" />,
};

function LinkLine({ icon, img, title, sub, itemKey, onOpen }: { icon: keyof typeof ICON; img?: string | null; title: string; sub: string; itemKey: string; onOpen: () => void }) {
  const [failed, setFailed] = useState(false);
  return (
    <button className="sr-link" data-nav data-key={itemKey} aria-label={`${title}, ${sub}`} onClick={onOpen}>
      <span className="sr-thumb" aria-hidden>
        {img && !failed ? (
          <img src={img} alt="" loading="lazy" decoding="async" onError={() => setFailed(true)} />
        ) : (
          <svg viewBox="0 0 24 24">{ICON[icon]}</svg>
        )}
      </span>
      <span className="sr-line-text">
        <strong>{title}</strong>
        <span>{sub}</span>
      </span>
    </button>
  );
}

export function PersonLine({ e, itemKey, onOpened }: { e: SearchEntry; itemKey: string; onOpened: () => void }) {
  const img = e.imageTag ? imageUrl(e.personId!, "Primary", { tag: e.imageTag, fillWidth: 120, fillHeight: 120, quality: 85 }) : null;
  return <LinkLine icon="person" img={img} title={e.title} sub={[e.role ?? "Person", e.filmCount ? plural(e.filmCount, "title") : null].filter(Boolean).join(" · ")} itemKey={itemKey} onOpen={() => (onOpened(), go(`/person/${e.personId}?name=${encodeURIComponent(e.title)}`))} />;
}

export function CollectionLine({ e, itemKey, onOpened }: { e: SearchEntry; itemKey: string; onOpened: () => void }) {
  const unit = e.hubId ? "title" : "film";
  const count = !e.total ? null : e.inLibrary != null ? `${e.inLibrary} of ${plural(e.total, unit)} here` : plural(e.total, unit);
  // TMDB collections have their own page; TV ones are Collections-hub rows
  return <LinkLine icon="collection" title={e.title} sub={["Collection", count].filter(Boolean).join(" · ")} itemKey={itemKey} onOpen={() => (onOpened(), go(e.hubId ? `/collections/${encodeURIComponent(e.hubId)}` : `/collection/${e.tmdbCollectionId}`))} />;
}

export function ListLine({ l, itemKey, onOpened }: { l: ListHit; itemKey: string; onOpened: () => void }) {
  return <LinkLine icon="list" title={l.name} sub={[l.source === "letterboxd" ? "Letterboxd list" : "List", l.count ? plural(l.count, "film") : null].filter(Boolean).join(" · ")} itemKey={itemKey} onOpen={() => (onOpened(), go(`/list/${l.slug}`))} />;
}
