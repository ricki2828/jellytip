// Discover (admins only; the server refuses anyone else): what isn't in the library yet. Movies or TV: Trending /
// Popular / Upcoming / New releases rows, or one genre as a grid; a search box (films and series together). Tiles show
// "In library" or the request state; a tile opens its details page, where Get it is. Back finds this page as it was left.
import { useCallback, useEffect, useRef, useState } from "react";
import { discoverGenres, discoverList, discoverSearch, DISCOVER_PATHS, type DiscoverPage } from "../api/companion";
import { placeIn, titleKey, withPlace, wordsOf, type DiscoverSection, type DiscoverTitle, type Genre, type MediaType } from "../lib/discover";
import { LoadError } from "../components/LoadError";
import { PosterCard } from "../components/PosterCard";
import { uid } from "../api/jellyfin";
import { stateText } from "../lib/getItText";
import { useIsPhone } from "../lib/device";
import { askedFor, openPick } from "../lib/openMissing";
import { go } from "../lib/router";
import "./Discover.css";

const SECTIONS: [DiscoverSection, string][] = [
  ["trending", "Trending"],
  ["popular", "Popular"],
  ["upcoming", "Upcoming"],
  ["new", "New releases"],
];

const openTile = (t: DiscoverTitle) => (t.itemId ? go(`/item/${t.itemId}`) : openPick(t));

/** `place`: the row it is in, as one title can be in several (Back finds the tile by it; its label changes once it is asked for). */
function DiscoverTile({ t, width, place }: { t: DiscoverTitle; width: number; place: string }) {
  const asked = askedFor({ kind: t.mediaType === "tv" ? "series" : "film", tmdbId: t.tmdbId });
  const state = stateText(t.state, t.progress) ?? (asked ? stateText("requested") : null);
  const label = `${t.title}${t.year ? ` (${t.year})` : ""}${t.mediaType === "tv" ? " · series" : ""}${state ? ` · ${state}` : ""}`;
  const tag = t.state === "downloading" && t.progress != null ? `${t.progress}%` : state ?? undefined;
  return <PosterCard width={width} src={t.posterUrl} name={t.title} label={label} tag={tag} faded={t.state === "in_library"} fkey={`${place}|${titleKey(t)}`} onOpen={() => openTile(t)} />;
}

/** One section as a row (loads when the page opens; the server caches TMDB). */
function SectionRow({ title, path, media, width }: { title: string; path: string; media: MediaType; width: number }) {
  const [items, setItems] = useState<DiscoverTitle[] | null | undefined>(undefined);
  useEffect(() => {
    let alive = true;
    setItems(undefined);
    discoverList(path, media).then((p) => alive && setItems(p?.items ?? null));
    return () => {
      alive = false;
    };
  }, [path, media]);
  if (items === null || (items && items.length === 0)) return null;
  return (
    <section data-row-id={path} className="row discover-row">
      <h2 className="row-title">{title}</h2>
      <div className="row-scroll">
        {items
          ? items.map((t) => <DiscoverTile key={titleKey(t)} t={t} width={width} place={path} />)
          : Array.from({ length: 7 }, (_, i) => <div key={i} className="poster card-skeleton" style={{ width }} />)}
      </div>
    </section>
  );
}

/** A paged grid (one genre, or search results) with "More" for the next page. `open`: pages to start with; `onPages`: how many are open. */
function PagedGrid({ title, load, empty, open, onPages }: { title: string; load: (page: number) => Promise<DiscoverPage | null>; empty: string; open: () => number; onPages: (n: number) => void }) {
  const [pages, setPages] = useState<DiscoverPage[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const now = useRef<{ load: typeof load; first: number } | null>(null); // what is on screen; Try again asks for as many pages
  useEffect(() => {
    let alive = true;
    setPages(null);
    setBusy(false);
    if (now.current?.load !== load) now.current = { load, first: open() };
    void Promise.all(Array.from({ length: now.current.first }, (_, i) => load(i + 1))).then((ps) => {
      if (!alive) return;
      const gap = ps.indexOf(null); // one that didn't come: up to there, and More asks again
      setPages((gap < 0 ? ps : ps.slice(0, gap)) as DiscoverPage[]);
    });
    return () => {
      alive = false;
    };
  }, [load, attempt]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (pages?.length) onPages(pages.length);
  }, [pages]); // eslint-disable-line react-hooks/exhaustive-deps
  const items = pages ? [...new Map(pages.flatMap((p) => p.items).map((t) => [titleKey(t), t])).values()] : null;
  const last = pages?.[pages.length - 1];
  if (pages && !pages.length) return <LoadError inline title="Couldn't load this list" message="Something went wrong." onRetry={() => setAttempt((n) => n + 1)} />;
  return (
    <section className="grid-section">
      <h2 className="row-title">{pages === null ? "Loading…" : items?.length ? title : empty}</h2>
      <div className="poster-grid">
        {items?.map((t) => (
          <DiscoverTile key={titleKey(t)} t={t} width={0} place="grid" />
        ))}
      </div>
      {last && last.page < last.totalPages && (
        <div className="discover-more">
          <button
            className="btn"
            data-nav
            disabled={busy}
            onClick={async () => {
              setBusy(true);
              const next = await load(last.page + 1);
              if (now.current?.load !== load) return; // another genre or other words meanwhile
              if (next) setPages((ps) => [...(ps ?? []), next]);
              setBusy(false);
            }}
          >
            {busy ? "Loading…" : "More"}
          </button>
        </div>
      )}
    </section>
  );
}

export function Discover() {
  const phone = useIsPhone();
  const width = phone ? 112 : 150;
  const user = uid();
  const [back] = useState(() => placeIn(history.state, user));
  const [media, setMedia] = useState<MediaType>(back?.media ?? "movie");
  const [genres, setGenres] = useState<Genre[]>([]);
  const [genre, setGenre] = useState<number | null>(back?.genre ?? null);
  const [q, setQ] = useState(back?.q ?? "");
  const [term, setTerm] = useState(() => wordsOf(back?.q ?? ""));
  const [pages] = useState(() => ({ first: back?.pages ?? 1, now: back?.pages ?? 1 })); // of the grid: to start with (once), and open now

  useEffect(() => {
    setGenres([]);
    discoverGenres(media).then(setGenres);
  }, [media]);

  useEffect(() => {
    const t = setTimeout(() => setTerm(wordsOf(q)), 300);
    return () => clearTimeout(t);
  }, [q]);

  const genreName = genres.find((g) => g.id === genre)?.name;
  // Stable per inputs so the grids reload only when they change
  const searchLoad = useCallback((p: number) => discoverSearch(term, p), [term]);
  const genreLoad = useCallback((p: number) => discoverList(DISCOVER_PATHS.section("genre", media, genre, p), media), [media, genre]);
  const keep = () => {
    if (!location.hash.startsWith("#/discover")) return; // already leaving: that entry isn't ours
    try {
      history.replaceState(withPlace(history.state, { user, media, genre, q, pages: pages.now }), "");
    } catch {
      // Safari limits how often: the next change keeps it
    }
  };
  useEffect(keep, [user, media, genre, q]); // eslint-disable-line react-hooks/exhaustive-deps
  const grid = {
    open: () => {
      const n = pages.first;
      pages.first = 1;
      pages.now = n;
      return n;
    },
    onPages: (n: number) => {
      pages.now = n;
      keep();
    },
  };

  return (
    <div className="discover">
      <div className="discover-head">
        <h1 className="page-title">Discover</h1>
        <div className="chips" role="radiogroup" aria-label="Movies or TV">
          {(["movie", "tv"] as MediaType[]).map((m) => (
            <button key={m} className={`chip${media === m ? " on" : ""}`} data-nav role="radio" aria-checked={media === m} onClick={() => m !== media && (setMedia(m), setGenre(null))}>
              {m === "movie" ? "Movies" : "TV"}
            </button>
          ))}
        </div>
      </div>
      <input className="search-input" data-nav type="search" placeholder="Search all films and series" value={q} onChange={(e) => setQ(e.target.value)} />
      {term ? (
        <PagedGrid title={`Results for “${term}”`} empty={`Nothing found for “${term}”`} load={searchLoad} {...grid} />
      ) : (
        <>
          {genres.length > 0 && (
            <div className="chips discover-genres" role="radiogroup" aria-label="Genre">
              <button className={`chip${genre == null ? " on" : ""}`} data-nav role="radio" aria-checked={genre == null} onClick={() => setGenre(null)}>
                All
              </button>
              {genres.map((g) => (
                <button key={g.id} className={`chip${genre === g.id ? " on" : ""}`} data-nav role="radio" aria-checked={genre === g.id} onClick={() => setGenre(g.id)}>
                  {g.name}
                </button>
              ))}
            </div>
          )}
          {genre != null ? (
            <PagedGrid title={`${genreName ?? "Genre"} · ${media === "movie" ? "films" : "series"}`} empty="Nothing in this genre right now." load={genreLoad} {...grid} />
          ) : (
            <>
              {SECTIONS.map(([s, label]) => (
                <SectionRow key={`${s}:${media}`} title={label} path={DISCOVER_PATHS.section(s, media)} media={media} width={width} />
              ))}
              <DiscoverUnavailable media={media} />
            </>
          )}
        </>
      )}
    </div>
  );
}

/** Every section unavailable (server without Discover, or not allowed): say so instead of an empty page. */
function DiscoverUnavailable({ media }: { media: MediaType }) {
  const [none, setNone] = useState(false);
  useEffect(() => {
    let alive = true;
    setNone(false);
    discoverList(DISCOVER_PATHS.section("trending", media), media).then((p) => alive && setNone(!p?.items.length));
    return () => {
      alive = false;
    };
  }, [media]);
  return none ? <p className="empty discover-empty">Discover isn't available from the server right now.</p> : null;
}
