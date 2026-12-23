// Live TV as a list of rows on Search: "Live and upcoming" (programmes, then channels) and, with an empty box, "On now". A row plays
// the channel; a programme still ahead opens a small sheet with Remind me. The time stands in front, as in a guide.
import { useEffect, useState } from "react";
import { hasLiveTv, onNow } from "../api/iptv";
import { addReminderFor } from "../api/reminderStore";
import { livePath, type LiveExtras } from "../lib/iptvPlay";
import { displayTitle, type Fixture } from "../lib/matchInfo";
import type { OnNow } from "../lib/onNow";
import { isPre } from "../lib/preGame";
import { go } from "../lib/router";
import type { ChannelHit, LiveHit } from "../lib/search";
import { liveWhen } from "../lib/searchPage";
import { timeChip } from "../lib/upcoming";
import { startVisiblePoll } from "../lib/visiblePoll";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { MatchInfoButton } from "./MatchInfo";
import { flashNote } from "./TasteButtons";
import "../screens/iptv/iptv.css";

const extrasOf = (h: LiveHit, now: number): LiveExtras => ({
  startsAt: isPre(h.startsAt, now, h.phase) ? h.startsAt : null,
  eventKey: h.fixture?.id ?? null,
  matchId: h.fixture?.id ?? null,
  replay: !!h.fixture?.replay,
  alternates: h.alternates,
});
const line = (...x: (string | null | undefined)[]) => x.filter(Boolean).join(" · ");

function LiveLine({ when, hot, title, sub, watch, fixture, itemKey, onOpen }: { when: string; hot?: boolean; title: string; sub: string; watch: boolean; fixture?: Fixture | null; itemKey?: string; onOpen: () => void }) {
  return (
    <div className="sr-live">
      <button className="sr-live-main" data-nav data-key={itemKey} onClick={onOpen} aria-label={`${watch ? "Watch " : ""}${title}, ${line(when, sub)}`}>
        <span className={`sr-when${hot ? " hot" : ""}`}>{when}</span>
        <span className="sr-line-text">
          <strong>{title}</strong>
          <span>{sub}</span>
        </span>
        {watch && (
          <span className="sr-watch" aria-hidden>
            Watch
          </span>
        )}
      </button>
      <MatchInfoButton fixture={fixture} />
    </div>
  );
}

export function ProgrammeLine({ h, itemKey, onOpened }: { h: LiveHit; itemKey: string; onOpened: () => void }) {
  const [ahead, setAhead] = useState(false);
  const now = Date.now() / 1000;
  const w = liveWhen(h, now);
  const title = displayTitle(h.title, h.fixture);
  return (
    <>
      <LiveLine
        when={w.label}
        hot={w.label === "LIVE"}
        title={title}
        sub={line(w.time, h.league ?? h.fixture?.league, h.channel.name)}
        watch={w.on}
        fixture={h.fixture}
        itemKey={itemKey}
        onOpen={() => {
          onOpened();
          // Still ahead and not within the pre-game window: offer a reminder instead of an empty channel
          if (h.start > now && !isPre(h.startsAt, now, h.phase)) setAhead(true);
          else go(livePath(h.channel.id, h.channel.name, extrasOf(h, now)));
        }}
      />
      {ahead && <AheadSheet h={h} title={title} onClose={() => setAhead(false)} />}
    </>
  );
}

function AheadSheet({ h, title, onClose }: { h: LiveHit; title: string; onClose: () => void }) {
  const [msg, setMsg] = useState<string | null>(null);
  useEscapeClose(onClose, true);
  // Read while rendering: the button below takes the focus as soon as it is there
  const [from] = useState(() => document.activeElement as HTMLElement | null);
  useEffect(() => () => from?.focus?.({ preventScroll: true }), [from]);
  return (
    <div className="livetv-sheet-back" onClick={onClose}>
      <div className="livetv-sheet" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <SheetClose onClose={onClose} />
        <p className="iptv-hint">{line(h.league ?? h.fixture?.league, h.channel.name, timeChip({ start: h.start, stop: h.stop }))}</p>
        <h2>{title}</h2>
        {msg && (
          <p className="iptv-hint" role="alert">
            {msg}
          </p>
        )}
        <div className="buttons">
          <button
            className="btn primary"
            data-nav
            data-autofocus
            autoFocus
            onClick={async () => {
              const err = await addReminderFor({ key: h.fixture?.id ?? `${h.channel.id}:${h.start}`, title, start: h.startsAt ?? h.start, stop: h.stop, channelId: h.channel.id, channelName: h.channel.name, matchId: h.fixture?.id ?? null });
              if (err) return setMsg(err);
              flashNote("We'll remind you before it starts");
              onClose();
            }}
          >
            Remind me
          </button>
          <button className="btn" data-nav onClick={() => (onClose(), go(livePath(h.channel.id, h.channel.name, extrasOf(h, Date.now() / 1000))))}>
            Open channel
          </button>
        </div>
      </div>
    </div>
  );
}

export function ChannelLine({ c, itemKey, onOpened }: { c: ChannelHit; itemKey: string; onOpened: () => void }) {
  return (
    <LiveLine
      when="Channel"
      title={c.name}
      sub={c.now ? `${c.now.phase === "pre" ? "Coverage is on" : "On now"}: ${c.now.title}` : c.group ?? "Live TV"}
      watch
      fixture={c.fixture}
      itemKey={itemKey}
      onOpen={() => {
        onOpened();
        go(livePath(c.id, c.name, c.fixture ? { matchId: c.fixture.id } : undefined));
      }}
    />
  );
}

// ---------- On now (an empty box) ----------

const ON_NOW_ROWS = 4;
const REFRESH_MS = 60_000;
let memo: OnNow[] | null = null;
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => (memo = null));

/** What is on now, best first (the server's order, sport first), as Live TV loads it. Null until known; [] without live TV. */
export function useOnNow(): OnNow[] | null {
  const [list, setList] = useState(memo);
  useEffect(() => {
    let alive = true;
    let stop: () => void = () => undefined;
    const load = async () => {
      const has = await hasLiveTv().catch(() => false);
      if (!has) stop();
      const l = has ? await onNow(30) : [];
      if (alive) setList((memo = l));
    };
    stop = startVisiblePoll(() => void load(), REFRESH_MS);
    void load();
    return () => {
      alive = false;
      stop();
    };
  }, []);
  return list;
}

export function OnNowLines({ list }: { list: OnNow[] }) {
  const now = Date.now() / 1000;
  return (
    <>
      {list.slice(0, ON_NOW_ROWS).map((o) => {
        const replay = !!o.info.fixture?.replay || o.info.kind === "replay" || o.info.kind === "highlights";
        const w = liveWhen({ start: o.start, stop: o.stop, startsAt: o.info.startsAt, phase: o.info.phase, replay, fixture: o.info.fixture }, now);
        return (
          <LiveLine
            key={o.channelId}
            when={w.label}
            hot={w.label === "LIVE"}
            title={displayTitle(o.title, o.info.fixture)}
            sub={line(w.time, o.channel)}
            watch
            fixture={o.info.fixture}
            onOpen={() =>
              go(
                livePath(o.channelId, o.channel, {
                  kickoff: o.info.startOver && !isPre(o.info.startsAt, now, o.info.phase) ? { start: o.start, stop: o.stop } : null,
                  startsAt: isPre(o.info.startsAt, now, o.info.phase) ? o.info.startsAt : null,
                  eventKey: o.info.eventKey,
                  matchId: o.info.fixture?.id ?? null,
                  replay: !!o.info.fixture?.replay,
                  desc: o.desc,
                  upNext: o.next,
                  alternates: o.info.alternateChannels.map((a) => ({ id: a.id, name: a.name })),
                }),
              )
            }
          />
        );
      })}
    </>
  );
}
