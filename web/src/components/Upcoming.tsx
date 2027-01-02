// Upcoming sport: a tile, the overlay it opens (matchup, time, channels best first with quality, Record, Watch when
// live) and the Home row. The page (screens/iptv/UpcomingPage) reuses the tile and overlay.
import { feedIn, plainName } from "../lib/channelName";
import { RemindControl } from "./TeamRemind";
import { fixtureSides } from "../lib/teamReminders";
import { useEffect, useState } from "react";
import { logoSrc } from "../api/iptv";
import { scheduleRecording, useRecSpace } from "../api/recStore";
import { recPause } from "../lib/recPause";
import { RecPauseNote } from "./RecPauseNote";
import { addReminder, refreshReminders, removeReminder, useReminders } from "../api/reminderStore";
import { findReminder } from "../lib/reminders";
import { useUpcoming, refreshUpcoming } from "../api/upcomingStore";
import { livePath, type LiveExtras } from "../lib/iptvPlay";
import { go } from "../lib/router";
import { isLive, timeChip, type UpChannel, type UpEvent } from "../lib/upcoming";
import { IdentifiedMark, MatchInfoButton } from "./MatchInfo";
import { displayTitle } from "../lib/matchInfo";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { isPre, startsLine } from "../lib/preGame";
import { starredFirst } from "../lib/upcoming";
import { MuteButton } from "./SportMute";
import { SportBadges } from "./SportBadges";
import { artClass, SportArt } from "./SportArt";
import "../screens/iptv/iptv.css";
import { clockS } from "../lib/clock";

export function UpTile({ e, onOpen }: { e: UpEvent; onOpen: () => void }) {
  const live = isLive(e);
  const best = e.channels[0];
  const nowS = Date.now() / 1000;
  // Within the hour before the real start the tile says pre-game, with the countdown
  const pre = isPre(e.startsAt, nowS, e.phase) && e.startsAt! - nowS <= 3600;
  return (
    <span className="up-wrap">
    <MuteButton target={{ title: e.title, league: e.league, sportName: e.sportName }} className={`up-tile${live ? " live" : ""}${artClass(e.art)}`} data-nav onClick={onOpen} aria-label={`${e.title}, ${timeChip(e)}`} title={e.title}>
      <SportArt art={e.art} />
      <span className="up-top">
        {e.fixture?.replay ? <span className="rec-chip dim">REPLAY</span> : pre ? <span className="rec-chip pre">PRE-GAME · {startsLine(e.startsAt!, nowS)}</span> : <span className={`rec-chip ${live ? "rec" : "time"}`}>{timeChip(e)}</span>}
        {e.favourite && <span className="sport-star" title="Your team or league">★</span>}
      </span>
      <span className="rec-title">
        {displayTitle(e.title, e.fixture)}
        {e.fixture?.inferred && <IdentifiedMark />}
      </span>
      <span className="rec-sub">{[e.league, best?.name].filter(Boolean).join(" · ")}</span>
      <SportBadges quality={best?.quality} size="sm" />
    </MuteButton>
    <MatchInfoButton fixture={e.fixture} className="info-fab" />
    </span>
  );
}

function ChannelLine({ c, all, live, onWatch }: { c: UpChannel; all: UpChannel[]; live: boolean; onWatch: () => void }) {
  const src = logoSrc(c.logo, 96);
  return (
    <li className="up-chan">
      {src ? <img className="onnow-logo" src={src} alt="" loading="lazy" /> : <span className="onnow-logo blank">{plainName(c.name).slice(0, 2)}</span>}
      <span className="up-chan-name">{feedIn(c.name, all)}</span>
      <SportBadges quality={c.quality} size="sm" />
      {live && (
        <button className="btn small primary" data-nav onClick={onWatch}>
          Watch
        </button>
      )}
    </li>
  );
}

/** Kick-off (only on the best channel) and the event's other channels, carried into the player. */
export const watchExtras = (e: UpEvent, via: string): LiveExtras => ({
  kickoff: e.startOver && via === e.channels[0]?.id && !isPre(e.startsAt, Date.now() / 1000, e.phase) ? { start: e.start, stop: e.stop } : null,
  startsAt: isPre(e.startsAt, Date.now() / 1000, e.phase) ? e.startsAt : null,
  eventKey: e.key,
  matchId: e.fixture?.id ?? null,
  replay: !!e.fixture?.replay,
  alternates: e.channels.filter((c) => c.id !== via).map((c) => ({ id: c.id, name: c.name })),
});

export function UpcomingSheet({ e, onClose }: { e: UpEvent; onClose: () => void }) {
  const [msg, setMsg] = useState<string | null>(null);
  const [recorded, setRecorded] = useState(e.recordingId != null);
  const live = isLive(e);
  const best = e.channels[0];
  const { items: rems, available } = useReminders();
  const [busyRem, setBusyRem] = useState(false);
  const remId = findReminder(rems, { key: e.key, fid: e.fid, matchId: e.fixture?.id })?.id ?? e.reminderId ?? null;
  useEffect(() => void refreshReminders(), []);
  // Why there is no Record button: the server turns recording off (e.g. seedbox nearly full); say so instead of hiding it
  const space = useRecSpace(false);
  const recOff = !e.recordable && e.recordingId == null && e.stop > Date.now() / 1000 ? recPause(space) : null;
  const toggleRemind = async () => {
    setBusyRem(true);
    const err = remId != null ? await removeReminder(remId) : await addReminder(e);
    setBusyRem(false);
    setMsg(err ?? (remId != null ? "Reminder removed." : "We'll remind you before it starts."));
    void refreshUpcoming(true);
  };
  useEscapeClose(onClose);
  const when = `${timeChip(e)} · ${clockS(e.start)}–${clockS(e.stop)}`;
  const [recBusy, setRecBusy] = useState(false);
  const record = async () => {
    if (recBusy) return;
    setRecBusy(true);
    const a = await scheduleRecording(best.id, e.start).finally(() => setRecBusy(false));
    setMsg(a.message);
    if (a.ok) {
      setRecorded(true);
      void refreshUpcoming(true);
    }
  };
  return (
    <div className="livetv-sheet-back" onClick={onClose}>
      <div className="livetv-sheet" role="dialog" aria-label={e.title} onClick={(ev) => ev.stopPropagation()}>
        <SheetClose onClose={onClose} />
        <p className="iptv-hint">
          {e.favourite && <span className="sport-star">★ </span>}
          {[e.league, when].filter(Boolean).join(" · ")}
        </p>
        <h2>{e.title}</h2>
        <ul className="up-chans">
          {e.channels.map((c) => (
            <ChannelLine key={c.id} c={c} all={e.channels} live={live} onWatch={() => go(livePath(c.id, c.name, watchExtras(e, c.id)))} />
          ))}
        </ul>
        {msg && <p className="iptv-hint">{msg}</p>}
        {!msg && recOff && <RecPauseNote pause={recOff} />}
        <div className="buttons">
          {live && (
            <button className="btn primary" data-nav data-autofocus onClick={() => go(livePath(best.id, best.name, watchExtras(e, best.id)))}>
              Watch now
            </button>
          )}
          {e.recordable && !recorded && e.stop > Date.now() / 1000 && (
            <button className={`btn${live ? "" : " primary"}`} data-nav data-autofocus={!live || undefined} aria-disabled={recBusy || undefined} onClick={() => void record()}>
              {recBusy ? "Recording…" : "Record"}
            </button>
          )}
          {available && !live && e.start > Date.now() / 1000 && (
            <RemindControl className="btn" thisOn={remId != null} busy={busyRem} label={e.title} sides={e.fixture ? fixtureSides(e.fixture, e.sportName ?? null) : []} onThis={toggleRemind} />
          )}
          {recorded && (
            <button className="btn" data-nav onClick={() => go("/recordings")}>
              Recording set · View
            </button>
          )}
          <button className="btn" data-nav onClick={onClose}>
            Close
          </button>
        </div>
      </div>
    </div>
  );
}

/** Home: "Coming up in sport", starred first; hidden when there is nothing or no route. */
export function UpcomingRow() {
  const ev = useUpcoming();
  const [open, setOpen] = useState<UpEvent | null>(null);
  const now = Date.now() / 1000;
  // Starred (favourite team/league) first, live before upcoming within each group, then by start time
  const list = starredFirst((ev ?? []).filter((e) => e.stop > now), now).slice(0, 14);
  if (!list.length) return null;
  return (
    <section data-row-id="upcoming" className="row up-row">
      <h2 className="row-title">
        <button className="row-title-link" data-nav onClick={() => go("/upcoming")}>
          Coming up in sport
          <span className="row-title-more" aria-hidden>
            ›
          </span>
        </button>
      </h2>
      <div className="row-scroll">
        {list.map((e) => (
          <UpTile key={e.key} e={e} onOpen={() => setOpen(e)} />
        ))}
      </div>
      {open && <UpcomingSheet e={open} onClose={() => setOpen(null)} />}
    </section>
  );
}
