// Details for an IPTV film or series (#/iptv/item?id=<pid>:m|s:<sid>[&season=N]): the library details page's scaffold
// (components/DetailsScaffold) fed from the VOD detail (parity #7, "the same irrespective of source"). Same hero, button
// order and sections; the source shows only in Ways to watch. Slots IPTV has no data for (age rating, IMDb/RT/Letterboxd,
// reviews, chapters, extras) are left out. Plays go through the IPTV player, skipping a copy that failed lately.
import { vodIdKind } from "../../lib/vodId";
import { useEffect, useState } from "react";
import { errorText, streamUrl, vodFavourite, vodItem } from "../../api/iptv";
import { dropPersonalCaches } from "../../api/companion";
import { iptvPlayable } from "../../lib/trailerPreview";
import { useTrailerPreview } from "../../lib/useTrailerPreview";
import { withTrailerStart } from "../../lib/trailerStart";
import { emitSignal, useDetailDwell, useTrailerWatch } from "../../api/signals";
import { safeArt } from "../../components/IptvTile";
import { tmdbSized } from "../../components/FranchiseRow";
import { useIsPhone } from "../../lib/device";
import { targetPath, type PlayTarget } from "../../lib/iptvPlay";
import { vodTech, type VodDetail, type VodEpisode } from "../../lib/iptvVod";
import { back, go } from "../../lib/router";
import { loadTitle, NO_EPISODES } from "../../lib/titleLoad";
import { LoadError } from "../../components/LoadError";
import { focusFirst } from "../../lib/spatial";
import { detailBadges } from "../../lib/techBadges";
import { SimilarRow } from "../../components/SimilarRow";
import { CARD_W } from "../../components/Card";
import { WaysToWatch } from "../../components/WaysToWatch";
import { EndsAt, FilmPanel, SourceStrip, Starring } from "../../components/FilmPanel";
import { pictureWords, SOURCE_LABEL, sourceChoices } from "../../lib/plainSource";
import { EpisodeGrid, ShowSource, ShowWatchers } from "../../components/ShowPanel";
import { mins, ownProgress, seasonFacts } from "../../lib/showProgress";
import { iptvEpisodeLength } from "../../lib/epLength";
import { availabilityOf, type IptvCopy, type Way } from "../../lib/availability";
import { vodPath } from "../../lib/iptvVod";
import { flashNote, IptvTasteButtons } from "../../components/TasteButtons";
import { RecommendSubjectButton } from "../../components/RecommendSheet";
import { seedTaste, setIptvPlayed, type IptvTasteSubject } from "../../api/iptvTaste";
import { failedLately, failOf, pickPlayable, skippedNote } from "../../lib/streamFail";
import { alternateEpisode } from "../../lib/streamCopies";
import { savedPlace } from "../../lib/filmPlace";
import { stillHere } from "../filmPlay";
import { pickKey, recallPick, rememberedTarget, rememberPick } from "../../lib/copyPick";
import { askedSeason, DetailsHero, DetailsLoading, EpisodeList, HeroLogo, HeroOverview, PeopleRow, rememberSeason, SeasonChips, TrailerModal, useFrozenPrimary, type EpisodeEntry, type Person } from "../../components/DetailsScaffold";
import { EpisodeStill } from "../../components/EpisodeStill";
import { episodeMeta, episodePct, epPlayed, iptvOpenSeason, iptvSeriesPrimary, primaryLabel, resumeAt, seasonName, vodMins, type IptvPrimary } from "../../lib/iptvSeries";
import { iptvResumeAt } from "../../lib/splitNext";
import { episodeLine, episodeName } from "../../lib/episodeName";
import { CinemaSheet, CinemaSheetGroup } from "../../components/CinemaSheet";
import "./iptv.css";

function playPath(t: PlayTarget, title: string, resume = 0) {
  return `${targetPath(t)}&t=${encodeURIComponent(title)}${resume ? `&resume=${resume}` : ""}`;
}

const markEp = (e: VodEpisode, played: boolean): VodEpisode => ({ ...e, played, progress: played ? { position: 0, duration: e.progress?.duration ?? 1, played: true } : null });

const GONE = "This title is no longer on your IPTV provider.";
const EPISODE_LINK = "That link is to a single episode, which has no page of its own. Open its show instead.";

export function IptvDetails({ id }: { id: string }) {
  const [d, setD] = useState<VodDetail | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [retryAt, setRetryAt] = useState<number | null>(null);
  const [retrying, setRetrying] = useState(false); // the page's own repeat is out
  const [attempt, setAttempt] = useState(0);
  const [season, setSeason] = useState<number | null>(null);
  const phone = useIsPhone();
  // My list: null = the server does not offer it (no button)
  const [fav, setFav] = useState<boolean | null>(null);
  const [favBusy, setFavBusy] = useState(false);
  const [overviewOpen, setOverviewOpen] = useState(false);
  const [watchedBusy, setWatchedBusy] = useState(false);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [trailerUrl, setTrailerUrl] = useState<string | null>(null);
  // Taste signals: dwell, a trailer opened on purpose (5 s+), My list
  const sigTarget = d ? { kind: d.kind, iptvId: d.id, ...(d.tmdbId ? { tmdbId: d.tmdbId } : {}) } : null;
  useDetailDwell(sigTarget);
  const onTrailerTime = useTrailerWatch(!!trailerUrl, sigTarget);

  useEffect(() => {
    setD(null);
    setErr(null);
    setRetryAt(null);
    setRetrying(false);
    setTrailerUrl(null);
    setOverviewOpen(false);
    setActionsOpen(false);
    // Only a 404 means the title is gone; errors and 5xx are tried again with backoff, then shown with Try again (lib/titleLoad)
    // An episode id (an old link, history) has no detail route: say so, never "no longer on your provider", and ask nothing
    if (vodIdKind(id) === "episode") {
      setErr(EPISODE_LINK);
      return;
    }
    const ask = async () => {
      const a = await vodItem(id);
      if (a.status !== 200) errorText(a); // (keeps the raw error in the debug log; the page never shows it)
      return a;
    };
    return loadTitle(ask, {
      film: vodIdKind(id) !== "series",
      answer: (a) => {
        if (a.status === 404 || !a.data) return setErr(GONE);
        // The copy this person picked for the title last time opens first (replace: Back does not bounce between the two pages)
        const to = rememberedTarget(recallPick(pickKey(a.data)), a.data.id, a.data.copies, Date.now() / 1000);
        if (to) return go(vodPath(to), true);
        setErr(null);
        setD(a.data);
        setFav(a.data.favourite ?? null);
        seedTaste({ id: a.data.id, kind: a.data.kind, tmdbId: a.data.tmdbId }, a.data.thumb, a.data.notInterested);
      },
      failed: (message, at) => {
        setErr(message);
        setRetryAt(at);
        setRetrying(false);
      },
      again: () => {
        setRetryAt(null);
        setRetrying(true);
      },
    });
  }, [id, attempt]);

  // Focus starts on the primary button once the page is drawn (after the commit, so the button exists)
  const loadedId = d?.id;
  useEffect(() => {
    if (loadedId) focusFirst(document.querySelector(".details") ?? document);
  }, [loadedId]);
  // The error screen (and a Try again that failed again): focus on its button, never on nothing
  useEffect(() => {
    if (err) focusFirst(document.querySelector(".details") ?? document);
  }, [err]);

  // The series button: decided once per visit, from the first answer (IPTV has no server claim to wait for). Watched
  // toggles and later answers never relabel it, move the Next pill or switch the season under him.
  const { primary } = useFrozenPrimary<IptvPrimary>(id, !!d && d.kind === "series", () => iptvSeriesPrimary(d?.seasons));
  // Open on ?season= (a chip picked before Back), else the next episode's season
  useEffect(() => {
    if (d?.kind === "series" && season === null) setSeason(iptvOpenSeason(d.seasons, askedSeason(), primary));
  }, [d, season, primary]);

  // The companion's cached trailer plays muted in the backdrop after a rest; off while the Trailer modal is open
  const clip = d && !trailerUrl ? iptvPlayable(d.trailer, streamUrl) : null;
  const playable = clip && withTrailerStart(clip, d?.trailerStartMs, d?.trailerEndMs);
  const preview = useTrailerPreview(playable ? { kind: "direct", key: `iptv:${d?.id}`, url: playable } : null, { trigger: "passive" });

  if (err)
    return (
      <div className="details">
        {err === EPISODE_LINK ? (
          <LoadError title="Not a title page" message={EPISODE_LINK} onBack={() => back()} />
        ) : err === GONE ? (
          <LoadError title="Not found" message={GONE} onBack={() => back()} />
        ) : (
          <LoadError title="Couldn't load this title" message={err} retryAt={retryAt} onRetry={() => setAttempt((n) => n + 1)} onBack={() => back()}>
            {retrying && <p className="load-error-retry">Trying again now...</p>}
          </LoadError>
        )}
      </div>
    );
  if (!d) return <DetailsLoading />;

  const series = d.kind === "series";
  const eps = d.seasons?.find((s) => s.season === season)?.episodes ?? [];
  const taste: IptvTasteSubject = { id: d.id, kind: d.kind, tmdbId: d.tmdbId };
  // Specials (season 0) don't count towards a show being watched (the server ignores them too)
  const regular = (d.seasons ?? []).filter((s) => s.season > 0);
  const allEps = regular.flatMap((s) => s.episodes);
  // Film: its own flag. Series: every known episode (and at least one)
  const watched = series ? allEps.length > 0 && allEps.every(epPlayed) : !!(d.played || d.progress?.played);
  const toggleWatched = async () => {
    setWatchedBusy(true);
    const e = await setIptvPlayed(d.id, !watched);
    setWatchedBusy(false);
    if (e) return flashNote(e);
    const now = !watched;
    setD((cur) =>
      cur && cur.id === d.id
        ? {
            ...cur,
            played: now,
            progress: now ? cur.progress : null,
            seasons: cur.seasons?.map((s) => (s.season > 0 ? { ...s, episodes: s.episodes.map((x) => markEp(x, now)) } : s)),
          }
        : cur,
    );
    flashNote(now ? "Marked watched" : "Marked not watched");
  };
  const toggleEp = async (e: VodEpisode) => {
    const now = !epPlayed(e);
    const err = await setIptvPlayed(e.id, now, d.id);
    if (err) return flashNote(err);
    setD((cur) => (cur && cur.id === d.id ? { ...cur, seasons: cur.seasons?.map((s) => ({ ...s, episodes: s.episodes.map((x) => (x.id === e.id ? markEp(x, now) : x)) })) } : cur));
  };
  const toggleFav = async () => {
    setFavBusy(true);
    const a = await vodFavourite(d.id, !fav);
    setFavBusy(false);
    if (a.status === 404) return setFav(null);
    if (a.status === 200 || a.status === 201 || a.status === 204) {
      const now = typeof a.data?.favourite === "boolean" ? a.data.favourite : !fav;
      setFav(now);
      if (now) emitSignal({ type: "mylist", at: Date.now(), kind: d.kind, iptvId: d.id, ...(d.tmdbId ? { tmdbId: d.tmdbId } : {}) });
      dropPersonalCaches(); // Home's My list rows change
    } else flashNote("Couldn't update Favorites. Try again.");
  };
  const trailer = trailerTarget(d.trailer);
  const formats = detailBadges(vodTech(d));
  const resume = resumeAt(d.progress);
  const facts = [d.year, series ? null : vodMins(d.runtime), d.genre].filter(Boolean).join("  ·  ");
  const seasonCount = d.seasons?.length ?? 0;
  const noEpisodes = series && !!d.seasons && seasonCount === 0; // (no list at all = a playlist provider, which never sends one)
  // Play skips a copy that failed in the last 24 h for one that did not (and says so); picking a copy by hand never does:
  // a copy opened by hand from "Ways to watch" (the remembered pick) is never skipped
  const manual = recallPick(pickKey(d)) === d.id;
  const playEp = async (s: number, e: VodEpisode, from = iptvResumeAt(e)) => {
    const title = `${d.title} · S${s} E${e.episode}`;
    const nowS = Date.now() / 1000;
    if (!manual && failedLately(failOf(e.id, e.lastFail), nowS)) {
      const here = stillHere();
      const alt = await alternateEpisode(
        { season: s, episode: e.episode },
        d.id,
        (d.copies ?? []).map((c) => ({ id: c.id, name: c.providerTitle ?? "another copy", lastFail: c.lastFail })),
        async (id) => (await vodItem(id)).data,
        (id, lf) => failedLately(failOf(id, lf), nowS),
      );
      if (!here()) return; // left meanwhile: a late answer must not pull them into the player
      if (alt) {
        flashNote(skippedNote(d.providerName ?? d.title));
        // The other copy has a saved place of its own: the further of the two, so neither is moved back
        return go(playPath({ series: alt.copy.id, episode: alt.episode.id }, title, Math.max(from, resumeAt(alt.episode.progress))));
      }
    }
    go(playPath({ series: d.id, episode: e.id }, title, from));
  };
  // The frozen choice names the episode; its resume point is read now (a ✓ since the page opened may have changed it)
  const playPrimary = () => {
    const want = primary?.ep.iptv;
    if (!primary || !want) return noEpisodes ? flashNote(NO_EPISODES) : undefined;
    const now = d?.seasons?.flatMap((x) => x.episodes ?? []).find((x) => x.id === want.id) ?? want;
    playEp(primary.ep.season, now);
  };
  const playFilm = async (from: number) => {
    const first = { id: d.id, name: d.providerName ?? d.title, lastFail: d.lastFail };
    if (manual) return go(playPath({ vod: d.id }, d.title, from));
    const p = pickPlayable(first, (d.copies ?? []).map((c) => ({ id: c.id, name: c.providerTitle ?? "another copy", lastFail: c.lastFail })), Date.now() / 1000);
    const fromStart = from === 0 && resume > 0; // From start is offered only when there is a place
    if (p.chosen.id !== d.id && !fromStart) {
      // The other copy has a saved place of its own, not on this page: the further of the two, so neither is moved back
      const here = stillHere();
      const own = await savedPlace(p.chosen.id, vodItem);
      if (!here()) return;
      if (own == null) return flashNote("Couldn't check where you stopped. Try again.");
      from = Math.max(from, own);
    }
    if (p.skipped) flashNote(skippedNote(p.skipped));
    go(playPath({ vod: p.chosen.id }, d.title, from));
  };
  // Every copy the companion returned (own + shared providers, switched-on or not), already ranked; this page's own copy is among them.
  // Older servers: this page's copy first, then their short list.
  const ranked = (d.copies ?? []).some((c) => c.lang != null);
  const copies: IptvCopy[] = ranked
    ? d.copies!.map((c) => ({ id: c.id, providerName: c.providerName ?? c.providerTitle, quality: c.quality, res: c.res, language: c.langLabel, opted: c.opted }))
    : [
        { id: d.id, providerName: d.providerName, quality: d.quality, tech: d.tech },
        ...(d.copies ?? []).filter((c) => c.id !== d.id).map((c) => ({ id: c.id, providerName: c.providerTitle, quality: c.quality })),
      ];
  const ways = availabilityOf(null, { iptv: copies, iptvChecked: true, iptvRanked: ranked });
  const film = phone && !series; // a film on a phone: the same layout as a library film (components/FilmPanel)
  const show = series && !phone; // a show on a wide screen: components/ShowPanel
  const plain = film || show;
  const chosen = show ? primary?.ep.iptv : undefined;
  const nextEp = chosen && (allEps.find((e) => e.id === chosen.id) ?? chosen); // as playPrimary: its place may have been cleared since
  const nextName = nextEp ? episodeName(nextEp.title, nextEp.episode, d.title) : null;
  const nextLeft = nextEp?.runtime ? nextEp.runtime - iptvResumeAt(nextEp) : 0;
  const mine = show ? ownProgress(allEps.map((e) => ({ played: epPlayed(e), seconds: e.runtime || null, position: iptvResumeAt(e) }))) : null;
  const tv = sourceChoices(ways)[0] ?? null;
  const own = ways.find((w) => w.iptvId === d.id); // this page's copy: the one Play opens
  const onWay = (w: Way) => {
    if (!w.iptvId) return;
    rememberPick(pickKey(d), w.iptvId);
    if (w.iptvId !== d.id) go(vodPath(w.iptvId));
    else if (series) playPrimary();
    else playFilm(resume);
  };
  const people: Person[] = d.castList?.length
    ? d.castList.map((p, i) => ({ key: `${p.name}${i}`, name: p.name, role: p.character, img: safeArt(p.profile, 192) }))
    : (d.cast ?? "")
        .split(",")
        .map((n) => n.trim())
        .filter(Boolean)
        .map((name, i) => ({ key: `${name}${i}`, name }));

  // Episodes: the library episode tile, fed from the IPTV episode. A tap on the tile or its text plays it.
  const showArt = tmdbSized(safeArt(d.backdrop ?? d.poster, 480), "w780");
  const isNext = (e: VodEpisode) => !!primary?.next && primary.ep.iptv?.id === e.id;
  const epEntries: EpisodeEntry[] = eps.map((e) => {
    const done = epPlayed(e);
    const own = episodeName(e.title, e.episode, d.title);
    const line = episodeLine(own, e.episode, " · ");
    const still = tmdbSized(safeArt(e.still, 480), "w780");
    const toggle = (cls: string) => (
      <button
        className={`ep-watch ${cls}${done ? " on" : ""}`}
        data-nav
        aria-pressed={done}
        aria-label={`Watched: episode ${e.episode}`}
        title={done ? "Watched: tap to clear" : "Mark watched"}
        onClick={() => toggleEp(e)}
      >
        ✓
      </button>
    );
    return {
      key: e.id,
      next: isNext(e),
      card: (small) =>
        small ? (
          <EpisodeStill src={still} fallback={showArt} width={150} caption={`${e.episode}`} label={`Play ${line}`} played={done} showWatched={false} pct={episodePct(e)} dataEp={e.id} onClick={() => playEp(season!, e)} />
        ) : (
          // Wide: the watched toggle sits under the tile (Down reaches it; the focused, scaled tile can't cover it)
          <div className="iptv-ep-col" style={{ width: CARD_W }}>
            <EpisodeStill src={still} fallback={showArt} width={CARD_W} caption={line} label={`Play ${line}`} played={done} showWatched={false} pct={episodePct(e)} dataEp={e.id} onClick={() => playEp(season!, e)} />
            <div className="iptv-ep-meta">
              <span>{episodeMeta(e)}</span>
              {toggle("ep-watch-under")}
            </div>
          </div>
        ),
      name: episodeLine(own, e.episode, ". "),
      meta: episodeMeta(e),
      overview: e.overview,
      cell: {
        title: own ? `E${e.episode} · ${own}` : `Episode ${e.episode}`,
        length: iptvEpisodeLength(e),
        state: done ? "seen" : iptvResumeAt(e) ? "part" : "unseen",
        left: !done && iptvResumeAt(e) && e.runtime ? `${mins(e.runtime - iptvResumeAt(e))} left` : null,
      },
      onOpen: () => playEp(season!, e),
      extra: toggle("ep-watch-row"),
    };
  });

  return (
    <div className={`details iptv-details${film ? " film-page" : show ? " show-page" : ""}`}>
      <DetailsHero url={tmdbSized(safeArt(d.backdrop ?? d.poster, 960), phone ? "w1280" : "original")} focal={null} preview={preview}>
        {film ? (
          <div className="film-title">
            <HeroLogo url={safeArt(d.logo, 480)} name={d.title} owner={d.id} big />
            {d.rating ? (
              <span className="film-star" role="img" aria-label={`Score ${d.rating.toFixed(1)}`}>
                <i aria-hidden>★</i>
                {d.rating.toFixed(1)}
              </span>
            ) : null}
          </div>
        ) : (
          <HeroLogo url={safeArt(d.logo, 480)} name={d.title} owner={d.id} big />
        )}
        {film ? (
          <div className="line info">
            {d.year && <span>{d.year}</span>}
            {d.runtime ? <span>{vodMins(d.runtime)}</span> : null}
            {d.runtime ? <EndsAt leftMs={(d.runtime - resume) * 1000} /> : null}
            {d.genre && <span>{d.genre}</span>}
          </div>
        ) : show ? (
          <div className="line info">
            {d.year && <span>{d.year}</span>}
            {d.genre && <span>{d.genre}</span>}
            {seasonCount > 0 && <span>{seasonCount} season{seasonCount > 1 ? "s" : ""}</span>}
            {allEps.length > 0 && <span>{allEps.length} episode{allEps.length > 1 ? "s" : ""}</span>}
            {d.rating ? (
              <span className="show-star">
                <i aria-hidden>★</i> {d.rating.toFixed(1)}
              </span>
            ) : null}
          </div>
        ) : (
        <div className="line info">
          {facts && <span>{facts}</span>}
          {series && seasonCount > 0 && (
            <span>
              {seasonCount} season{seasonCount > 1 ? "s" : ""}
            </span>
          )}
          {formats.map((b) => (
            <span key={b} className="badge">
              {b}
            </span>
          ))}
          {d.langUnknown && (
            <span className="badge lang-unknown" title="Couldn't confirm this copy's audio language">
              Language unknown
            </span>
          )}
        </div>
        )}
        {d.director && !film && <div className="line dim">Directed by {d.director}</div>}
        <HeroOverview text={d.overview} open={overviewOpen} onToggle={() => setOverviewOpen((o) => !o)} />
        {show && <ShowWatchers seriesId={null} mine={mine} files={0} seasons={0} />}
        {d.rating && !plain ? (
          <div className="scores">
            <span className="score">★ {d.rating.toFixed(1)}</span>
          </div>
        ) : null}
        {/* The same four controls as a library page: Play, My list, Trailer, More (everything else is in its sheet) */}
        <div className="buttons action-cluster">
          {series ? (
            primary?.ep.iptv && (
              <button className="btn primary" data-nav data-autofocus onClick={playPrimary}>
                <svg className="btn-play-ic" viewBox="0 0 24 24" aria-hidden><path d="M6.5 4.8v14.4L19 12Z" /></svg>
                {primaryLabel(primary)}
                {nextName && <span className="show-play-name">· {nextName}</span>}
              </button>
            )
          ) : (
            <button className="btn primary" data-nav data-autofocus onClick={() => playFilm(resume)}>
              <svg className="btn-play-ic" viewBox="0 0 24 24" aria-hidden><path d="M6.5 4.8v14.4L19 12Z" /></svg>
              {resume ? `Resume ${vodMins(resume)}` : "Play"}
            </button>
          )}
          {fav !== null && (
            <button className={`btn icon-btn${fav ? " is-active" : ""}`} data-nav disabled={favBusy} aria-pressed={fav} onClick={toggleFav} aria-label={fav ? "In Favorites" : "Add to Favorites"} title={fav ? "In Favorites" : "Add to Favorites"}>
              <svg viewBox="0 0 24 24" aria-hidden><path d={fav ? "M5 12.5 9.5 17 19 7.5" : "M12 5v14M5 12h14"} /></svg>
              {plain && <span aria-hidden>Favorites</span>}
            </button>
          )}
          {trailer && (
            <button className="btn icon-btn" data-nav onClick={() => (trailer.inApp ? setTrailerUrl(trailer.url) : window.open(trailer.url, "_blank", "noopener,noreferrer"))} aria-label="Play trailer" title="Trailer">
              <svg viewBox="0 0 24 24" aria-hidden>
                <rect x="3" y="5" width="18" height="14" rx="2.5" />
                <path d="m10 9.5 5 2.5-5 2.5Z" fill="currentColor" stroke="none" />
              </svg>
              {plain && <span aria-hidden>Trailer</span>}
            </button>
          )}
          <button className="btn icon-btn" data-nav aria-haspopup="dialog" aria-expanded={actionsOpen} onClick={() => setActionsOpen(true)} aria-label="More actions" title="More actions">
            <svg viewBox="0 0 24 24" aria-hidden>
              <circle cx="6" cy="12" r="1.4" fill="currentColor" stroke="none" />
              <circle cx="12" cy="12" r="1.4" fill="currentColor" stroke="none" />
              <circle cx="18" cy="12" r="1.4" fill="currentColor" stroke="none" />
            </svg>
            {plain && <span aria-hidden>More</span>}
          </button>
          {nextLeft > 0 && (
            <span className="show-ends">
              {mins(nextLeft)} · <EndsAt leftMs={nextLeft * 1000} />
            </span>
          )}
        </div>
        {show && tv && !noEpisodes && (
          <ShowSource from={SOURCE_LABEL.iptv} words={[pictureWords((own ?? tv.way).quality)]} other={tv.copies > 1 ? `${tv.copies} copies: choose one` : null} onOther={() => setActionsOpen(true)} />
        )}
      </DetailsHero>

      <CinemaSheet open={actionsOpen} title={d.title} subtitle={facts || null} onClose={() => setActionsOpen(false)}>
        <CinemaSheetGroup label="Viewer actions">
          {!series && resume > 0 && (
            <button className="cs-item" data-nav type="button" onClick={() => { setActionsOpen(false); playFilm(0); }}>
              <span>Play from beginning</span>
              <span className="cs-hint">0:00</span>
            </button>
          )}
          <button className="cs-item" data-nav type="button" disabled={watchedBusy} aria-pressed={watched} onClick={() => { void toggleWatched(); setActionsOpen(false); }}>
            <span>{watched ? "Watched ✓" : "Mark as watched"}</span>
            <span className="cs-hint">Progress</span>
          </button>
          <div className="cs-widget-row">
            <RecommendSubjectButton subject={d.tmdbId && d.title ? { media: series ? "series" : "movie", tmdbId: d.tmdbId, title: d.title, ...(Number(d.year) > 0 ? { year: Number(d.year) } : {}) } : null} />
          </div>
          <div className="cs-widget-row">
            <IptvTasteButtons subject={taste} />
          </div>
        </CinemaSheetGroup>
        {plain && ways.length > 0 && (
          <CinemaSheetGroup label="Copies and formats">
            {(formats.length > 0 || d.langUnknown) && (
              <div className="film-badges">
                {formats.map((b) => (
                  <span key={b} className="badge">
                    {b}
                  </span>
                ))}
                {d.langUnknown && <span className="badge lang-unknown">Language unknown</span>}
              </div>
            )}
            <WaysToWatch quiet ways={ways} currentIptvId={d.id} onAct={(w) => { setActionsOpen(false); onWay(w); }} />
          </CinemaSheetGroup>
        )}
      </CinemaSheet>

      <div className="details-below">
        {film && (
          <FilmPanel>
            {tv && <SourceStrip choices={[tv]} picked={{ ...tv, way: own ?? tv.way }} onPick={() => undefined} picture={null} sound={null} online onCopies={() => setActionsOpen(true)} />}
            <Starring people={people} director={d.director} />
          </FilmPanel>
        )}
        {!plain && ways.length > 0 && (
          <WaysToWatch
            ways={ways}
            currentIptvId={d.id}
            onAct={onWay}
          />
        )}
        {noEpisodes && (
          // Its own button, not onRetry: that one takes the first focus, which would open the page scrolled down to here
          <LoadError inline title="No episodes to show" message={NO_EPISODES}>
            <div className="load-error-actions">
              <button className="btn" data-nav onClick={() => setAttempt((n) => n + 1)}>
                Try again
              </button>
            </div>
          </LoadError>
        )}
        {series && seasonCount > 0 && (
          <section className={show ? "row show-season" : "row iptv-episodes"} aria-label="Episodes">
            <SeasonChips
              seasons={d.seasons!.map((s) => ({ key: String(s.season), name: seasonName(s.season) }))}
              current={season == null ? null : String(season)}
              onPick={(key) => {
                setSeason(Number(key));
                rememberSeason(key);
              }}
            />
            {show ? (
              <>
                <div className="show-season-head">
                  <h2>{season == null ? "Episodes" : seasonName(season)}</h2>
                  {eps.length > 0 && <span>{seasonFacts(eps.map((e) => e.runtime || null))}</span>}
                </div>
                <EpisodeGrid entries={season == null ? null : epEntries} season={String(season)} />
              </>
            ) : (
              <EpisodeList phone={phone} entries={season == null ? null : epEntries} />
            )}
          </section>
        )}
        {show && (
          <div className="show-cast">
            <Starring people={people} title="Cast" />
          </div>
        )}
        {!plain && <PeopleRow people={people} />}
        <SimilarRow key={`sim-${d.id}`} query={{ kind: d.kind, tmdb: d.tmdbId, iptvId: d.id }} />
      </div>
      {trailerUrl && (
        <TrailerModal
          src={trailerUrl}
          onClose={() => setTrailerUrl(null)}
          onTimeUpdate={onTrailerTime}
          onError={() => {
            setTrailerUrl(null);
            flashNote("The trailer won't play in this browser.");
          }}
        />
      )}
    </div>
  );
}

/** Trailer address: a direct video (companion-relative path or a video file) plays in a modal; any other web link opens in a tab. */
function trailerTarget(t?: string | null): { url: string; inApp: boolean } | null {
  if (!t) return null;
  if (/^https?:\/\//i.test(t)) return { url: t, inApp: /\.(mp4|webm|m3u8)(\?|$)/i.test(t) };
  if (t.startsWith("//") || /^[a-z][a-z0-9+.-]*:/i.test(t)) return null;
  return { url: streamUrl(t), inApp: true };
}
