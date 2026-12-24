// Home hero: follows the focused/hovered tile (debounced), shows the companion's hero backdrop (≠ tile art),
// then a muted local trailer after a short rest. Click / Enter on the hero turns the sound on.
import { heroDetailsPath, heroTrailerId } from "../lib/vodId";
import { useEffect, useRef, useState } from "react";
import type { Item } from "../api/jellyfin";
import { backdropInfo, extras, type Extras } from "../api/companion";
import { heroItemId, heroPick, type ImagePick } from "../lib/art";
import { go } from "../lib/router";
import { useVideoBlocked } from "../lib/videoFocus";
import { useSoundBack } from "../lib/soundBack";
import { jfTarget, type PreviewTarget } from "../lib/trailerPreview";
import { usePreviewLifecycle, useTrailerPreview } from "../lib/useTrailerPreview";
import { STALL_RELEASE_MS } from "../lib/heroRest";
import { atTrailerEnd, previewStart } from "../lib/trailerStart";
import { setHeroPlaying, setHeroSound } from "../lib/heroTrailer";
import { Backdrop } from "./Backdrop";
import { ScoreLine } from "./ScoreLine";
import { infoLine, TitleLogo } from "./TitleBlock";
import { HeroQuote } from "./Reviews";
import { playWord } from "../lib/playLabel";
import { heroView, heroWidth, tmdbHero } from "../lib/heroSize";

const DEBOUNCE_MS = 250;
const RANK_WAIT_MS = 1200; // the companion usually answers well inside this; a premature guess costs a second full-size image

/**
 * The muted preview video's state: sound toggle (Back mutes), the "other video took over" pause, a hidden tab pause,
 * and the single-preview slot. `url` null = nothing playing.
 */
function useHeroVideo(id: string, url: string | null) {
  const [stopped, setStopped] = useState<string | null>(null); // url a newer preview (or the clip ending) switched off
  const [sound, setSound] = useState(false);
  const [hint, setHint] = useState(false);
  const videoRef = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    if (!url) setStopped(null); // the next preview of the same title may play again
  }, [url]);
  const live = url && stopped !== url ? url : null;
  const { hidden } = usePreviewLifecycle(id, live, () => setStopped(url));
  // "Back" while the trailer has sound = mute, as on the TV (shared with the specials' inline videos)
  const back = useSoundBack(id, sound, () => setSound(false));
  const soundOn = () => {
    setSound(true);
    back.soundOn();
  };
  const mute = back.mute;
  // A different trailer (or none) starts muted, and gives the Back entry up
  useEffect(() => {
    if (sound) mute();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [url]);
  useEffect(() => {
    if (videoRef.current) videoRef.current.muted = !sound;
  }, [sound, live]);
  // Another video on the page (trailer break, closet clip) took over: pause, resume when it lets go
  const blocked = useVideoBlocked(id);
  useEffect(() => {
    const el = videoRef.current;
    if (!el) return;
    if (blocked || hidden) {
      el.pause();
      if (sound && blocked) mute(); // its sound must not come back when the hero resumes
    } else el.play().catch(() => undefined);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [blocked, hidden, live]);
  const showHint = () => {
    setHint(true);
    setTimeout(() => setHint(false), 2000);
  };
  return { videoRef, live, sound, soundOn, mute, hint, showHint, stop: () => setStopped(url) };
}

/** What the carousel needs to know of the hero's video: it really plays (the hold starts then), its length, and a stall. */
interface HeroVideoEvents {
  onPlaying: (durationMs: number, offsetMs: number) => void;
  onStall: () => void;
}

/** Starts past the rating card / studio logo (lib/trailerStart). */
function HeroVideo({ v, ev }: { v: ReturnType<typeof useHeroVideo>; ev?: HeroVideoEvents }) {
  const offset = useRef(0);
  const stall = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(stall.current), [v.live]);
  if (!v.live) return null;
  const onMeta = (e: React.SyntheticEvent<HTMLVideoElement>) => {
    const el = e.currentTarget;
    const s = previewStart(v.live ?? "", el.duration * 1000);
    offset.current = s.offsetMs;
    if (s.seek) el.currentTime = s.offsetMs / 1000;
  };
  const progress = () => window.clearTimeout(stall.current);
  const tick = (e: React.SyntheticEvent<HTMLVideoElement>) => {
    progress();
    if (v.live && !v.sound && atTrailerEnd(v.live, e.currentTarget.currentTime)) v.stop();
  };
  const waiting = () => {
    // No progress for STALL_RELEASE_MS: the carousel stops waiting for this trailer
    window.clearTimeout(stall.current);
    stall.current = window.setTimeout(() => ev?.onStall(), STALL_RELEASE_MS);
  };
  const onPlaying = (e: React.SyntheticEvent<HTMLVideoElement>) => {
    progress();
    ev?.onPlaying(e.currentTarget.duration * 1000, offset.current);
  };
  return (
    <video ref={v.videoRef} key={v.live} className="hero-trailer" src={v.live} autoPlay muted={!v.sound} playsInline onLoadedMetadata={onMeta} onPlaying={onPlaying} onTimeUpdate={tick} onWaiting={waiting} onStalled={waiting} onEnded={v.stop} onError={v.stop} />
  );
}

/** An IPTV title the person is on in a row (tile focus / hover / tap). */
export interface IptvHeroTile {
  id: string;
  title: string;
  year?: number | null;
  art: string | null;
  /** `art` is the poster: the title has no backdrop. */
  poster?: boolean;
  /** An episode tile: the IPTV series it belongs to (its Continue entry's seriesId), when it has one. */
  seriesId?: string | null;
}

/** Hero for an IPTV title: its art, then the companion's cached trailer (if any) after a short rest. */
export function IptvHero({ tile: wanted }: { tile: IptvHeroTile }) {
  // Settles like the Jellyfin hero: tiles passed quickly do not each swap the hero
  const [tile, setTile] = useState(wanted);
  useEffect(() => {
    if (wanted.id === tile.id) return;
    const t = setTimeout(() => setTile(wanted), DEBOUNCE_MS);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [wanted.id]);
  // An episode has no trailer of its own: its series' (or none); never a lookup of the episode id
  const trailerId = heroTrailerId(tile);
  const target: PreviewTarget | null = trailerId ? { kind: "iptv", id: trailerId } : null;
  const url = useTrailerPreview(target, { trigger: "focus" });
  const open = heroDetailsPath(tile); // null (an episode with no series id): no Details button, a click does nothing; never the player
  const v = useHeroVideo("hero", url);
  const onClick = () => {
    if (v.live && !v.sound) {
      v.soundOn();
      v.showHint();
    } else if (open) go(open);
  };
  return (
    <div className="hero">
      <Backdrop url={tmdbHero(tile.art, heroWidth(heroView()), tile.poster)} fallback={tile.art} focal={null} kenBurns={!v.live} />
      <HeroVideo v={v} />
      <div className="hero-click" onClick={onClick} aria-hidden />
      <div className="scrim-left" />
      <div className="scrim-bottom" />
      {v.hint && <div className="hero-hint">Sound on · click again for details</div>}
      <div className="hero-text">
        <div className="hero-kicker">via IPTV</div>
        <div className="line strong">{tile.title}</div>
        {tile.year ? <div className="line">{tile.year}</div> : null}
        <div className="buttons">
          {open && (
            <button className="btn primary" data-nav onClick={() => go(open)}>
              Details
            </button>
          )}
          {v.live && (
            <button className="btn" data-nav onClick={() => (v.sound ? v.mute() : v.soundOn())}>
              {v.sound ? "Mute" : "Sound on"}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}

/**
 * `kicker`: where a featured-mix slide came from; `rotating`: the mix is turning (a phone then plays no at-rest trailer). The trailer plays muted once Home is at rest, also while the mix rotates
 * (TV JellytipHeroRest: lib/heroRest); Home's carousel holds its turn for it via lib/heroTrailer.
 */
export function Hero({ item, kicker, rotating = false }: { item: Item | null; kicker?: string; rotating?: boolean }) {
  const [shown, setShown] = useState<Item | null>(null);
  // The kicker changes with the slide that is shown, not the one that is coming (the title is debounced)
  const [shownKicker, setShownKicker] = useState<string | undefined>(undefined);
  const [pick, setPick] = useState<ImagePick>({ url: null, focal: null });
  const [ext, setExt] = useState<Extras | null>(null);
  // Prefs, touch, reduced motion, Save-Data, the at-rest wait, the 3-per-input cap and "never an IPTV URL" are decided in the hook
  const url = useTrailerPreview(shown ? jfTarget(shown) : null, { trigger: "focus", rest: true, rotating });
  const v = useHeroVideo("hero", url);
  const trailer = v.live;
  const { sound, soundOn, mute } = v;
  // Tell the carousel a trailer plays for this slide once it really plays (the 20 s hold counts from the first 'playing', as on TV);
  // a stall of 10 s without progress lets it go on again
  const shownId = shown?.Id ?? null;
  const [playingAt, setPlayingAt] = useState<{ url: string; durationMs: number; offsetMs: number } | null>(null);
  const [stalled, setStalled] = useState<string | null>(null);
  useEffect(() => {
    if (!trailer || !shownId || !playingAt || playingAt.url !== trailer || stalled === trailer) return;
    return setHeroPlaying(shownId, { durationMs: playingAt.durationMs, offsetMs: playingAt.offsetMs });
  }, [trailer, shownId, playingAt, stalled]);
  useEffect(() => {
    if (shownId && trailer) setHeroSound(shownId, sound);
  }, [sound, trailer, shownId, playingAt]);
  const events: HeroVideoEvents = {
    onPlaying: (durationMs, offsetMs) => trailer && setPlayingAt((p) => (p && p.url === trailer ? p : { url: trailer, durationMs, offsetMs })),
    onStall: () => trailer && setStalled(trailer),
  };

  useEffect(() => {
    if (!item) return setShown(null); // nothing to show (e.g. the episode it was on is no longer anyone's next): not a stale one
    const t = setTimeout(() => {
      setShown(item);
      setShownKicker(kicker);
    }, shown ? DEBOUNCE_MS : 0);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [item?.Id]);

  useEffect(() => {
    if (!shown) return;
    let alive = true;
    setExt(null);
    // Wait briefly for the companion's ranking; past that show a non-tile backdrop and upgrade when it arrives
    const quick = setTimeout(() => alive && setPick(heroPick(shown, false)), RANK_WAIT_MS);
    backdropInfo(heroItemId(shown), { priority: "high" }).then(() => {
      clearTimeout(quick);
      if (alive) setPick(heroPick(shown, false));
    });
    const kind = shown.Type === "Movie" ? "movie" : shown.Type === "Series" ? "series" : null;
    if (kind) extras(shown.Id, kind).then((e) => alive && setExt(e));
    return () => {
      alive = false;
      clearTimeout(quick);
    };
  }, [shown]);

  if (!shown) return <div className="hero" />;

  const onHeroClick = () => {
    if (trailer && !sound) {
      soundOn();
      v.showHint();
    } else go(`/item/${shown.Id}`);
  };
  const episodeLine = shown.Type === "Episode" ? `S${shown.ParentIndexNumber} E${shown.IndexNumber} · ${shown.Name}` : null;
  const resume = !shown.UserData?.Played && (shown.UserData?.PlaybackPositionTicks ?? 0) > 0;

  return (
    <div className="hero">
      <Backdrop url={pick.url} focal={pick.focal} kenBurns={!trailer} />
      <HeroVideo v={v} ev={events} />
      <div className="hero-click" onClick={onHeroClick} aria-hidden />
      <div className="scrim-left" />
      <div className="scrim-bottom" />
      {v.hint && <div className="hero-hint">Sound on · click again for details</div>}
      <div className="hero-text">
        {shownKicker && <div className="hero-kicker">{shownKicker}</div>}
        <TitleLogo item={shown} />
        {episodeLine && <div className="line strong">{episodeLine}</div>}
        <div className="line">{infoLine(shown)}</div>
        {shown.Overview && <p className="overview two">{shown.Overview}</p>}
        <HeroQuote item={shown} />
        <ScoreLine extras={ext} />
        <div className="buttons">
          <button className="btn primary" data-nav data-fkey="hero-play" onClick={() => go(`/play/${shown.Id}`)}>
            {playWord(resume, shown.Type === "Episode" ? shown.ParentIndexNumber : null, shown.IndexNumber)}
          </button>
          <button className="btn" data-nav onClick={() => go(`/item/${shown.Id}`)}>
            Details
          </button>
          {trailer && (
            <button className="btn" data-nav onClick={() => (sound ? mute() : soundOn())}>
              {sound ? "Mute" : "Sound on"}
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
