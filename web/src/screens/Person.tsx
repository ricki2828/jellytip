// Filmography for an actor/director: first what is available (the library, newest first, then this person's IPTV), then separately
// what is not (Ricki 24-Dec), with Get it where the server allows it.
import { LoadError } from "../components/LoadError";
import { failureMessage, statusOf } from "../lib/loadError";
import { useEffect, useRef, useState } from "react";
import { getItems, imageUrl, jf, uid, type Item } from "../api/jellyfin";
import { go } from "../lib/router";
import { personCreditsChecked } from "../api/iptv";
import { browserEnv, startBoundedPoll, type PollState } from "../lib/boundedPoll";
import type { VodItem } from "../lib/iptvVod";
import { IptvPoster } from "../components/IptvTile";
import { PosterCard } from "../components/PosterCard";
import "./Person.css";
import { FollowButton } from "../components/FollowButton";
import { GetItSheet } from "../components/GetItSheet";
import { missingCount, type MissingTitles } from "../lib/personMissing";
import type { SearchEntry } from "../lib/search";
import { getButton, titleLine } from "../lib/searchPage";

export function Person({ id, name }: { id: string; name: string | null }) {
  const [items, setItems] = useState<Item[] | null>(null);
  const [person, setPerson] = useState<{ Name?: string; ImageTags?: Record<string, string>; Overview?: string } | null>(null);
  const [failed, setFailed] = useState<number | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [iptv, setIptv] = useState<VodItem[]>([]);
  const [missing, setMissing] = useState<MissingTitles | null>(null);
  const [iptvState, setIptvState] = useState<PollState>("checking");
  const pollRef = useRef<{ retry(): void } | null>(null);
  useEffect(() => {
    let alive = true;
    setItems(null);
    setPerson(null);
    setFailed(null);
    getItems({ PersonIds: id, Recursive: true, IncludeItemTypes: "Movie,Series", SortBy: "PremiereDate,SortName", SortOrder: "Descending,Ascending", Limit: 200 })
      .then((r) => alive && setItems(r.Items))
      .catch((e) => alive && setFailed(statusOf(e)));
    jf<{ Name?: string; ImageTags?: Record<string, string>; Overview?: string }>(`/Users/${uid()}/Items/${id}`)
      .then((p) => alive && setPerson(p))
      .catch(() => undefined);
    // Titles they are in that the library lacks but this person's IPTV has. The first answer may be partial, so ask again
    // a bounded number of times (backoff, paused while hidden, cancelled on leaving); never show a stale person's titles.
    setIptv([]);
    setMissing(null);
    setIptvState("checking");
    const poll = startBoundedPoll<{ iptv: VodItem[]; missing: MissingTitles | null }>({
      env: browserEnv,
      fetch: async (signal) => {
        const c = await personCreditsChecked(id, signal);
        return c.kind === "ok" ? { kind: "ok", value: { iptv: c.iptvItems, missing: c.missing }, pending: c.pending } : c;
      },
      onValue: (v) => {
        if (!alive) return;
        setIptv(v.iptv);
        setMissing(v.missing);
      },
      onState: (s) => alive && setIptvState(s),
    });
    pollRef.current = poll;
    return () => {
      alive = false;
      poll.cancel();
    };
  }, [id, attempt]);
  const title = person?.Name ?? name ?? "";
  const tag = person?.ImageTags?.Primary;
  const unwatched = (items ?? []).filter((i) => !i.UserData?.Played).length;
  return (
    <div className="person-page">
      <div className="person-head">
        {tag && <img src={imageUrl(id, "Primary", { tag, fillWidth: 240, fillHeight: 360, quality: 85 })} alt="" />}
        <div>
          <h1 className="page-title">{title}</h1>
          {items && (
            <p className="line dim">
              {items.length} in the library{unwatched ? ` · ${unwatched} unwatched` : ""}
            </p>
          )}
          {person?.Overview && <p className="overview two">{person.Overview}</p>}
          {title && (
            <div className="buttons">
              <FollowButton personId={id} name={title} />
            </div>
          )}
        </div>
      </div>
      {failed !== null && <LoadError inline title="Couldn't load this filmography" message={failureMessage(failed ?? 0)} onRetry={() => setAttempt((n) => n + 1)} />}
      {!!items?.length && <h2 className="row-title person-part">Available</h2>}
      <div className="poster-grid">
        {(items ?? []).map((i) => (
          <PosterCard key={i.Id} item={i} width={0} onOpen={() => go(`/item/${i.Id}`)} />
        ))}
      </div>
      {iptvState === "checking" && <p className="dim person-iptv-status">Still checking what else is available…</p>}
      {(iptvState === "timeout" || iptvState === "error") && (
        <p className="dim person-iptv-status">
          {iptvState === "timeout" ? "IPTV check timed out" : "IPTV check failed"}
          {iptv.length > 0 ? " (showing what was found so far)" : ""}.
          <button data-nav className="chip" onClick={() => pollRef.current?.retry()}>
            Retry
          </button>
        </p>
      )}
      {iptv.length > 0 && (
        <section className="row poster-row person-iptv">
          <h3 className="row-title">On IPTV</h3>
          <div className="poster-grid">
            {iptv.map((v) => (
              <IptvPoster key={v.id} item={v} width={0} />
            ))}
          </div>
        </section>
      )}
      {items && failed === null && missing && <NotAvailable key={id} m={missing} />}
    </div>
  );
}

function NotAvailable({ m }: { m: MissingTitles }) {
  const [getIt, setGetIt] = useState<SearchEntry | null>(null);
  const [requested, setRequested] = useState<ReadonlySet<string>>(new Set());
  return (
    <section className="person-missing" aria-label="Not available">
      <h2 className="row-title person-part">
        Not available <span className="dim">{missingCount(m)}</span>
      </h2>
      <div className="poster-grid">
        {m.items.map((e) => {
          const b = getButton(e, requested.has(e.key));
          const open = () => !b.done && setGetIt({ ...e, requested: b.state });
          return (
            <div className="pm-tile" key={e.key}>
              <div className="pm-poster" aria-hidden onClick={m.canGet ? open : undefined}>
                <PosterCard width={0} src={e.posterUrl} name={e.title} />
              </div>
              <p className="pm-cap" aria-hidden={m.canGet || undefined}>
                <strong>{e.title}</strong>
                <span>{titleLine(e)}</span>
              </p>
              {m.canGet && (
                <button className="btn pm-get" data-nav data-fkey={e.key} aria-disabled={b.done || undefined} aria-label={b.label} onClick={open}>
                  {b.word}
                </button>
              )}
              {!m.canGet && b.state && <p className="pm-state dim">{b.word}</p>}
            </div>
          );
        })}
      </div>
      {getIt && (
        <GetItSheet
          pick={{ title: getIt.title, year: getIt.year, tmdbId: getIt.tmdbId, mediaType: getIt.kind === "series" ? "tv" : "movie", posterUrl: getIt.posterUrl, state: getIt.requested, progress: getIt.progress }}
          onClose={() => setGetIt(null)}
          onRequested={() => setRequested((s) => new Set(s).add(getIt.key))}
        />
      )}
    </section>
  );
}
