// Details for movies, series and episodes. Backdrop = companion detailsIndex (≠ hero, ≠ tile), info block bottom-left only;
// series get season chips + episodes, episodes get prev/next; cast and more-like-this sit further down.
import { LIST_WORDS } from "../lib/listWords";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  getSession,
  episodes as getEpisodes,
  episodesComplete,
  seriesEpisodesComplete,
  getItem,
  localTrailers,
  personImage,
  runtimeText,
  seasons as getSeasons,
  setFavorite,
  setPlayed,
  similar,
  TICKS_PER_SECOND,
  type Item,
} from "../api/jellyfin";
import { backdropInfo, episodeArtFor, extras, peekBackdropInfo, type Extras } from "../api/companion";
import { trailerStreamUrl } from "../api/playback";
import { emitSignal, useDetailDwell, useTrailerWatch } from "../api/signals";
import { libraryTarget } from "../lib/signals";
import { heroItemId, heroPick, type ImagePick } from "../lib/art";
import { back, go } from "../lib/router";
import { playFrom } from "../lib/playMoment";
import { JtDipIcon } from "../kit/JtDipIcon.tsx";
import { JtIcon } from "../kit/JtIcon.tsx";
import { jtPress } from "../kit/press.ts";
import { backoffMs } from "../lib/retry";
import { failureMessage, statusOf } from "../lib/loadError";
import { LoadError } from "../components/LoadError";
import { focusFirst } from "../lib/spatial";
import { useIsPhone } from "../lib/device";
import { jfTarget } from "../lib/trailerPreview";
import { useTrailerPreview } from "../lib/useTrailerPreview";
import { Card } from "../components/Card";
import { Row } from "../components/Row";
import { SimilarRow } from "../components/SimilarRow";
import { ScoreLine } from "../components/ScoreLine";
import { DownloadButton, SeasonDownloadButton } from "../components/DownloadButton";
import { infoLine, TitleLogo } from "../components/TitleBlock";
import { DetailsQuote, ReviewsRow } from "../components/Reviews";
import { TasteButtons } from "../components/TasteButtons";
import { RecommendButton } from "../components/RecommendSheet";
import { CinemaSheet, CinemaSheetGroup } from "../components/CinemaSheet";
import { HttpError } from "../api/jellyfin";
import { episodeLength } from "../lib/epLength";
import { detailBadges, fileBadges, hasVideoTech, techOf } from "../lib/techBadges";
import { companionCall } from "../api/companionCall";
import { usePrefs } from "../api/me";
import { DeleteFromServer } from "../components/DeleteFromServer";
import { SubtitleSearchDialog } from "../components/SubtitleSearchDialog";
import { useCanManageSubtitles } from "../lib/useSubtitleAccess";
import { canSearchSeasons, defaultSearchLanguage } from "../lib/remoteSubtitles";
import { resultText, runSeasonSubtitles, type Progress } from "../lib/seasonSubtitles";
import { IPTV_SEASON_PREFIX, iptvSeasonKey, iptvSeasonRows, mergeEpisodes, mergeSeasonBlocks, mergeSeasons, presentEpisodes, episodeStatus, type EpRow } from "../lib/seasonEpisodes";
import { iptvResumeAt, seriesPrimary, splitEpisodes, type SeriesNextClaim, type SplitEp } from "../lib/splitNext";
import { seriesNextFor } from "../api/iptv";
import { iptvSeriesFor } from "../api/seasonIptv";
import type { VodDetail } from "../lib/iptvVod";
import { playIptvEpisode, playIptvFilm } from "./filmPlay";
import { EpisodePlaceholder } from "../components/EpisodePlaceholder";
import { GetItSheet } from "../components/GetItSheet";
import { WaysToWatch, useDownloaded } from "../components/WaysToWatch";
import { availabilityOf, type IptvCopy, type Way } from "../lib/availability";
import { EndsAt, FilmPanel, SeenRow, SourceStrip, Starring } from "../components/FilmPanel";
import { filePicture, pictureWords, SOURCE_LABEL, sourceChoices, soundWords, type SourceKey } from "../lib/plainSource";
import { EpisodeGrid, ShowSource, ShowWatchers } from "../components/ShowPanel";
import { mins, ownProgress, seasonFacts } from "../lib/showProgress";
import { episodeName } from "../lib/episodeName";
import { iptvMovieFor, type MovieIptv } from "../api/movieIptv";
import { vodPath } from "../lib/iptvVod";
import { askedSeason, DetailsHero, DetailsLoading, EpisodeList, HeroOverview, PeopleRow, rememberSeason, SeasonChips, TrailerModal, useFrozenPrimary, type EpisodeEntry } from "../components/DetailsScaffold";

function fmtClock(ticks: number) {
  const s = Math.floor(ticks / TICKS_PER_SECOND);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  return h ? `${h}h ${m}m` : `${m}m`;
}

/** How long the details page waits (dark) for the companion's backdrop ranking before choosing without it. */
const RANK_WAIT_MS = 800;

type Primary = NonNullable<ReturnType<typeof seriesPrimary>>;

/**
 * The button when the merged list has no slot (episodes without numbers, a specials-only series): the old library rule over
 * the files, a started one first, else the first unwatched, else the first. Null = nothing to play.
 */
function libraryOnlyPrimary(all: Item[]): Primary | null {
  const files = all.filter((e) => e.LocationType !== "Virtual");
  const pick = files.find((e) => (e.UserData?.PlaybackPositionTicks ?? 0) > 0) ?? files.find((e) => !e.UserData?.Played) ?? files[0];
  if (!pick) return null;
  const ticks = pick.UserData?.PlaybackPositionTicks ?? 0;
  const lib = { id: pick.Id, season: pick.ParentIndexNumber ?? null, episode: pick.IndexNumber ?? null, name: pick.Name, played: !!pick.UserData?.Played, positionTicks: ticks };
  const ep: SplitEp = { season: pick.ParentIndexNumber ?? 0, episode: pick.IndexNumber ?? 0, lib, iptv: null, played: lib.played, inProgress: ticks > 0 && !lib.played };
  return { ep, resume: ep.inProgress, next: false };
}

/** A failed load: "missing" = a 404 (final); otherwise the status, and when the automatic retry fires. */
type LoadFail = { kind: "missing" } | { kind: "retry"; status: number; retryAt: number };

/** How long the series page's primary button waits for the episodes, the IPTV lookup and the server's next */
const SPLIT_WAIT_MS = 6000;

/** The pressed button's icon, and only it, dips in size once. */
const pressIcon = (e: { currentTarget: Element }) => {
  const icon = e.currentTarget.querySelector(".jt-icon");
  if (icon) jtPress(icon);
};

export function Details({ id }: { id: string }) {
  const [item, setItem] = useState<Item | null>(null);
  const [error, setError] = useState<LoadFail | null>(null);
  // A failed load asks again by itself (5 s doubling to 5 min while mounted); only a 404 is "not found"
  const [attempt, setAttempt] = useState(0);
  const loadFails = useRef({ id, n: 0 });
  const [pick, setPick] = useState<ImagePick>({ url: null, focal: null });
  const [ext, setExt] = useState<Extras | null>(null);
  const [trailerId, setTrailerId] = useState<string | null>(null);
  const [showTrailer, setShowTrailer] = useState(false);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [overviewOpen, setOverviewOpen] = useState(false);
  const [seasonList, setSeasonList] = useState<Item[]>([]);
  const [season, setSeason] = useState<string | null>(null);
  // Series: every episode (all seasons, with placeholders) and the server's merged next, for the primary button (lib/splitNext)
  const [seriesEps, setSeriesEps] = useState<Item[] | null>(null);
  const [claim, setClaim] = useState<{ v: SeriesNextClaim | null } | null>(null);
  const seasonPicked = useRef(false);
  const [seasonsDone, setSeasonsDone] = useState(false);
  const [allEps, setAllEps] = useState<{ season: string; items: Item[] } | null>(null);
  const [iptvDone, setIptvDone] = useState(false);
  const [iptvSeries, setIptvSeries] = useState<VodDetail | null>(null);
  const [getIt, setGetIt] = useState(false);
  const [movieIptv, setMovieIptv] = useState<MovieIptv | null>(null);
  const [movieDone, setMovieDone] = useState(false);
  const [online, setOnline] = useState(() => typeof navigator === "undefined" || navigator.onLine !== false);
  const [siblings, setSiblings] = useState<Item[]>([]);
  // Phone film page: where Play plays from, once the person switched it
  const [fromPick, setFromPick] = useState<SourceKey | null>(null);
  const nextPictureRef = useRef<{ id: string; words: string | null } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [subtitleProgress, setSubtitleProgress] = useState<Progress | null>(null);
  const [subtitleActive, setSubtitleActive] = useState(false);
  const subtitleLock = useRef(false);
  const canSubs = useCanManageSubtitles();
  const canSeasons = canSearchSeasons(getSession());
  const [findSubs, setFindSubs] = useState(false);
  const { prefs } = usePrefs({ defer: true });
  const phone = useIsPhone();
  // Double feature (from the specials row): "Play both" plays this one, then the pair
  const pairParam = new URLSearchParams(location.hash.split("?")[1] ?? "").get("pair") ?? "";
  const pairId = /^[0-9a-f]{32}$/i.test(pairParam) ? pairParam : null;
  const [, bump] = useState(0);
  const [pairItem, setPairItem] = useState<Item | null>(null);
  useEffect(() => {
    setPairItem(null);
    if (pairId) getItem(pairId).then(setPairItem, () => undefined);
  }, [pairId]);

  useEffect(() => {
    let alive = true;
    let retryTimer: ReturnType<typeof setTimeout> | undefined;
    if (loadFails.current.id !== id) {
      loadFails.current = { id, n: 0 };
      setError(null);
    }
    setItem(null);
    setExt(null);
    setTrailerId(null);
    setShowTrailer(false);
    setOverviewOpen(false);
    setSeasonList([]);
    setAllEps(null);
    setIptvSeries(null);
    setIptvDone(false);
    setMovieIptv(null);
    setMovieDone(false);
    setFromPick(null);
    setGetIt(false);
    setSiblings([]);
    setSeriesEps(null);
    setClaim(null);
    setSeasonsDone(false);
    seasonPicked.current = false;
    getItem(id).then(
      (it) => {
        if (!alive) return;
        if (it.Type === "Season" && it.SeriesId) {
          go(`/item/${it.SeriesId}?season=${it.Id}`, true);
          return;
        }
        setError(null);
        loadFails.current.n = 0;
        setItem(it);
        // One backdrop, never swapped: the ranking already cached by the hero / tiles is used at once; otherwise the
        // page stays dark until it arrives (at most RANK_WAIT_MS), and an answer after that is not applied
        const rankedId = heroItemId(it);
        if (peekBackdropInfo(rankedId)) setPick(heroPick(it, true));
        else {
          let settled = false;
          const settle = () => {
            if (settled || !alive) return;
            settled = true;
            setPick(heroPick(it, true));
          };
          const quick = setTimeout(settle, RANK_WAIT_MS);
          backdropInfo(rankedId, { priority: "high" }).then(() => {
            clearTimeout(quick);
            settle();
          });
        }
        const kind = it.Type === "Movie" ? "movie" : it.Type === "Series" ? "series" : null;
        if (kind) extras(it.Id, kind).then((e) => alive && setExt(e));
        const trailerOf = it.Type === "Episode" ? it.SeriesId : it.Id;
        if (trailerOf) localTrailers(trailerOf).then((t) => alive && setTrailerId(t[0]?.Id ?? null));
        if (it.Type === "Series") {
          getSeasons(it.Id).then((s) => {
            if (!alive) return;
            setSeasonList(s);
            setSeasonsDone(true);
            const wanted = askedSeason();
            // Default: the first season with something unwatched, else the first
            // A ?season= that isn't one of this series' seasons (empty, stale) is ignored
            const asked = wanted ? s.find((x) => x.Id === wanted) : undefined;
            // An IPTV-only season (iptv-season:N) is checked once the IPTV lookup answered (the effect below)
            const askedIptv = wanted?.startsWith(IPTV_SEASON_PREFIX) ? wanted : null;
            if (asked || askedIptv) seasonPicked.current = true; // ?season= wins over the next episode's season
            setSeason(askedIptv ?? (asked ?? s.find((x) => !x.UserData?.Played) ?? s[0])?.Id ?? null);
          }, () => alive && setSeasonsDone(true));
          episodeArtFor(it.Id, { priority: "high" }).then(() => alive && bump((n) => n + 1));
          // A failure is an empty list / no claim for this visit (the button falls back), never remembered
          seriesEpisodesComplete(it.Id).then(
            (e) => alive && setSeriesEps(e),
            () => alive && setSeriesEps([]),
          );
          seriesNextFor(it.Id).then(
            (c) => alive && setClaim({ v: c }),
            () => alive && setClaim({ v: null }),
          );
          iptvSeriesFor(it.Name, it.ProviderIds?.Tmdb).then(
            (v) => {
              if (!alive) return;
              setIptvSeries(v);
              setIptvDone(true);
            },
            () => alive && setIptvDone(true),
          );
          // The primary button never waits past SPLIT_WAIT_MS: whatever hasn't answered by then counts as absent for this visit
          setTimeout(() => {
            if (!alive) return;
            setSeriesEps((e) => e ?? []);
            setClaim((c) => c ?? { v: null });
            setIptvDone(true);
            setSeasonsDone(true);
          }, SPLIT_WAIT_MS);
        }
        if (it.Type === "Movie") {
          iptvMovieFor(it.Name, it.ProviderIds?.Tmdb).then((v) => {
            if (!alive) return;
            setMovieIptv(v);
            setMovieDone(true);
          });
        }
        if (it.Type === "Episode" && it.SeriesId) {
          getEpisodes(it.SeriesId).then((all) => alive && setSiblings(presentEpisodes(all)));
        }
        setTimeout(() => focusFirst(document.querySelector(".details") ?? document), 0);
      },
      // the fetch only: a throw in the success handler above is a bug to see, not a "load failed" to retry
      (e) => {
        if (!alive) return;
        if (e instanceof HttpError && (e.status === 404 || e.status === 400)) return setError({ kind: "missing" }); // missing / malformed id: final
        const wait = backoffMs(++loadFails.current.n);
        setError({ kind: "retry", status: statusOf(e), retryAt: Date.now() + wait });
        retryTimer = setTimeout(() => setAttempt((n) => n + 1), wait);
      },
    );
    return () => {
      alive = false;
      clearTimeout(retryTimer);
    };
  }, [id, attempt]);

  useEffect(() => {
    if (!item || item.Type !== "Series" || !season) return;
    let alive = true;
    setAllEps(null);
    if (season.startsWith(IPTV_SEASON_PREFIX)) return;
    episodesComplete(item.Id, season).then((e) => alive && setAllEps({ season, items: e }));
    return () => {
      alive = false;
    };
  }, [item, season]);

  // Files only for play / download / Resume; the list below also shows placeholders and IPTV-only episodes
  const seasonEntries = useMemo(() => mergeSeasons(seasonList, iptvSeries?.seasons), [seasonList, iptvSeries]);
  // A ?season= IPTV season this title doesn't have (stale link, no IPTV now): the default season instead
  useEffect(() => {
    if (!iptvDone || !season?.startsWith(IPTV_SEASON_PREFIX) || seasonEntries.some((e) => e.key === season)) return;
    seasonPicked.current = false;
    setSeason((seasonList.find((x) => !x.UserData?.Played) ?? seasonList[0])?.Id ?? seasonEntries[0]?.key ?? null);
  }, [iptvDone, season, seasonEntries, seasonList]);
  const iptvOnlyNo = season?.startsWith(IPTV_SEASON_PREFIX) ? Number(season.slice(IPTV_SEASON_PREFIX.length)) : null;
  const cur = allEps && allEps.season === season ? allEps.items : null;
  const eps = useMemo(() => (cur ? presentEpisodes(cur) : null), [cur]);
  const seasonNo = seasonList.find((s) => s.Id === season)?.IndexNumber;
  const rows = useMemo(() => {
    const blocks = mergeSeasonBlocks(iptvSeries?.seasons);
    if (iptvOnlyNo != null) return iptvSeasonRows(blocks.find((s) => s.season === iptvOnlyNo)?.episodes ?? [], iptvSeries?.langUnknown);
    return cur ? mergeEpisodes(cur, blocks.find((s) => s.season === seasonNo)?.episodes, new Date()) : null;
  }, [cur, iptvSeries, seasonNo, iptvOnlyNo]);
  // The primary button over the merged library + IPTV list: the server's claim when the page can place it, else the order
  // rule (lib/splitNext). Waits for the episodes, the IPTV lookup and the claim, so its label never changes under a click.
  const splitReady = item?.Type === "Series" && item.Id === id && seriesEps !== null && iptvDone && claim !== null && seasonsDone;
  const split = useMemo<SplitEp[]>(
    () =>
      seriesEps && iptvDone
        ? splitEpisodes(
            seriesEps.map((e) => {
              const st = episodeStatus(e, new Date());
              return { id: e.Id, season: e.ParentIndexNumber ?? null, episode: e.IndexNumber ?? null, name: e.Name, played: !!e.UserData?.Played, positionTicks: e.UserData?.PlaybackPositionTicks ?? 0, virtual: st !== "present", unaired: st === "unaired" };
            }),
            iptvSeries?.seasons,
            seasonList.flatMap((s) => (s.IndexNumber != null ? [s.IndexNumber] : [])),
          )
        : [],
    [seriesEps, iptvDone, iptvSeries, seasonList],
  );
  // The primary button's choice, made ONCE per page (the first moment everything answered or SPLIT_WAIT_MS passed)
  const { primary, decided } = useFrozenPrimary<Primary>(id, splitReady, () => seriesPrimary(split, claim?.v) ?? libraryOnlyPrimary(seriesEps ?? []));
  const isNextRow = (r: EpRow) =>
    !!primary?.next && (primary.ep.lib ? r.status === "present" && r.item?.Id === primary.ep.lib.id : !!primary.ep.iptv && r.iptv?.id === primary.ep.iptv.id);
  // Open on the next episode's season (unless ?season= asked or a chip was picked)
  const nextSeasonKey = primary?.next ? seasonList.find((s) => s.IndexNumber === primary.ep.season)?.Id ?? (primary.ep.lib ? null : iptvSeasonKey(primary.ep.season)) : null;
  useEffect(() => {
    // Not while he is in the episode list (the list would swap under his focus)
    if (nextSeasonKey && !seasonPicked.current && !document.activeElement?.closest(".details-below")) setSeason(nextSeasonKey);
  }, [nextSeasonKey]);
  const admin = !!getSession()?.isAdmin;
  const tmdb = item?.ProviderIds?.Tmdb ? Number(item.ProviderIds.Tmdb) : 0;
  // The list of episodes can be 10 minutes old: the saved place is asked for at the press
  const playIptv = (episodeId: string) => iptvSeries && playIptvEpisode(iptvSeries.id, episodeId, iptvSeries.title);
  const playSlot = (e: SplitEp, icon?: Element | null) => {
    if (e.lib) icon ? playFrom(icon, `/play/${e.lib.id}`) : go(`/play/${e.lib.id}`);
    else if (e.iptv && iptvSeries) playIptvEpisode(iptvSeries.id, e.iptv.id, `${iptvSeries.title} · S${e.season} E${e.episode}`);
  };
  const ph = (r: NonNullable<typeof rows>[number]) => (
    <EpisodePlaceholder key={r.key} row={r} now={new Date()} onIptv={playIptv} onRequest={admin && iptvDone && tmdb > 0 ? () => setGetIt(true) : undefined} />
  );

  useEffect(() => {
    const on = () => setOnline(true);
    const off = () => setOnline(false);
    window.addEventListener("online", on);
    window.addEventListener("offline", off);
    return () => {
      window.removeEventListener("online", on);
      window.removeEventListener("offline", off);
    };
  }, []);
  const downloaded = useDownloaded(item?.Id);
  const ways = useMemo<Way[]>(() => {
    if (!item) return [];
    const iptv: IptvCopy[] =
      item.Type === "Series" && iptvSeries
        ? [{ id: iptvSeries.id, providerName: iptvSeries.providerName, quality: iptvSeries.quality, tech: iptvSeries.tech }]
        : item.Type === "Movie"
          ? movieIptv?.copies ?? []
          : [];
    const missing = item.Type === "Series" && !!rows?.some((r) => r.status === "missing" && !r.iptv);
    return availabilityOf(item, {
      online,
      downloaded,
      iptv,
      allowedProviderIds: item.Type === "Movie" ? movieIptv?.providerIds : undefined,
      iptvChecked: item.Type === "Series" ? iptvDone : item.Type === "Movie" ? movieDone : false,
      requestable: admin && iptvDone && tmdb > 0 && missing,
    });
  }, [item, online, downloaded, iptvSeries, movieIptv, rows, admin, iptvDone, movieDone, tmdb]);

  // Companion mix of library + IPTV titles; Seasons/Episodes ask for their series. Falls back to Jellyfin's list.
  const loadSimilar = useMemo(() => (item && item.Type !== "Episode" ? () => similar(item.Id) : null), [item]);
  const similarQuery = useMemo(() => {
    if (!item) return null;
    const isSeries = item.Type === "Series" || item.Type === "Season" || item.Type === "Episode";
    if (!isSeries && item.Type !== "Movie") return null;
    const own = item.Type === "Series" || item.Type === "Movie";
    const jfId = own ? item.Id : item.SeriesId;
    if (!jfId) return null;
    return { kind: isSeries ? ("series" as const) : ("movie" as const), tmdb: own && tmdb > 0 ? tmdb : null, jfId };
  }, [item, tmdb]);

  // Muted trailer in the backdrop after a rest, as on the TV; off while the full trailer modal is open
  const preview = useTrailerPreview(item && !showTrailer ? jfTarget(item) : null, { trigger: "passive" });
  // Taste signals: dwell on this page, a trailer opened on purpose (5 s+), My List
  const sigTarget = item ? libraryTarget(item) : null;
  useDetailDwell(sigTarget);
  const onTrailerTime = useTrailerWatch(showTrailer, sigTarget);

  if (error)
    return (
      <div className="details">
        {error.kind === "missing" ? (
          <LoadError title="Not found" message="This title isn't on the server any more." onBack={() => back()} />
        ) : (
          <LoadError title="Couldn't load this title" message={failureMessage(error.status)} retryAt={error.retryAt} onRetry={() => setAttempt((n) => n + 1)} onBack={() => back()} />
        )}
      </div>
    );
  if (!item) return <DetailsLoading />;

  const ud = item.UserData;
  const resumeTicks = ud?.Played ? 0 : ud?.PlaybackPositionTicks ?? 0;
  const director = item.People?.filter((p) => p.Type === "Director").map((p) => p.Name).join(", ");
  const dim = [director ? `Directed by ${director}` : null, item.ProductionLocations?.[0]].filter(Boolean).join("  ·  ");
  const cast = (item.People ?? []).filter((p) => p.Type === "Actor").slice(0, 18);
  // Premium formats from the companion (contract "Tech badges"); then the file's own facts minus what they cover
  const tech = techOf(item.Id);
  const techBadges = detailBadges(tech);
  const badges = [...techBadges, ...fileBadges(item).filter((b) => !(hasVideoTech(tech) && (b === "4K" || b === "HDR" || b === "Dolby Vision")))];
  const epIdx = siblings.findIndex((e) => e.Id === item.Id);
  const prev = epIdx > 0 ? siblings[epIdx - 1] : null;
  const next = epIdx >= 0 && epIdx < siblings.length - 1 ? siblings[epIdx + 1] : null;

  // One layout for films and shows, on a phone (components/FilmPanel) and on a wide screen (components/ShowPanel): one Play
  // button, buttons with their words, one plain line about the source. The copies and the technical words are in the More sheet.
  // An episode's page ([own] false) keeps the plain layout: its copies stay on the page, quiet, since its Play is the hero's.
  const film = item.Type === "Movie";
  const show = item.Type === "Series";
  const own = film || show;
  const choices = own ? sourceChoices(ways) : [];
  const from = choices.find((c) => c.key === fromPick) ?? choices[0] ?? null;
  const otherFilm = film ? choices.find((c) => c.key !== from?.key) : undefined;
  const viaTv = film && from?.key === "iptv";
  // The series page's words about the episode the button plays, and about how far this person is
  const nextLib = show && primary?.ep.lib ? seriesEps?.find((e) => e.Id === primary.ep.lib!.id) : undefined;
  const nextTv = show && !primary?.ep.lib ? primary?.ep.iptv : undefined;
  const nextName = !primary ? null : episodeName(nextLib?.Name ?? nextTv?.title, primary.ep.episode, item.Name);
  const nextLeftS = nextLib ? ((nextLib.RunTimeTicks ?? 0) - (nextLib.UserData?.Played ? 0 : nextLib.UserData?.PlaybackPositionTicks ?? 0)) / TICKS_PER_SECOND : 0; // an internet TV episode: its saved place is asked for at the press, so no end is promised
  const nextKey: SourceKey = nextTv ? "iptv" : "library";
  // The file's own picture: the season on screen has it. A show's own tags say nothing about one episode
  const nextFile = nextLib && rows?.find((r) => r.item?.Id === nextLib.Id)?.item;
  // Kept once known: another season on screen does not have this file
  if (nextFile?.MediaSources?.length) nextPictureRef.current = { id: nextFile.Id, words: filePicture({ ...nextFile, Id: "" }) };
  const nextPicture = nextTv ? pictureWords(choices.find((c) => c.key === "iptv")?.way.quality ?? []) : nextLib && nextPictureRef.current?.id === nextLib.Id ? nextPictureRef.current.words : null;
  const otherWay = choices.find((c) => c.key === "iptv" && nextKey !== "iptv");
  const ticksOf = new Map((show ? seriesEps ?? [] : []).map((e) => [e.Id, e.RunTimeTicks ?? 0]));
  const mine = !show || !splitReady ? null : ownProgress(split.map((e) => ({ played: e.played, seconds: (e.lib ? (ticksOf.get(e.lib.id) ?? 0) / TICKS_PER_SECOND : e.iptv?.runtime) || null, position: e.lib ? (e.lib.positionTicks ?? 0) / TICKS_PER_SECOND : iptvResumeAt(e.iptv) })));
  const files = (seriesEps ?? []).filter((e) => e.LocationType !== "Virtual").length;
  const imdb = ext?.scores.find((s) => s.source === "imdb")?.value ?? null;
  // Critics' stars are ink: gold is his own rating, clocks and saved places
  const star = imdb != null && (
    <span className="show-star" role="img" aria-label={`IMDb ${imdb.toFixed(1)}`}>
      <i aria-hidden>★</i> {imdb.toFixed(1)}
    </span>
  );
  const people = cast.map((p) => ({ key: p.Id + (p.Role ?? ""), name: p.Name, role: p.Role, img: personImage(p) }));
  const onWay = (w: Way) => {
    if (w.kind === "request") setGetIt(true);
    else if (w.kind === "iptv" && w.iptvId) {
      if (item.Type === "Series") go(vodPath(w.iptvId));
      else playIptvFilm(w.iptvId, item.Name);
    } else if (item.Type === "Series") primary && playSlot(primary.ep);
    else go(`/play/${item.Id}`);
  };

  const flash = (msg: string) => {
    setNotice(msg);
    setTimeout(() => setNotice(null), 3000);
  };
  const toggleWatched = async () => {
    try {
      await setPlayed(item.Id, !ud?.Played);
      setItem({ ...item, UserData: { ...ud, Played: !ud?.Played, PlaybackPositionTicks: 0, PlayedPercentage: 0 } });
      // A whole show: every episode follows, as on the server
      if (item.Type === "Series") setSeriesEps((l) => l && l.map((e) => ({ ...e, UserData: { ...e.UserData, Played: !ud?.Played, PlaybackPositionTicks: 0 } })));
    } catch {
      flash("Couldn't update watched. Try again.");
    }
  };
  const toggleFav = async () => {
    try {
      await setFavorite(item.Id, !ud?.IsFavorite);
      const tg = libraryTarget(item);
      if (tg && !ud?.IsFavorite) emitSignal({ ...tg, type: "mylist", at: Date.now() });
      setItem({ ...item, UserData: { ...ud, IsFavorite: !ud?.IsFavorite } });
    } catch {
      flash(LIST_WORDS.failed);
    }
  };
  const searchSeasonSubtitles = async (ids: string[]) => {
    if (subtitleLock.current || !ids.length) return;
    subtitleLock.current = true;
    setSubtitleActive(true);
    try {
      await runSeasonSubtitles(ids, defaultSearchLanguage(prefs?.playback.subtitleLangs), companionCall, setSubtitleProgress);
    } finally {
      subtitleLock.current = false;
      setSubtitleActive(false);
    }
  };

  // Present episodes are library tiles (open the episode); everything else is a placeholder slot
  const epEntries: EpisodeEntry[] | null = rows
    ? rows.map((r): EpisodeEntry => {
        const e = r.item;
        if (r.status !== "present" || !e) return { key: r.key, next: isNextRow(r), slot: ph(r) };
        return {
          key: phone ? e.Id : r.key,
          next: isNextRow(r),
          card: (small) => (small ? <Card item={e} width={150} caption={`${e.IndexNumber ?? ""}`} /> : <Card key={r.key} item={e} caption={`${e.IndexNumber ?? ""} · ${e.Name}`} />),
          name: `${e.IndexNumber}. ${e.Name}`,
          meta: [episodeLength(e), e.UserData?.Played ? "Watched" : null].filter(Boolean).join("  ·  "),
          overview: e.Overview,
          cell: {
            title: [e.IndexNumber != null ? `E${e.IndexNumber}` : null, episodeName(e.Name, e.IndexNumber ?? 0, item.Name)].filter(Boolean).join(" · ") || e.Name,
            length: episodeLength(e),
            state: e.UserData?.Played ? "seen" : e.UserData?.PlaybackPositionTicks ? "part" : "unseen",
            left: !e.UserData?.Played && e.UserData?.PlaybackPositionTicks && e.RunTimeTicks ? `${mins((e.RunTimeTicks - e.UserData.PlaybackPositionTicks) / TICKS_PER_SECOND)} left` : null,
          },
          onOpen: () => go(`/item/${e.Id}`),
        };
      })
    : null;

  return (
    <div className={own ? (phone ? "details film-page" : "details show-page") : "details"}>
      <DetailsHero url={pick.url} focal={pick.focal} preview={preview} aside={!phone && !own && <DetailsQuote item={item} phone={false} />}>
          {own && phone ? (
            <div className="film-title">
              <TitleLogo item={item} big />
              {imdb != null && (
                <span className="film-star" role="img" aria-label={`IMDb ${imdb.toFixed(1)}`}>
                  <i aria-hidden>★</i>
                  {imdb.toFixed(1)}
                </span>
              )}
            </div>
          ) : (
            <TitleLogo item={item} big />
          )}
          {item.Type === "Episode" && (
            <div className="line strong">
              S{item.ParentIndexNumber} E{item.IndexNumber} · {item.Name}
            </div>
          )}
          {film ? (
            <div className="line info">
              {item.ProductionYear && <span>{item.ProductionYear}</span>}
              {item.RunTimeTicks ? <span>{runtimeText(item.RunTimeTicks)}</span> : null}
              {/* The internet TV copy has a saved place of its own, asked for at the press: no end time is promised for it */}
              {item.RunTimeTicks && !viaTv ? <EndsAt leftMs={(item.RunTimeTicks - resumeTicks) / (TICKS_PER_SECOND / 1000)} /> : null}
              {item.OfficialRating && <span>{item.OfficialRating}</span>}
              {!!item.Genres?.length && <span>{item.Genres.slice(0, 2).join(", ")}</span>}
              {!phone && star}
            </div>
          ) : show ? (
            <div className="line info">
              {item.ProductionYear && <span>{item.ProductionYear}</span>}
              {item.OfficialRating && <span>{item.OfficialRating}</span>}
              {!!item.Genres?.length && <span>{item.Genres.slice(0, 2).join(", ")}</span>}
              {seasonList.length > 0 && <span>{seasonList.length} season{seasonList.length > 1 ? "s" : ""}</span>}
              {files > 0 && <span>{files} episode{files > 1 ? "s" : ""}</span>}
              {!phone && star}
            </div>
          ) : (
          <div className="line info">
            <span>{infoLine(item)}</span>
            {badges.map((b) => (
              <span key={b} className="badge">
                {b}
              </span>
            ))}
          </div>
          )}
          {dim && !(film && phone) && <div className="line dim">{dim}</div>}
          {pairId && pairItem && item.Type === "Movie" && (
            <div className="line pair-line">
              Double feature with{" "}
              <button className="link" data-nav onClick={() => go(`/item/${pairItem.Id}?pair=${item.Id}`, true)}>
                {pairItem.Name}
              </button>
            </div>
          )}
          <HeroOverview text={item.Overview} open={overviewOpen} onToggle={() => setOverviewOpen((o) => !o)} />
          {!own && <ScoreLine extras={ext} />}
          {show && <ShowWatchers seriesId={splitReady ? item.Id : null} mine={mine} files={files} seasons={seasonList.length} />}
          {/* System 2030 4-Control ActionCluster: Primary Play + My List + Trailer + More CinemaSheet */}
          <div className="buttons action-cluster">
            {item.Type === "Series" ? (
              (primary || !decided) && (
                <button
                  className="btn primary"
                  data-nav
                  data-autofocus
                  aria-disabled={primary ? undefined : true}
                  aria-busy={primary ? undefined : true}
                  onClick={(e) => primary && playSlot(primary.ep, e.currentTarget.querySelector(".jt-icon"))}
                >
                  <JtIcon name="play" size={18} />
                  {primary ? `${primary.resume && primary.ep.inProgress ? "Resume" : "Play"} S${primary.ep.season} E${primary.ep.episode}` : "Play"}
                  {show && nextName && <span className="show-play-name">· {nextName}</span>}
                </button>
              )
            ) : (
              <button className="btn primary" data-nav data-autofocus onClick={(e) => (viaTv && from ? onWay(from.way) : playFrom(e.currentTarget.querySelector(".jt-icon"), `/play/${item.Id}`))}>
                <JtIcon name="play" size={18} />
                {resumeTicks > 0 && !viaTv ? `Resume ${fmtClock(resumeTicks)}` : "Play"}
              </button>
            )}
            <button
              className={`btn icon-btn${ud?.IsFavorite ? " is-active" : ""}`}
              data-nav
              onClick={(e) => {
                pressIcon(e);
                void toggleFav();
              }}
              aria-label={ud?.IsFavorite ? LIST_WORDS.isIn : LIST_WORDS.addTo}
              title={ud?.IsFavorite ? LIST_WORDS.isIn : LIST_WORDS.addTo}
            >
              <JtDipIcon name={ud?.IsFavorite ? "check" : "add"} on={!!ud?.IsFavorite} />
              {own && <span aria-hidden>{LIST_WORDS.name}</span>}
            </button>
            {trailerId && (
              <button className="btn icon-btn" data-nav onClick={() => setShowTrailer(true)} aria-label="Play trailer" title="Trailer">
                <JtIcon name="trailer" />
                {own && <span aria-hidden>Trailer</span>}
              </button>
            )}
            <button
              className="btn icon-btn"
              data-nav
              aria-haspopup="dialog"
              aria-expanded={actionsOpen}
              onClick={(e) => {
                pressIcon(e);
                setActionsOpen(true);
              }}
              aria-label="More actions"
              title="More actions"
            >
              <JtIcon name="more" />
              {own && <span aria-hidden>More</span>}
            </button>
            {show && nextLeftS > 0 && (
              <span className="show-ends">
                {mins(nextLeftS)} · <EndsAt leftMs={nextLeftS * 1000} />
              </span>
            )}
          </div>
          {film && !phone && from && (
            <ShowSource
              from={from.label}
              words={from.key === "library" ? (downloaded ? [] : [filePicture(item), soundWords(item.MediaSources?.[0])]) : [pictureWords(from.way.quality)]}
              other={otherFilm ? `Switch to ${otherFilm.label}` : from.copies > 1 ? `${from.copies} copies: choose one` : null}
              onOther={() => (otherFilm ? setFromPick(otherFilm.key) : setActionsOpen(true))}
            />
          )}
          {show && !phone && primary && (
            <ShowSource
              from={SOURCE_LABEL[nextKey]}
              words={[nextPicture]}
              other={otherWay ? "Open on Internet TV" : null}
              onOther={() => otherWay && onWay(otherWay.way)}
            />
          )}
          {phone && !own && <DetailsQuote item={item} phone />}
      </DetailsHero>

      <CinemaSheet
        open={actionsOpen}
        title={item.Name}
        subtitle={own ? [infoLine(item), item.ProductionLocations?.[0]].filter(Boolean).join("  ·  ") : infoLine(item)}
        onClose={() => setActionsOpen(false)}
      >
        <CinemaSheetGroup label="Viewer actions">
          {pairId && item.Type === "Movie" && (
            <button className="cs-item" data-nav type="button" onClick={() => { setActionsOpen(false); go(`/play/${item.Id}?then=${pairId}`); }}>
              <span>Play double feature</span>
              <span className="cs-hint">Back to back</span>
            </button>
          )}
          {item.Type !== "Series" && resumeTicks > 0 && (
            <button className="cs-item" data-nav type="button" onClick={() => { setActionsOpen(false); go(`/play/${item.Id}?start=0`); }}>
              <span>{viaTv ? "Play from beginning (Own library)" : "Play from beginning"}</span>
              <span className="cs-hint">0:00</span>
            </button>
          )}
          <button className="cs-item" data-nav type="button" onClick={() => { void toggleWatched(); setActionsOpen(false); }}>
            <span>{ud?.Played ? "Watched ✓" : "Mark as watched"}</span>
            <span className="cs-hint">Progress</span>
          </button>
          {item.Type === "Episode" && (
            <div className="cs-inline">
              <button className="btn small" data-nav disabled={!prev} onClick={() => { setActionsOpen(false); if (prev) go(`/item/${prev.Id}`, true); }}>‹ Prev</button>
              <button className="btn small" data-nav disabled={!next} onClick={() => { setActionsOpen(false); if (next) go(`/item/${next.Id}`, true); }}>Next ›</button>
              <button className="btn small" data-nav onClick={() => { setActionsOpen(false); go(item.SeasonId ? `/item/${item.SeriesId}?season=${item.SeasonId}` : `/item/${item.SeriesId}`); }}>Series</button>
            </div>
          )}
          <div className="cs-widget-row">
            <RecommendButton item={item} />
            {item.Type !== "Series" && <DownloadButton item={item} onError={flash} />}
          </div>
          {item.Type !== "Episode" && (
            <div className="cs-widget-row">
              <TasteButtons item={item} />
            </div>
          )}
        </CinemaSheetGroup>

        {own && ways.length > 0 && (
          <CinemaSheetGroup label="Copies and formats">
            {badges.length > 0 && (
              <div className="film-badges">
                {badges.map((b) => (
                  <span key={b} className="badge">
                    {b}
                  </span>
                ))}
              </div>
            )}
            <WaysToWatch quiet ways={ways} onAct={(w) => { setActionsOpen(false); onWay(w); }} />
          </CinemaSheetGroup>
        )}

        {(canSubs || canSeasons || getSession()?.isAdmin) && (
          <CinemaSheetGroup label="Library admin">
            {canSubs && (item.Type === "Movie" || item.Type === "Episode") && (
              <button className="cs-item" data-nav type="button" onClick={() => { setActionsOpen(false); setFindSubs(true); }}>
                <span>Find subtitles</span>
                <span className="cs-hint">OpenSubtitles</span>
              </button>
            )}
            {item.Type === "Series" && canSeasons && season && iptvOnlyNo == null && (
              <button className="cs-item" data-nav type="button" disabled={subtitleActive} onClick={() => { setActionsOpen(false); void searchSeasonSubtitles([season]); }}>
                <span>Search subtitles for this season</span>
                <span className="cs-hint">Batch</span>
              </button>
            )}
            {item.Type === "Series" && canSeasons && (
              <button className="cs-item" data-nav type="button" disabled={subtitleActive} onClick={() => { setActionsOpen(false); void searchSeasonSubtitles(seasonList.map((s) => s.Id)); }}>
                <span>Search subtitles for all seasons</span>
                <span className="cs-hint">{seasonList.length} seasons</span>
              </button>
            )}
            {getSession()?.isAdmin && ["Movie", "Series", "Season", "Episode"].includes(item.Type) && (
              <button className="cs-item" data-nav type="button" onClick={() => { setActionsOpen(false); go(`/manage?item=${item.Id}`); }}>
                <span>Manage metadata</span>
                <span className="cs-hint">Jellyfin</span>
              </button>
            )}
            {item.Type === "Series" && season && iptvOnlyNo == null && (
              <div className="cs-widget-row">
                <DeleteFromServer
                  id={season}
                  className="cs-item danger" data-nav
                  label="Delete this season from server"
                  afterDelete={() => {
                    setActionsOpen(false);
                    const left = seasonList.filter((x) => x.Id !== season);
                    setSeasonList(left);
                    setSeason(left[0]?.Id ?? null);
                  }}
                />
              </div>
            )}
            {["Movie", "Series", "Episode"].includes(item.Type) && (
              <div className="cs-widget-row">
                <DeleteFromServer
                  id={item.Id}
                  className="cs-item danger" data-nav
                  afterDelete={() => {
                    setActionsOpen(false);
                    if (item.Type === "Episode") go(`/item/${item.SeriesId}`, true);
                  }}
                />
              </div>
            )}
          </CinemaSheetGroup>
        )}
      </CinemaSheet>

      {findSubs && canSubs && (
        <SubtitleSearchDialog
          itemId={item.Id}
          title={item.Type === "Episode" ? `${item.SeriesName ?? ""} · S${item.ParentIndexNumber} E${item.IndexNumber} · ${item.Name}` : item.Name}
          subtitleLangs={prefs?.playback.subtitleLangs}
          where="page"
          onClose={() => setFindSubs(false)}
          onAdded={(fresh) => setItem((cur) => (cur && cur.Id === fresh.Id ? { ...cur, MediaSources: fresh.MediaSources } : cur))}
        />
      )}

      <div className="details-below">
        {show && phone && primary && (
          <ShowSource
            from={SOURCE_LABEL[nextKey]}
            words={[nextPicture]}
            other={otherWay ? "Open on Internet TV" : null}
            onOther={() => otherWay && onWay(otherWay.way)}
          />
        )}
        {film && phone && (
          <FilmPanel>
            {from && <SourceStrip choices={choices} picked={from} onPick={setFromPick} picture={downloaded ? null : filePicture(item)} sound={downloaded ? null : soundWords(item.MediaSources?.[0])} online={online} onCopies={() => setActionsOpen(true)} />}
            <SeenRow itemId={item.Id} tmdb={tmdb > 0 ? tmdb : null} mine={item.UserData} runtimeTicks={item.RunTimeTicks} />
            <Starring people={people} director={director} />
          </FilmPanel>
        )}
        {film && !phone && (
          <div className="show-cast film-wide">
            <SeenRow itemId={item.Id} tmdb={tmdb > 0 ? tmdb : null} mine={item.UserData} runtimeTicks={item.RunTimeTicks} />
            <Starring people={people} />
          </div>
        )}
        {film && (
          <div className="film-after">
            <ScoreLine extras={ext} />
            <DetailsQuote item={item} phone />
          </div>
        )}
        {item.Type === "Episode" && ways.length > 0 && <WaysToWatch ways={ways} onAct={onWay} />}
        {item.Type === "Series" && seasonEntries.length > 0 && (
          <section className={phone ? "row" : "row show-season"}>
            <SeasonChips
              seasons={seasonEntries}
              current={season}
              onPick={(key) => {
                seasonPicked.current = true;
                setSeason(key);
                rememberSeason(key);
              }}
            >
              <SeasonDownloadButton episodes={eps ?? []} onError={flash} />
            </SeasonChips>
            {canSeasons && subtitleProgress && <p role="status" aria-live="polite" className="line dim">{resultText(subtitleProgress)}</p>}
            {!phone ? (
              <>
                <div className="show-season-head">
                  <h2>{seasonEntries.find((s) => s.key === season)?.name ?? "Episodes"}</h2>
                  {rows && rows.length > 0 && <span>{seasonFacts(rows.map((r) => (r.status === "present" && r.item?.RunTimeTicks ? r.item.RunTimeTicks / TICKS_PER_SECOND : null)))}</span>}
                </div>
                <EpisodeGrid entries={epEntries} season={season} />
              </>
            ) : (
              <EpisodeList phone={phone} entries={epEntries} />
            )}
          </section>
        )}
        {item.Type === "Episode" && siblings.length > 0 && (
          <Row
            key={`eps-${item.SeasonId}`}
            title={item.SeasonName ?? "Episodes"}
            items={siblings.filter((e) => e.SeasonId === item.SeasonId)}
            onOpen={(e) => go(`/item/${e.Id}`, true)}
          />
        )}
        <ReviewsRow item={item} />
        {show && people.length > 0 && (
          <div className={phone ? "film-panel" : "show-cast"}>
            <Starring people={people} title="Cast" />
          </div>
        )}
        {show && (
          <div className="film-after">
            <ScoreLine extras={ext} />
            <DetailsQuote item={item} phone />
          </div>
        )}
        {!own && <PeopleRow people={people} />}
        {similarQuery ? (
          <SimilarRow key={`sim-${item.Id}`} query={similarQuery} fallback={loadSimilar ?? (item.SeriesId ? () => similar(item.SeriesId!) : undefined)} />
        ) : (
          loadSimilar && <Row key={`sim-${item.Id}`} rowId="similar" title="More like this" load={loadSimilar} />
        )}
      </div>

      {getIt && tmdb > 0 && <GetItSheet pick={{ title: item.Name, year: item.ProductionYear, tmdbId: tmdb, mediaType: "tv" }} onClose={() => setGetIt(false)} />}
      {notice && <div className="toast">{notice}</div>}
      {showTrailer && trailerId && (
        <TrailerModal
          src={trailerStreamUrl(trailerId)}
          onClose={() => setShowTrailer(false)}
          onTimeUpdate={onTrailerTime}
          onError={() => {
            setShowTrailer(false);
            flash("The trailer won't play in this browser.");
          }}
        />
      )}
    </div>
  );
}
