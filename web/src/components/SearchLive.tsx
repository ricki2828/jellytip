// Live TV as a list of rows on Search: "Live and upcoming" (programmes, then channels) and, with an empty box, "On now". A row plays
// the channel; one still ahead has a Remind me button, and opens a small sheet. The time stands in front, as in a guide.
import { feedName, plainName } from "../lib/channelName";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { hasLiveTv, onNow } from "../api/iptv";
import { addReminderFor, currentReminders, removeReminder, useReminders } from "../api/reminderStore";
import { useNowMs } from "../api/sportBoard";
import { livePath, type LiveExtras } from "../lib/iptvPlay";
import { isAhead, liveAct, reminderOf, switchReminder } from "../lib/liveReminder";
import { displayTitle, type Fixture } from "../lib/matchInfo";
import type { OnNow } from "../lib/onNow";
import { isPre } from "../lib/preGame";
import { go } from "../lib/router";
import type { ChannelHit, LiveHit } from "../lib/search";
import { dayTime, liveWhen } from "../lib/searchPage";
import { startVisiblePoll } from "../lib/visiblePoll";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { MatchInfoButton } from "./MatchInfo";
import { opener } from "./SearchTiles";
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

interface LineProps {
  when: string;
  hot?: boolean;
  title: string;
  sub: string;
  watch: boolean;
  /** The row's own button (a programme that was ahead). Without it a row that plays shows Watch and is one control. */
  act?: ReactNode;
  fixture?: Fixture | null;
  itemKey?: string;
  onOpen: () => void;
}
function LiveLine({ when, hot, title, sub, watch, act, fixture, itemKey, onOpen }: LineProps) {
  return (
    <div className="sr-live">
      <button className="sr-live-main" data-nav data-key={itemKey} onClick={onOpen} aria-label={`${watch ? "Watch " : ""}${title}, ${line(when, sub)}`}>
        <span className={`sr-when${hot ? " hot" : ""}`}>{when}</span>
        <span className="sr-line-text">
          <strong>{title}</strong>
          <span>{sub}</span>
        </span>
        {watch && act === undefined && (
          <span className="sr-watch" aria-hidden>
            Watch
          </span>
        )}
      </button>
      {act}
      <MatchInfoButton fixture={fixture} />
    </div>
  );
}

/** The person's reminder for a programme, and its switch (null: done, else what to say). Null until known, and without reminders. */
function useLiveReminder(h: LiveHit, title: string): { on: boolean; busy: boolean; toggle: () => Promise<string | null> } | null {
  const { items, available } = useReminders();
  const [busy, setBusy] = useState(false);
  const flying = useRef<Promise<string | null> | null>(null);
  if (!available || !items) return null;
  const toggle = () =>
    (flying.current ??= (async () => {
      setBusy(true);
      const said = await switchReminder(h, title, currentReminders, { add: addReminderFor, remove: removeReminder });
      flying.current = null; // a second press before this was the same press
      setBusy(false);
      return said;
    })());
  return { on: !!reminderOf(items, h), busy, toggle };
}
type LiveReminder = NonNullable<ReturnType<typeof useLiveReminder>>;
const doneText = (was: boolean) => (was ? "Reminder removed." : "We'll remind you before it starts.");

export function ProgrammeLine({ h, itemKey, onOpened }: { h: LiveHit; itemKey: string; onOpened: () => void }) {
  const [sheet, setSheet] = useState(false);
  const now = useNowMs() / 1000;
  const w = liveWhen(h, now);
  const title = displayTitle(h.title, h.fixture);
  const rem = useLiveReminder(h, title);
  const act = liveAct(h, now, !!rem);
  // One button for as long as the row is there, so a game that starts under the focus turns Remind me into Watch without losing it
  const [wasAhead] = useState(() => isAhead(h, now));
  const play = () => {
    opener.cancel();
    onOpened();
    go(livePath(h.channel.id, h.channel.name, extrasOf(h, Date.now() / 1000)));
  };
  const remind = async () => {
    opener.cancel();
    const was = rem!.on;
    if (!rem!.busy) flashNote((await rem!.toggle()) ?? doneText(was));
  };
  const on = act === "remind" && rem!.on;
  return (
    <>
      <LiveLine
        when={w.label}
        hot={w.label === "LIVE"}
        title={title}
        sub={line(w.time, h.league ?? h.fixture?.league, feedName(h.channel.name))}
        watch={w.on}
        act={
          wasAhead
            ? act && (
                <button
                  className={`sr-watch sr-act${on ? " set" : ""}`}
                  data-nav
                  data-fkey={`act-${itemKey}`}
                  aria-pressed={act === "remind" ? on : undefined}
                  aria-disabled={(act === "remind" && rem!.busy) || undefined}
                  aria-label={act === "watch" ? `Watch ${title}` : on ? `Reminder on for ${title}. Press to remove` : `Remind me about ${title}`}
                  onClick={act === "watch" ? play : () => void remind()}
                >
                  {act === "watch" ? "Watch" : rem!.busy ? "Saving…" : on ? "Reminder on" : "Remind me"}
                </button>
              )
            : undefined
        }
        fixture={h.fixture}
        itemKey={itemKey}
        onOpen={() => {
          if (!isAhead(h, Date.now() / 1000)) return play();
          opener.cancel(); // the sheet is what they want now
          onOpened();
          setSheet(true);
        }}
      />
      {sheet && <AheadSheet h={h} title={title} rem={rem} onClose={() => setSheet(false)} />}
    </>
  );
}

function AheadSheet({ h, title, rem, onClose }: { h: LiveHit; title: string; rem: LiveReminder | null; onClose: () => void }) {
  const [msg, setMsg] = useState<string | null>(null);
  useEscapeClose(onClose, true);
  // Read while rendering: the button below takes the focus as soon as it is there
  const [from] = useState(() => document.activeElement as HTMLElement | null);
  useEffect(() => () => from?.focus?.({ preventScroll: true }), [from]);
  const change = async () => {
    const was = rem!.on;
    const said = await rem!.toggle();
    if (said) return setMsg(said);
    flashNote(doneText(was));
    onClose();
  };
  return (
    <div className="livetv-sheet-back" onClick={onClose}>
      <div className="livetv-sheet" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <SheetClose onClose={onClose} />
        <p className="iptv-hint">{line(h.league ?? h.fixture?.league, feedName(h.channel.name), dayTime(isPre(h.startsAt, h.start, h.phase) ? h.startsAt! : h.start, Date.now() / 1000))}</p>
        <h2>{title}</h2>
        {msg && (
          <p className="iptv-hint" role="alert">
            {msg}
          </p>
        )}
        <div className="buttons">
          {rem && (
            <button className="btn primary" data-nav data-autofocus autoFocus aria-disabled={rem.busy || undefined} onClick={() => void change()}>
              {rem.on ? "Remove reminder" : "Remind me"}
            </button>
          )}
          <button className="btn" data-nav autoFocus={!rem} onClick={() => (onClose(), go(livePath(h.channel.id, h.channel.name, extrasOf(h, Date.now() / 1000))))}>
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
      title={plainName(c.name)}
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
