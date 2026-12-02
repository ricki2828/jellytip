// #/homevideos/<library>[/<folder>][?photo=<id>] — Home Movies (TV: JellytipHomeMovies, CollectionFolderPhotoAlbum). A grid of the
// folder's folders, videos and photos in SortName order. A folder descends (a new history entry, so Back goes up one level), a video
// plays in the library player (it resumes from its own position), a photo opens the slideshow. Load failure: LoadError with Retry;
// only a 404 is "missing". The slideshow's open state is the ?photo= query, so Back / Escape close it.
import { useEffect, useRef, useState } from "react";
import { LoadError } from "../components/LoadError";
import { failureMessage, statusOf } from "../lib/loadError";
import { folderItems, oneItem, openSlideshow, peekFolder } from "../api/homeVideos";
import { imageUrl, runtimeText, type Item } from "../api/jellyfin";
import { back, go } from "../lib/router";
import { homeVideosPath, openFor, stepIndex, swipeDir } from "../lib/homeMovies";
import "./HomeMovies.css";

export function HomeMovies({ lib, folder, photo }: { lib: string; folder: string | null; photo: string | null }) {
  const parent = folder ?? lib;
  const [items, setItems] = useState<Item[] | null>(() => peekFolder(parent));
  const [err, setErr] = useState<number | null>(null);
  const [title, setTitle] = useState<string | null>(null);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    setErr(null);
    const hit = tick === 0 ? peekFolder(parent) : null;
    if (hit) setItems(hit);
    else {
      setItems(null);
      folderItems(parent).then(
        (r) => alive && setItems(r),
        (e) => alive && setErr(statusOf(e)),
      );
    }
    oneItem(parent).then((i) => alive && setTitle(i.Name), () => undefined);
    return () => {
      alive = false;
    };
  }, [parent, tick]);

  if (err === 404)
    return (
      <div className="homevideos hv-page">
        <p className="empty">This folder isn't available.</p>
      </div>
    );
  if (err != null)
    return (
      <div className="homevideos hv-page">
        <LoadError title="Couldn't load this folder" message={failureMessage(err)} onRetry={() => setTick((t) => t + 1)} onBack={() => back()} />
      </div>
    );
  const open = (it: Item) => {
    switch (openFor(it.Type)) {
      case "play":
        return go(`/play/${it.Id.toLowerCase()}`);
      case "folder":
        return go(homeVideosPath(lib, it.Id.toLowerCase()));
      case "slideshow":
        return go(homeVideosPath(lib, folder, it.Id.toLowerCase()));
    }
  };
  return (
    <div className="homevideos hv-page">
      <h1 className="page-title">{title ?? "Home Movies"}</h1>
      {items == null ? (
        <p className="empty">Loading…</p>
      ) : items.length === 0 ? (
        <p className="empty">Nothing here yet.</p>
      ) : (
        <div className="hv-grid">
          {items.map((it) => (
            <Tile key={it.Id} it={it} onOpen={() => open(it)} />
          ))}
        </div>
      )}
      {photo && <Slideshow key={`${parent}:${photo}`} parent={parent} start={photo} onClose={() => back(homeVideosPath(lib, folder))} />}
    </div>
  );
}

function Tile({ it, onOpen }: { it: Item; onOpen: () => void }) {
  const kind = openFor(it.Type);
  const [failed, setFailed] = useState(false);
  const art = it.ImageTags?.Primary && !failed ? imageUrl(it.Id, "Primary", { tag: it.ImageTags.Primary, fillWidth: 420, quality: 80 }) : null;
  const left = kind === "play" && it.RunTimeTicks && it.UserData?.PlaybackPositionTicks ? Math.min(1, it.UserData.PlaybackPositionTicks / it.RunTimeTicks) : 0;
  const sub = kind === "folder" ? "Folder" : kind === "play" ? runtimeText(it.RunTimeTicks) ?? "Video" : "Photo";
  return (
    <button className={`hv-tile ${kind}`} data-nav data-fid={it.Id} onClick={onOpen} aria-label={`${it.Name}, ${sub}`}>
      <span className="hv-art">
        {art ? <img src={art} alt="" loading="lazy" decoding="async" draggable={false} onError={() => setFailed(true)} /> : <span className="hv-noart" aria-hidden>{kind === "folder" ? "▤" : kind === "play" ? "▶" : "▣"}</span>}
        {kind === "play" && <span className="hv-badge" aria-hidden>▶</span>}
        {left > 0 && (
          <span className="hv-bar" aria-hidden>
            <span style={{ width: `${Math.round(left * 100)}%` }} />
          </span>
        )}
      </span>
      <span className="hv-name">{it.Name}</span>
      <span className="hv-sub">{sub}</span>
    </button>
  );
}

/** Full-screen photos of one folder: arrows / swipe step, Escape or Close goes back. The start photo is found by id (paged, as TV). */
function Slideshow({ parent, start, onClose }: { parent: string; start: string; onClose: () => void }) {
  const [state, setState] = useState<{ ids: string[]; i: number } | "failed" | null>(null);
  const [tick, setTick] = useState(0);
  const ids = useRef<string[]>([]);
  useEffect(() => {
    let alive = true;
    setState(null);
    openSlideshow(parent, start, (all) => {
      ids.current = all;
      if (alive) setState((s) => (s && s !== "failed" ? { ...s, ids: all } : s));
    }).then(
      (r) => {
        ids.current = r.ids;
        if (alive) setState({ ids: r.ids, i: r.index });
      },
      () => alive && setState("failed"),
    );
    return () => {
      alive = false;
    };
  }, [parent, start, tick]);
  const step = (dir: 1 | -1) => setState((s) => (s && s !== "failed" ? { ...s, i: stepIndex(s.i, s.ids.length, dir) } : s));
  useEffect(() => {
    const on = (e: KeyboardEvent) => {
      if (e.key !== "ArrowLeft" && e.key !== "ArrowRight") return;
      e.preventDefault();
      e.stopImmediatePropagation(); // not the page's spatial navigation underneath
      step(e.key === "ArrowRight" ? 1 : -1);
    };
    window.addEventListener("keydown", on, true);
    return () => window.removeEventListener("keydown", on, true);
  }, []);
  const touch = useRef<{ x: number; y: number } | null>(null);
  const cur = state && state !== "failed" ? state : null;
  const next = cur ? cur.ids[stepIndex(cur.i, cur.ids.length, 1)] : null;
  return (
    <div
      className="hv-show"
      role="dialog"
      aria-label="Photos"
      onTouchStart={(e) => (touch.current = { x: e.touches[0].clientX, y: e.touches[0].clientY })}
      onTouchEnd={(e) => {
        const t = touch.current;
        touch.current = null;
        if (!t) return;
        const d = swipeDir(e.changedTouches[0].clientX - t.x, e.changedTouches[0].clientY - t.y);
        if (d) step(d);
      }}
    >
      {cur && <img key={cur.ids[cur.i]} className="hv-photo" src={imageUrl(cur.ids[cur.i], "Primary", { maxWidth: 2400, quality: 85 })} alt={`Photo ${cur.i + 1} of ${cur.ids.length}`} draggable={false} />}
      {next && cur && cur.ids.length > 1 && <link rel="prefetch" as="image" href={imageUrl(next, "Primary", { maxWidth: 2400, quality: 85 })} />}
      {state == null && <p className="hv-show-note">Loading…</p>}
      {state === "failed" && (
        <div className="hv-show-note">
          <LoadError inline title="Couldn't load the photos" message="Something went wrong." onRetry={() => setTick((t) => t + 1)} />
        </div>
      )}
      <button className="hv-show-btn hv-close" data-nav data-autofocus onClick={onClose} aria-label="Close">
        ✕
      </button>
      {cur && cur.ids.length > 1 && (
        <>
          <button className="hv-show-btn hv-prev" data-nav onClick={() => step(-1)} aria-label="Previous photo">
            ‹
          </button>
          <button className="hv-show-btn hv-next" data-nav onClick={() => step(1)} aria-label="Next photo">
            ›
          </button>
        </>
      )}
      {cur && <div className="hv-count">{cur.i + 1} / {cur.ids.length}</div>}
    </div>
  );
}
