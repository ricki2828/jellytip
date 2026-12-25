// The page of a film or series that isn't here: what it is, and Get it (the same sheet as everywhere: size, seasons, limits).
import { useEffect, useState } from "react";
import { uid } from "../api/jellyfin";
import { companionCall } from "../api/companionCall";
import { DetailsHero, DetailsLoading, HeroLogo, HeroOverview, PeopleRow } from "../components/DetailsScaffold";
import { tmdbSized } from "../components/FranchiseRow";
import { GetItSheet } from "../components/GetItSheet";
import { safeArt } from "../components/IptvTile";
import { LoadError } from "../components/LoadError";
import { useIsPhone } from "../lib/device";
import { failureMessage } from "../lib/loadError";
import { mayGet, minutes, missingMemory, parseDetails, type Answer, type Media, type MissingDetails } from "../lib/missingTitle";
import { back, go } from "../lib/router";
import { focusFirst } from "../lib/spatial";
import type { SearchEntry } from "../lib/search";
import { getButton, plural } from "../lib/searchPage";
import "./MissingTitle.css";

const WAIT_MS = 7000;
/** The server had nothing in time (it goes on looking): once more, a little later. */
const AGAIN_MS = 1500;

export function MissingTitle({ media, tmdbId, words }: { media: Media; tmdbId: number; words: URLSearchParams }) {
  const me = uid();
  const phone = useIsPhone();
  const [offered] = useState(() => missingMemory.entry(me, media, tmdbId));
  const [d, setD] = useState<MissingDetails | null>(null);
  const [answer, setAnswer] = useState<Answer>("loading");
  const [status, setStatus] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [sheet, setSheet] = useState(false);
  const [open, setOpen] = useState(false);
  const [asked, setAsked] = useState(() => missingMemory.asked(me, { kind: media === "tv" ? "series" : "film", tmdbId }));

  useEffect(() => {
    let alive = true;
    let timer = 0;
    setAnswer("loading");
    const ask = async (more: number) => {
      const before = missingMemory.asked(me, { kind: media === "tv" ? "series" : "film", tmdbId });
      const a = await companionCall("GET", `v1/titles/${media}/${tmdbId}`, undefined, { timeoutMs: WAIT_MS });
      if (!alive) return;
      const got = a.status === 200 ? parseDetails(a.data, tmdbId) : null;
      if (got) {
        setD(got);
        if (before && got.stateKnown && !got.requested && missingMemory.forget(me, media, tmdbId)) setAsked(false);
        return setAnswer("ok");
      }
      if (a.status === 503 && more > 0) {
        timer = window.setTimeout(() => void ask(more - 1), AGAIN_MS);
        return;
      }
      setStatus(a.status);
      setAnswer(a.status === 401 || a.status === 403 ? "denied" : "failed");
    };
    void ask(1);
    return () => {
      alive = false;
      window.clearTimeout(timer);
    };
  }, [me, media, tmdbId, attempt]);

  const title = d?.title ?? offered?.title ?? words.get("t") ?? "";
  const can = mayGet(answer, !!offered);
  // Nothing to show yet, or nothing at all: the same waiting and error pages as any title
  const nothing = !d && !offered;
  const ready = !nothing;
  useEffect(() => {
    if (ready) focusFirst(document.querySelector(".details") ?? document);
  }, [ready]);
  // Get it can turn into Open when the answer comes: the focus goes along
  const landed = d?.itemId;
  useEffect(() => {
    if (landed && document.activeElement === document.body) focusFirst(document.querySelector(".details") ?? document);
  }, [landed]);
  if (answer === "denied")
    return (
      <div className="details">
        <LoadError title={title || "Not available"} message={status === 401 ? failureMessage(401) : "This title isn't available on this profile."} onBack={() => back()} />
      </div>
    );
  if (nothing && answer === "loading") return <DetailsLoading />;
  if (nothing)
    return (
      <div className="details">
        <LoadError title={title || "Couldn't load this title"} message={failureMessage(status === 404 ? 500 : status)} onRetry={() => setAttempt((n) => n + 1)} onBack={() => back()} />
      </div>
    );

  const kind: SearchEntry["kind"] = media === "tv" ? "series" : "film";
  const year = d?.year ?? offered?.year ?? null;
  const original = offered?.original || words.get("original") === "1";
  const entry: SearchEntry = {
    key: "", source: "discover", score: 0, quality: [], tech: [], kind, title, year, tmdbId, original, seasons: d?.seasons ?? null,
    ...(d?.stateKnown ? { requested: d.requested, progress: d.progress } : { requested: offered?.requested, progress: offered?.progress }),
  };
  const b = getButton(entry, asked);
  const facts = [year, media === "tv" ? "Series" : "Film", d?.seasons ? plural(d.seasons, "season") : null, media === "movie" ? minutes(d?.runtime ?? null) : null, d?.genres.slice(0, 3).join(", ")];
  const poster = d?.poster ?? offered?.posterUrl ?? null;
  const art = d?.backdrop ?? poster;
  return (
    <div className="details missing-title">
      <DetailsHero url={tmdbSized(safeArt(art, 960), phone ? "w1280" : "original")} focal={null} preview={null}>
        <HeroLogo url={safeArt(d?.logo, 480)} name={title} owner={`tmdb:${media}:${tmdbId}`} big />
        <div className="line info">
          <span>{facts.filter(Boolean).join("  ·  ")}</span>
        </div>
        {/* once it is on its way the button says so */}
        {(!b.done || d?.itemId) && <p className="mt-state">{b.state ? b.word : original ? "Only a dubbed copy plays here" : "Not in the library yet"}</p>}
        <HeroOverview text={d?.overview} open={open} onToggle={() => setOpen((o) => !o)} />
        {answer === "loading" && <p className="dim mt-wait">Loading the details…</p>}
        {answer === "failed" && (
          <p className="dim mt-wait">
            Couldn't load the details.
            <button className="chip" data-nav onClick={() => setAttempt((n) => n + 1)}>
              Try again
            </button>
          </p>
        )}
        {d?.rating ? (
          <div className="scores">
            <span className="score">★ {d.rating.toFixed(1)}</span>
          </div>
        ) : null}
        {can && (
          <div className="buttons action-cluster">
            {d?.itemId && (
              <button className="btn primary" data-nav data-autofocus onClick={() => go(`/item/${d.itemId}`)}>
                Open
              </button>
            )}
            {!(d?.itemId && b.done) && <button className={`btn mt-get${d?.itemId ? "" : " primary"}`} data-nav data-autofocus aria-disabled={b.done || undefined} aria-label={b.label} onClick={() => !b.done && setSheet(true)}>
              {b.state && !b.done ? "Get more seasons" : b.word}
            </button>}
          </div>
        )}
      </DetailsHero>
      <div className="details-below">
        <PeopleRow people={(d?.cast ?? []).map((p, i) => ({ key: `${p.name}${i}`, name: p.name, role: p.character, img: safeArt(p.profile, 192) }))} />
      </div>
      {sheet && (
        <GetItSheet
          pick={{ title, year, tmdbId, mediaType: media, posterUrl: poster, state: b.state, progress: b.progress }}
          onClose={() => setSheet(false)}
          onRequested={() => {
            missingMemory.ask(me, media, tmdbId);
            setAsked(true);
          }}
        />
      )}
    </div>
  );
}
