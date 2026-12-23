// A game's sheet on the Sport row and page: every way to watch and everything Game Centre's cards could do (other channels, from the
// start, record, match info, reminders for the game or a team, reveal score, not interested). No score until it is asked for twice.
import { useEffect, useRef, useState } from "react";
import { getSession } from "../api/jellyfin";
import { logoSrc } from "../api/iptv";
import { usePrefs } from "../api/me";
import { matchDetail, matchDetailCached, matchInfoAvailable, onMatchInfoAvailability } from "../api/matchInfo";
import { refreshRecs, scheduleRecording, useRecs, useRecSpace } from "../api/recStore";
import { refreshReminders } from "../api/reminderStore";
import { useFixtures } from "../api/fixtures";
import { refreshBoard, useNowMs } from "../api/sportBoard";
import { fxScoreText, gateArmed, gatePress, gateStart, scoreText, spoilersOn, waysForFixture, type Gate } from "../lib/gameCentre";
import { liveExtrasQuery, livePath, targetPath } from "../lib/iptvPlay";
import { recPause } from "../lib/recPause";
import { go } from "../lib/router";
import { focusFirst } from "../lib/spatial";
import { canRemind, canWatch, fromStart, isOn, muteSport, playExtras, recordAsk, tagOf, dayTime, type BoardGame } from "../lib/sportBoard";
import type { SportSurface } from "../lib/sportEvents";
import { muteChoices } from "../lib/sportMute";
import { fixtureSides, type TeamSide } from "../lib/teamReminders";
import { clock } from "../lib/tonightTimeline";
import { SheetClose, useEscapeClose } from "./BackArrow";
import { FailNote } from "./FailNote";
import { openMatchInfo } from "./MatchInfo";
import { RecPauseNote } from "./RecPauseNote";
import { SportBadges } from "./SportBadges";
import { Crests, logGame, useGameReminder, watchGame } from "./SportBoard";
import { openSportMenu } from "./SportMute";
import { flashNote } from "./TasteButtons";
import { RemindControl } from "./TeamRemind";

/** The two sides with their team ids, for "every <team> game": from the board, else the fixture list, else the match record. */
function useSides(g: BoardGame, fx: TeamSide[] | null): TeamSide[] {
  const own = g.home?.teamId || g.away?.teamId ? [g.away, g.home].flatMap((t) => (t ? [{ teamId: t.teamId, name: t.name, short: t.short, sport: g.sport, league: g.league }] : [])) : null;
  const [asked, setAsked] = useState<TeamSide[]>([]);
  const need = !own && !fx && !!g.home && !!g.matchId && g.state !== "live";
  useEffect(() => {
    if (!need || !matchInfoAvailable(g.matchId)) return;
    let alive = true;
    void matchDetailCached(g.matchId!).then((d) => {
      if (alive && d && d !== "missing") setAsked(fixtureSides(d.fixture, g.sport));
    });
    return () => {
      alive = false;
    };
  }, [need, g.matchId, g.sport]);
  return own ?? fx ?? asked;
}

function Logo({ src, name }: { src: string | null; name: string }) {
  const [failed, setFailed] = useState(false);
  return src && !failed ? <img className="onnow-logo" src={src} alt="" loading="lazy" onError={() => setFailed(true)} /> : <span className="onnow-logo blank" aria-hidden>{name.slice(0, 2)}</span>;
}

export function GameSheet({ g, surface, onClose }: { g: BoardGame; surface: SportSurface; onClose: () => void }) {
  const nowMs = useNowMs();
  const nowS = nowMs / 1000;
  const box = useRef<HTMLDivElement>(null);
  const { prefs, available: hasPrefs } = usePrefs({ defer: true });
  const fixtures = useFixtures(!!(g.fid || g.matchId));
  const f = fixtures.data?.items.find((x) => (!!g.fid && x.fid === g.fid) || (!!g.matchId && x.matchId === g.matchId)) ?? null;
  const recId = g.recordingId ?? f?.recordingId ?? null;
  const recs = useRecs(false);
  const rec = recId != null ? (recs?.find((r) => String(r.id) === String(recId)) ?? null) : null;
  const pause = recPause(useRecSpace(false));
  const rem = useGameReminder(g, surface);
  const sides = useSides(g, f && f.away && (f.homeId || f.awayId) ? [{ teamId: f.homeId, name: f.home, short: f.homeShort, sport: f.sport, league: f.league }, { teamId: f.awayId, name: f.away, short: f.awayShort, sport: f.sport, league: f.league }] : null);
  const [, tick] = useState(0);
  const [msg, setMsg] = useState<string | null>(null);
  const [recBusy, setRecBusy] = useState(false);
  const [recorded, setRecorded] = useState(false);
  const [gate, setGate] = useState<Gate>(gateStart);
  const [score, setScore] = useState<string | null | undefined>(undefined);
  const [asked, setAsked] = useState(false);

  useEscapeClose(onClose);
  useEffect(() => onMatchInfoAvailability(() => tick((n) => n + 1)), []);
  useEffect(() => {
    void refreshReminders();
    const opener = document.activeElement as HTMLElement | null;
    const key = opener?.dataset?.fkey;
    if (box.current) focusFirst(box.current);
    return () => {
      // Back to the game it came from, wherever its line is now
      const el = opener?.isConnected ? opener : key ? [...document.querySelectorAll<HTMLElement>("[data-fkey]")].find((e) => e.dataset.fkey === key) : null;
      if (el && el !== document.body && !matchMedia("(hover: none) and (pointer: coarse)").matches) el.focus({ preventScroll: true });
    };
  }, []);

  const on = isOn(g, nowS);
  const watch = canWatch(g, nowS);
  const best = g.channels[0];
  const over = nowS >= g.stop && !on;

  // From the start: the person's own recording, else catch-up as the fixture list knows it, else the board's own channel
  const others = (via: string) => g.channels.filter((c) => c.id !== via).map((c) => ({ id: c.id, name: c.name }));
  const t = encodeURIComponent(g.title);
  const s = fromStart(g, nowS);
  const recPath = rec && rec.playable !== false && (rec.state === "done" || rec.state === "recording") ? `${targetPath({ recording: String(rec.id) })}&t=${t}${liveExtrasQuery({ nospoil: true })}` : null;
  const startPath = !on ? null : ((f ? waysForFixture(f, null, nowS).ways.find((w) => w.kind === "catchup")?.path : null) ?? (s ? `${targetPath({ channel: s.channel.id, start: s.start, stop: s.stop })}&t=${t}${liveExtrasQuery({ nospoil: true, matchId: g.matchId, alternates: others(s.channel.id) })}` : null));
  const play = (path: string) => {
    logGame("watch", g, surface);
    go(path);
  };

  const isRecorded = recorded || recId != null;
  const canRecord = !!best && g.state !== "replay" && !isRecorded && !over;
  const record = async () => {
    if (recBusy || !best) return;
    setRecBusy(true);
    logGame("record", g, surface);
    const r = recordAsk(g);
    const a = await scheduleRecording(best.id, r.start, r.own).finally(() => setRecBusy(false));
    setMsg(a.message);
    if (a.ok) {
      setRecorded(true);
      void refreshRecs(true);
      void refreshBoard(true);
    }
  };

  const showScores = spoilersOn(prefs);
  const canScore = on && g.state !== "replay" && !!(g.matchId || f);
  const fetchScore = () => {
    setAsked(true);
    const own = f ? fxScoreText(f) : null;
    if (own || !g.matchId) return setScore(own);
    void matchDetail(g.matchId, true).then((d) => setScore(d && d !== "missing" ? scoreText(d.fixture) : null));
  };
  const reveal = () => {
    const r = gatePress(gate, Date.now());
    setGate(r.gate);
    if (r.revealed) fetchScore();
    else window.setTimeout(() => tick((n) => n + 1), 4100); // the armed label lapses by itself
  };
  useEffect(() => {
    if (showScores && canScore && !asked) fetchScore();
  });
  const armed = gateArmed(gate, Date.now());

  const mute = { title: g.title, league: g.league, sportName: muteSport(g) };
  const canMute = hasPrefs && !!prefs && muteChoices(mute, prefs.sport.muted).length > 0;
  const when = on ? `${clock(g.start * 1000)} to ${clock(g.stop * 1000)}` : dayTime(g.start, nowMs);
  const tag = tagOf(g, nowMs);
  return (
    <div className="livetv-sheet-back" onClick={onClose}>
      <div className="livetv-sheet sb-sheet" role="dialog" aria-label={g.title} ref={box} onClick={(e) => e.stopPropagation()}>
        <SheetClose onClose={onClose} />
        <p className={`iptv-hint sb-when${on && g.state !== "replay" ? " live" : ""}`}>
          {g.yours && <span className="sb-gold">★ </span>}
          {[tag === when ? null : tag, g.stage ?? g.league, when].filter(Boolean).join(" · ")}
        </p>
        <h2 className="sb-sheet-title">
          <Crests g={g} />
          <span>{g.title}</span>
        </h2>
        {g.channels.length ? (
          <ul className="up-chans">
            {g.channels.map((c) => (
              <li key={c.id} className="up-chan">
                <Logo src={logoSrc(c.logo, 96)} name={c.name} />
                <span className="up-chan-name">
                  {c.name} <FailNote id={c.id} lastFail={c.lastFail} />
                </span>
                <SportBadges quality={c.quality} size="sm" />
                {watch && (
                  <button className="btn small" data-nav aria-label={`Watch on ${c.name}`} onClick={() => play(livePath(c.id, c.name, playExtras(g, c.id, nowS)))}>
                    Watch
                  </button>
                )}
              </li>
            ))}
          </ul>
        ) : (
          <p className="iptv-hint">No channel yet.</p>
        )}
        {g.channelsTotal > g.channels.length && <p className="iptv-hint">The best {g.channels.length} of {g.channelsTotal} channels.</p>}
        {asked && <p className="gc-score">{score === undefined ? "Fetching the score…" : (score ?? "No score available")}</p>}
        {msg && (
          <p className="iptv-hint" role="status">
            {msg}
          </p>
        )}
        {canRecord && pause && <RecPauseNote pause={pause} action={getSession()?.isAdmin ? { label: "Free up space", onClick: () => go("/freespace") } : undefined} />}
        <div className="buttons">
          {watch && (
            <button className="btn primary" data-nav data-autofocus onClick={() => watchGame(g, surface)}>
              Watch
            </button>
          )}
          {recPath && (
            <button className="btn" data-nav onClick={() => play(recPath)}>
              Your recording, from the start
            </button>
          )}
          {startPath && (
            <button className="btn" data-nav onClick={() => play(startPath)}>
              From the start
            </button>
          )}
          {rem && !on && !over && g.start > nowS && canRemind(g) && <RemindControl className="btn" thisOn={rem.on} busy={rem.busy} label={g.title} sides={sides} onThis={rem.toggle} />}
          {canRecord && !pause && g.recordable && (
            <button className="btn" data-nav aria-disabled={recBusy || undefined} onClick={() => void record()}>
              {recBusy ? "Recording…" : "Record"}
            </button>
          )}
          {canRecord && pause && (
            <button className="btn" data-nav aria-disabled="true" title={pause.line} onClick={() => flashNote(pause.line)}>
              Record (paused)
            </button>
          )}
          {isRecorded && !recPath && (
            <button className="btn" data-nav onClick={() => go("/recordings")}>
              Recording set · View
            </button>
          )}
          {g.matchId && matchInfoAvailable(g.matchId) && (
            <button
              className="btn"
              data-nav
              onClick={() => {
                logGame("opened", g, surface);
                onClose();
                openMatchInfo(g.matchId!);
              }}
            >
              Match info
            </button>
          )}
          {canScore && !showScores && (
            <button className="btn gc-reveal" data-nav aria-disabled={asked || undefined} onClick={asked ? undefined : reveal}>
              {asked ? "Score shown" : armed ? "Press again to reveal" : "Reveal score"}
            </button>
          )}
          {canMute && (
            <button
              className="btn"
              data-nav
              onClick={() => {
                onClose();
                openSportMenu(mute);
              }}
            >
              Not interested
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
