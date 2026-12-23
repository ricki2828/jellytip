// Live TV guide (#/livetv): opted-in groups as chips, then an EPG grid: channel column (logo, number, name), half-hour
// ruler, now-line, a ~3 h window (2 h on a phone) that steps by an hour. Only the rows on screen are rendered and only
// their guide data is fetched. The programme on now plays; others open a small sheet (catch-up, record). The same sheet is the
// row's menu (menu key / M, long-press, the "⋯" on a mouse, right-click on a programme): Hide this channel for the provider's
// owner (TV 7a58289c), with an 8 s Undo.
import { loginNow, useLoginHealth } from "../../api/loginHealth";
import { cardText, isBlocking } from "../../lib/loginHealth";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { epg, errorText, liveChannels, liveGroups, logoSrc, providers, saveGroupChannels, setFavourite, type Channel, type LiveGroup } from "../../api/iptv";
import { hideTarget, neighbourOf, restoreHidden, UNDO_MS, type HiddenChannel } from "../../lib/hideChannel";
import { chunks, layoutRow, ticks, visibleRows, windowStart, type Prog } from "../../lib/epg";
import { isPre, parsePhase, parseStartsAt } from "../../lib/preGame";
import { SheetClose, useEscapeClose } from "../../components/BackArrow";
import { liveExtrasQuery, targetPath, type LiveExtras, type PlayTarget } from "../../lib/iptvPlay";
import { useIsPhone } from "../../lib/device";
import { OnNowStrip } from "../../components/OnNowStrip";
import { scheduleRecording } from "../../api/recStore";
import { useBoardOn } from "../../api/sportBoard";
import { useUpcoming } from "../../api/upcomingStore";
import { SportBadges } from "../../components/SportBadges";
import { go } from "../../lib/router";
import { backoffMs } from "../../lib/retry";
import { failureMessage } from "../../lib/loadError";
import { LoadError } from "../../components/LoadError";
import "./iptv.css";

const ROW_H = 56;
const GROUP_KEY = "jellytip.livetv.group";
const MAX_CHANNELS = 2000;
const EPG_CHUNK = 100;
const LONG_PRESS_MS = 500;

const clock = (t: number) => new Date(t * 1000).toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
/** Compact time for programme blocks: no AM/PM. */
const short = (t: number) => clock(t).replace(/\s?[ap]\.?m\.?$/i, "");
const nowSec = () => Math.floor(Date.now() / 1000);

/** The name without the "UK: " / "NZ | " in front, which would fill the narrow phone column. */
const plainName = (name: string) => name.replace(/^[A-Z]{2,3}\s*[|:-]\s*/, "") || name;

/** Companion-proxied logo; initials when there is none or it fails (404 = no image at the panel). */
function ChannelLogo({ ch }: { ch: Channel }) {
  const src = logoSrc(ch.logo, 96);
  const [failed, setFailed] = useState(false);
  if (!src || failed) return <span className="livetv-logo-blank">{plainName(ch.name).slice(0, 2)}</span>;
  return <img src={src} alt="" loading="lazy" decoding="async" onError={() => setFailed(true)} />;
}

interface Sheet {
  ch: Channel;
  /** null = the channel's menu (no programme picked). */
  prog: Prog | null;
}

export function LiveTv() {
  const login = useLoginHealth();
  const phone = useIsPhone();
  const hours = phone ? 2 : 3;
  const chanW = phone ? 96 : 220;
  const [groups, setGroups] = useState<LiveGroup[] | null>(null);
  const [group, setGroup] = useState<string | null>(() => localStorage.getItem(GROUP_KEY));
  const [channels, setChannels] = useState<Channel[] | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [now, setNow] = useState(nowSec);
  const [from, setFrom] = useState(() => windowStart(nowSec()));
  const to = from + hours * 3600;
  const [guide, setGuide] = useState<Record<string, Prog[]>>({});
  const asked = useRef<Set<string>>(new Set());
  const scroller = useRef<HTMLDivElement>(null);
  const [range, setRange] = useState<[number, number]>([0, 20]);
  const [width, setWidth] = useState(0);
  const [sheet, setSheet] = useState<Sheet | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const [toastView, setToastView] = useState(false);
  const boardOn = useBoardOn();
  const upcoming = (useUpcoming(false)?.length ?? 0) > 0;
  // Hide this channel (owner only): the providers this person owns (null = not known yet), the channel just hidden (its Undo)
  const [owned, setOwned] = useState<ReadonlySet<string> | null>(null);
  const [hidden, setHidden] = useState<HiddenChannel<Channel> | null>(null);
  const [focusChan, setFocusChan] = useState<string | null>(null);
  const alive = useRef(true);
  const groupRef = useRef(group);
  groupRef.current = group;
  const channelsRef = useRef(channels);
  channelsRef.current = channels;
  const shownGroup = useRef<string | null>(null);
  const hideBusy = useRef(false);
  const afterHide = useRef<string | null>(null);
  const sheetFrom = useRef<HTMLElement | null>(null);
  const ownedAsk = useRef(false);
  const loadOwned = useCallback(() => {
    if (ownedAsk.current) return;
    ownedAsk.current = true;
    void providers()
      .then((a) => {
        if (alive.current && a.status === 200 && a.data) setOwned(new Set(a.data.providers.filter((p) => p.owner).map((p) => String(p.id))));
      })
      .catch(() => undefined) // a rejected call must not leave the guard set: Try again would go dead
      .finally(() => (ownedAsk.current = false));
  }, []);
  const [loginCheck, setLoginCheck] = useState<string | null>(null);
  /** Try again on the login card: look once more, and say what came of it (an unchanged answer is still an answer). */
  const checkLogin = useCallback(() => {
    const before = JSON.stringify(loginNow());
    setLoginCheck("Checking…");
    void providers()
      .then((a) => {
        if (!alive.current) return;
        if (a.status !== 200) return setLoginCheck("Couldn't check just now. Try again in a moment.");
        setLoginCheck(JSON.stringify(loginNow()) === before ? "Checked just now. Nothing has changed." : null);
      })
      .catch(() => alive.current && setLoginCheck("Couldn't check just now. Try again in a moment."));
  }, []);
  useEffect(() => {
    alive.current = true;
    loadOwned();
    return () => {
      alive.current = false;
    };
  }, [loadOwned]);

  // ---- data ----
  // A failed load keeps whatever guide is on screen and asks again by itself (5 s doubling to 5 min while mounted)
  const [gTick, setGTick] = useState(0);
  const [cTick, setCTick] = useState(0);
  const fails = useRef(0);
  const retryTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const retryPending = useRef(false);
  const bad = useRef({ groups: false, channels: false });
  /** Ask again for only what failed. */
  const retryBad = useCallback(() => {
    retryPending.current = false;
    if (bad.current.groups) setGTick((n) => n + 1);
    if (bad.current.channels) setCTick((n) => n + 1);
  }, []);
  const [errInfo, setErrInfo] = useState<{ status: number; retryAt: number }>({ status: 0, retryAt: 0 });
  const failed = useCallback(
    (what: "groups" | "channels", text: string, status = 0) => {
      bad.current[what] = true;
      setErr(text);
      if (retryPending.current) return; // two failures in one round: one timer, one step of backoff
      retryPending.current = true;
      const wait = backoffMs(++fails.current);
      setErrInfo({ status, retryAt: Date.now() + wait });
      retryTimer.current = setTimeout(retryBad, wait);
    },
    [retryBad],
  );
  const loaded = useCallback((what: "groups" | "channels") => {
    bad.current[what] = false;
    if (bad.current.groups || bad.current.channels) return; // the other one is still failing: keep the message and the backoff
    fails.current = 0;
    setErr(null);
  }, []);
  useEffect(() => () => clearTimeout(retryTimer.current), []);
  const tryAgain = () => {
    clearTimeout(retryTimer.current);
    retryBad();
  };
  useEffect(() => {
    let live = true;
    liveGroups().then((a) => {
      if (!live) return;
      if (a.status !== 200 || !a.data) return failed("groups", errorText(a), a.status);
      loaded("groups");
      // "Guide" (the server's default view) always stays; other groups only with channels in them
      const gs = a.data.groups.filter((g) => g.default || g.hidden || (g.count ?? 0) > 0);
      setGroups(gs.some((g) => !g.default) ? gs : []);
      const def = a.data.defaultGroup ?? gs.find((g) => g.default)?.id;
      setGroup((cur) => (cur && gs.some((g) => g.id === cur) ? cur : def ?? gs[0]?.id ?? null));
    });
    return () => {
      live = false;
    };
  }, [gTick, failed, loaded]);

  useEffect(() => {
    if (!group) return;
    setHidden((h) => (h && h.group !== group ? null : h));
    localStorage.setItem(GROUP_KEY, group);
    let alive = true;
    if (shownGroup.current !== group) {
      // a different group starts clean; a retry of the same one keeps the guide that is already showing
      shownGroup.current = group;
      setChannels(null);
      setGuide({});
      asked.current = new Set();
      scroller.current?.scrollTo(0, 0);
    }
    (async () => {
      const all: Channel[] = [];
      for (let off = 0; off < MAX_CHANNELS; off += 500) {
        const a = await liveChannels(group, off, 500);
        if (!alive) return;
        if (a.status !== 200 || !a.data) return failed("channels", errorText(a), a.status);
        all.push(...a.data.channels);
        if (all.length >= a.data.total || a.data.channels.length === 0) break;
      }
      loaded("channels");
      setChannels(all);
    })();
    return () => {
      alive = false;
    };
  }, [group, cTick, failed, loaded]);

  // A new window needs new guide data
  useEffect(() => {
    setGuide({});
    asked.current = new Set();
  }, [from, hours]);

  // Guide for the rows on screen (plus overscan), in chunks the server accepts
  useEffect(() => {
    if (!channels) return;
    const want = channels.slice(range[0], range[1]).map((c) => c.id).filter((id) => !asked.current.has(id));
    if (!want.length) return;
    const t = setTimeout(() => {
      want.forEach((id) => asked.current.add(id));
      for (const part of chunks(want, EPG_CHUNK))
        epg(part, from, to).then((a) => {
          if (a.status === 200 && a.data && a.data.from === from) setGuide((g) => ({ ...g, ...a.data!.channels }));
          else part.forEach((id) => asked.current.delete(id));
        });
    }, 120);
    return () => clearTimeout(t);
  }, [channels, range, from, to]);

  // ---- layout ----
  const scrollRaf = useRef<number | null>(null);
  const updateRange = useCallback(() => {
    const el = scroller.current;
    if (!el || !channels) return;
    const r = visibleRows(Math.max(0, el.scrollTop - ROW_H), el.clientHeight, ROW_H, channels.length);
    setRange((cur) => (cur[0] === r[0] && cur[1] === r[1] ? cur : r));
  }, [channels]);
  const onScroll = useCallback(() => {
    if (scrollRaf.current !== null) return;
    scrollRaf.current = requestAnimationFrame(() => {
      scrollRaf.current = null;
      updateRange();
    });
  }, [updateRange]);
  useEffect(() => {
    updateRange();
    return () => {
      if (scrollRaf.current !== null) {
        cancelAnimationFrame(scrollRaf.current);
        scrollRaf.current = null;
      }
    };
  }, [updateRange]);
  useEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const ro = new ResizeObserver(() => {
      setWidth(el.clientWidth);
      updateRange();
    });
    ro.observe(el);
    return () => ro.disconnect();
  }, [updateRange, channels !== null]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    const t = setInterval(() => setNow(nowSec()), 30_000);
    return () => clearInterval(t);
  }, []);

  const trackW = Math.max(300, width - chanW);
  const pps = trackW / (to - from);
  const rows = useMemo(() => (channels ?? []).slice(range[0], range[1]), [channels, range]);

  // ---- actions ----
  const playChannel = (ch: Channel, t: Partial<PlayTarget> = {}, label = ch.name, x?: LiveExtras) => go(`${targetPath({ channel: ch.id, ...t })}&t=${encodeURIComponent(label)}${liveExtrasQuery(x)}`);
  // Kick-off (catch-up) and pre-game (real start still ahead) travel with the play link
  const liveExtrasOf = (p: Prog): LiveExtras => {
    const at = parseStartsAt(p.startsAt);
    const pre = isPre(at, Date.now() / 1000, parsePhase(p.phase));
    return { kickoff: p.startOver && !pre ? { start: p.start, stop: p.stop } : null, startsAt: pre ? at : null };
  };
  const open = (ch: Channel, p: Prog, el?: HTMLElement) => {
    if (p.start <= now && now < p.stop) playChannel(ch, {}, ch.name, liveExtrasOf(p));
    else openSheet(ch, p, el);
  };
  const openSheet = (ch: Channel, prog: Prog | null, el?: HTMLElement | null) => {
    sheetFrom.current = el ?? (document.activeElement as HTMLElement | null);
    if (!owned) loadOwned();
    setSheet({ ch, prog });
  };
  // Dismissed (Escape, Close, outside): back to where it was opened from
  const closeSheet = useCallback(() => {
    setSheet(null);
    const el = sheetFrom.current;
    sheetFrom.current = null;
    if (el?.isConnected) el.focus({ preventScroll: true });
  }, []);
  const [recBusy, setRecBusy] = useState(false);
  const record = async (s: Sheet) => {
    if (!s.prog || recBusy) return;
    setRecBusy(true);
    const a = await scheduleRecording(s.ch.id, s.prog.start).finally(() => setRecBusy(false));
    closeSheet();
    const ok = a.ok;
    setToast(a.message);
    setToastView(ok);
    window.setTimeout(() => setToast(null), 7000);
  };
  const fav = async (ch: Channel) => {
    const a = await setFavourite(ch.id, !ch.favourite);
    if (a.status === 200) setChannels((cs) => cs?.map((c) => (c.id === ch.id ? { ...c, favourite: !c.favourite } : c)) ?? null);
  };

  useEscapeClose(closeSheet, !!sheet);

  // ---- Hide this channel ----
  const flash = (msg: string) => {
    setToast(msg);
    setToastView(false);
    window.setTimeout(() => setToast((t) => (t === msg ? null : t)), 7000);
  };
  const hide = async (ch: Channel) => {
    const t = hideTarget(ch, owned);
    if (!t || hideBusy.current) return;
    hideBusy.current = true;
    const g = group;
    setSheet(null);
    sheetFrom.current = null;
    setFocusChan(ch.id); // while the server answers, focus waits on the row (never on nothing)
    const err = await saveGroupChannels(t.pid, t.cat, { hide: { [t.sid]: true } });
    hideBusy.current = false;
    // Left the guide meanwhile: hidden on the server, no Undo
    if (!alive.current) return;
    if (err) {
      flash(`Couldn't hide ${ch.name} (${err}).`);
      setFocusChan(ch.id); // a failed hide keeps the row, and focus on it
      return;
    }
    // Another group meanwhile: its load leaves it out; no Undo (focus that was left on the old row goes to the group chip)
    if (groupRef.current !== g) {
      const a = document.activeElement;
      if (!a || a === document.body) document.querySelector<HTMLElement>(".livetv-groups .chip.on")?.focus({ preventScroll: true });
      return;
    }
    const list = channelsRef.current ?? [];
    const idx = list.findIndex((c) => c.id === ch.id);
    afterHide.current = neighbourOf(list.map((c) => c.id), ch.id);
    setChannels(list.filter((c) => c.id !== ch.id));
    setHidden({ ch, index: idx < 0 ? list.length : idx, group: g });
  };
  /** The Undo toast went (timeout, an arrow, Escape): focus to the neighbouring row, else the selected group chip. */
  const leaveUndo = (h: HiddenChannel<Channel>) => {
    setHidden((cur) => (cur === h ? null : cur));
    // Only focus that is the toast's (or lost): he may be in another row's menu by now
    const a = document.activeElement;
    if (a && a !== document.body && !a.closest(".livetv-undo")) return;
    if (afterHide.current) setFocusChan(afterHide.current);
    else document.querySelector<HTMLElement>(".livetv-groups .chip.on")?.focus({ preventScroll: true });
  };
  const undo = async (h: HiddenChannel<Channel>) => {
    leaveUndo(h); // focus goes to the neighbour now, to the restored row once the server agreed
    const t = hideTarget(h.ch, owned);
    if (!t) return;
    const err = await saveGroupChannels(t.pid, t.cat, { hide: { [t.sid]: false } });
    if (!alive.current) return;
    if (err) return flash(`Couldn't bring back ${h.ch.name}. Show it again in Settings → Live TV / IPTV.`);
    // Only into the group it came from (another group's load shows it again anyway)
    if (groupRef.current !== h.group) return;
    setChannels((cs) => (cs ? restoreHidden(cs, h) : cs));
    setFocusChan(h.ch.id);
    flash(`${h.ch.name} is back in the guide.`);
  };
  useEffect(() => {
    if (!hidden) return;
    const h = hidden;
    document.querySelector<HTMLElement>(".livetv-undo button")?.focus({ preventScroll: true });
    const t = window.setTimeout(() => leaveUndo(h), UNDO_MS);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [hidden]);
  // Focus a row once it is on screen (after a hide: the neighbour; after Undo: the restored row)
  useEffect(() => {
    if (!focusChan) return;
    const el = document.querySelector<HTMLElement>(`.livetv-chan[data-chan="${CSS.escape(focusChan)}"]`);
    if (el) {
      el.focus({ preventScroll: true });
      setFocusChan(null);
      return;
    }
    // Not on screen (scrolled away): don't take focus later out of the blue
    const t = window.setTimeout(() => setFocusChan(null), 1500);
    return () => window.clearTimeout(t);
  }, [focusChan, channels, range]);

  // ---- The row's menu: menu key / M, long-press (touch), right-click on a programme ----
  const press = useRef<{ timer: number; x: number; y: number } | null>(null);
  const pressFired = useRef(false);
  const clearPress = () => {
    if (press.current) window.clearTimeout(press.current.timer);
    press.current = null;
  };
  const progOf = (ch: Channel, target: EventTarget | null): Prog | null => {
    const at = (target as HTMLElement | null)?.closest<HTMLElement>("[data-prog-start]")?.dataset.progStart;
    return at ? guide[ch.id]?.find((p) => String(p.start) === at) ?? null : null;
  };
  const rowMenu = (ch: Channel) => ({
    onKeyDownCapture: (e: React.KeyboardEvent) => {
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      if (e.key === "ContextMenu" || (e.key === "F10" && e.shiftKey) || e.key === "m" || e.key === "M") {
        e.preventDefault();
        e.stopPropagation();
        openSheet(ch, progOf(ch, e.target), e.target as HTMLElement);
      }
    },
    onPointerDownCapture: (e: React.PointerEvent) => {
      if (e.pointerType !== "touch") return;
      pressFired.current = false;
      clearPress();
      const el = e.target as HTMLElement;
      press.current = {
        x: e.clientX,
        y: e.clientY,
        timer: window.setTimeout(() => {
          press.current = null;
          pressFired.current = true;
          openSheet(ch, progOf(ch, el), el.closest<HTMLElement>("[data-nav]"));
        }, LONG_PRESS_MS),
      };
    },
    onPointerMove: (e: React.PointerEvent) => {
      if (press.current && Math.hypot(e.clientX - press.current.x, e.clientY - press.current.y) > 10) clearPress();
    },
    onPointerUp: clearPress,
    onPointerCancel: clearPress,
    // A long-press must not also play
    onClickCapture: (e: React.MouseEvent) => {
      if (pressFired.current) {
        pressFired.current = false;
        e.preventDefault();
        e.stopPropagation();
      }
    },
    // Touch: the long-press above is the menu (no browser menu, no favourite toggle); a mouse on a programme opens the menu
    onContextMenuCapture: (e: React.MouseEvent) => {
      const touch = pressFired.current || press.current != null || matchMedia("(hover: none) and (pointer: coarse)").matches;
      const prog = progOf(ch, e.target);
      if (!touch && !prog) return; // right-click on the channel: favourite, as before
      e.preventDefault();
      e.stopPropagation();
      if (!touch) openSheet(ch, prog, (e.target as HTMLElement).closest<HTMLElement>("[data-nav]"));
    },
  });
  const nowX = (now - from) * pps;
  const empty = groups && groups.length === 0;

  return (
    <div className="livetv">
      <div className="livetv-head">
        <div className="page-head">
          <h1 className="page-title">Live TV</h1>
        </div>
        <div className="livetv-window">
          {upcoming && (
            <button className="btn small" data-nav onClick={() => go("/upcoming")}>
              {boardOn ? "Sport" : "Upcoming sport"}
            </button>
          )}
          <button className="btn small" data-nav onClick={() => setFrom((f) => f - 3600)} aria-label="Earlier">
            ‹
          </button>
          <button className="btn small" data-nav onClick={() => setFrom(windowStart(nowSec()))}>
            Now
          </button>
          <button className="btn small" data-nav onClick={() => setFrom((f) => f + 3600)} aria-label="Later">
            ›
          </button>
        </div>
      </div>
      {isBlocking(login) && (
        <LoadError inline title={cardText(login, owned != null && owned.size === 0).title} message={cardText(login, owned != null && owned.size === 0).message} onRetry={checkLogin}>
          {loginCheck && <p className="muted" role="status">{loginCheck}</p>}
        </LoadError>
      )}
      <OnNowStrip title="On now" />
      {groups && groups.length > 1 && (
        <div className="chips livetv-groups" role="tablist" aria-label="Channel groups">
          {groups.map((g) => (
            <button key={g.id} className={`chip${g.id === group ? " on" : ""}`} data-nav role="tab" aria-selected={g.id === group} onClick={() => setGroup(g.id)}>
              {g.name}
              {g.count != null && !g.default && <span className="livetv-count">{g.count}</span>}
            </button>
          ))}
        </div>
      )}
      {err && !channels && !isBlocking(login) && <LoadError title="Couldn't load the guide" message={failureMessage(errInfo.status)} retryAt={errInfo.retryAt} onRetry={tryAgain} />}
      {err && channels && (
        <p className="iptv-err iptv-pad">
          {failureMessage(errInfo.status)} Showing the last guide.{" "}
          <button className="btn small" data-nav onClick={tryAgain}>
            Try again
          </button>
        </p>
      )}
      {empty && (
        <p className="iptv-hint iptv-pad">
          No channels picked yet. <a href="#/iptv">Pick channel groups in Settings → Live TV / IPTV</a>.
        </p>
      )}
      {(!err || channels) && !empty && (
        <div className="livetv-grid" ref={scroller} onScroll={onScroll} style={{ ["--chan-w" as string]: `${chanW}px`, ["--row-h" as string]: `${ROW_H}px` }}>
          <div className="livetv-ruler" style={{ width: chanW + trackW }}>
            <div className="livetv-corner">{new Date(from * 1000).toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short" })}</div>
            <div className="livetv-ticks" style={{ width: trackW }}>
              {ticks(from, to).map((t) => (
                <span key={t} style={{ left: (t - from) * pps }}>
                  {clock(t)}
                </span>
              ))}
              {nowX >= 0 && nowX <= trackW && <span className="livetv-now-cap" style={{ left: nowX }} aria-hidden />}
            </div>
          </div>
          {channels === null && <p className="iptv-hint iptv-pad">Loading channels…</p>}
          {channels && (
            <div className="livetv-body" style={{ height: channels.length * ROW_H, width: chanW + trackW }}>
              {nowX >= 0 && nowX <= trackW && <div className="livetv-now" style={{ left: chanW + nowX }} aria-hidden />}
              {rows.map((ch, i) => {
                const idx = range[0] + i;
                const progs = guide[ch.id];
                const blocks = progs ? layoutRow(progs, from, to, pps, now) : [];
                return (
                  <div key={ch.id} className="livetv-row" style={{ transform: `translate3d(0, ${idx * ROW_H}px, 0)` }} {...rowMenu(ch)}>
                    <button className="livetv-chan" data-nav data-chan={ch.id} onClick={() => playChannel(ch)} onContextMenu={(e) => (e.preventDefault(), void fav(ch))} title={`${ch.name} · play`}>
                      <ChannelLogo ch={ch} />
                      {/* Phone: the name, not the quality; logos alone do not say which channel it is */}
                      {phone && <span className="livetv-chan-small">{plainName(ch.name)}</span>}
                      {!phone && (
                        <span className="livetv-chan-text">
                          {ch.num != null && <span className="livetv-num">{ch.num}</span>}
                          <span className="livetv-chan-name">
                            {ch.match && (ch.match.team || ch.match.league) && <span className="sport-star" title={`Your ${ch.match.team ? "team" : "league"}: ${ch.match.team ?? ch.match.league}`}>★ </span>}
                            {ch.name}
                          </span>
                          <SportBadges quality={ch.quality} size="sm" />
                        </span>
                      )}
                      {ch.favourite && <span className="livetv-fav" aria-label="favourite">★</span>}
                    </button>
                    {/* Mouse: the row's menu. Not a spatial-nav stop (the menu key / M opens it from the keyboard) */}
                    {!phone && (
                      <button className="livetv-more" tabIndex={-1} aria-label={`More options for ${ch.name}`} aria-haspopup="dialog" title="More options" onClick={(e) => openSheet(ch, null, e.currentTarget.previousElementSibling as HTMLElement | null)}>
                        ⋯
                      </button>
                    )}
                    <div className="livetv-track" style={{ width: trackW }}>
                      {progs && blocks.length === 0 && <span className="livetv-noguide">{ch.guideNote ?? (ch.event ? "Event feed, live when on" : "No guide")}</span>}
                      {!progs && <span className="livetv-loading" />}
                      {blocks.map((b) => {
                        const badged = b.width > 70 && (b.prog.kind === "live" || b.prog.kind === "replay" || b.prog.kind === "highlights");
                        const timed = b.width > (badged ? 140 : 90); // the whole time or none: half a time reads as another one
                        return (
                        <button
                          key={b.prog.start}
                          className={`livetv-prog${b.live ? " live" : ""}${b.past ? " past" : ""}${b.clipped ? " clipped" : ""}`}
                          style={{ left: b.left, width: b.width }}
                          data-nav
                          data-prog-start={b.prog.start}
                          onClick={(e) => open(ch, b.prog, e.currentTarget)}
                          title={`${b.prog.title} · ${clock(b.prog.start)}–${clock(b.prog.stop)}`}
                        >
                          <span className="livetv-prog-title">{b.prog.title}</span>
                          {/* One line under the title: the row has room for two lines, a third cut the title in half */}
                          {(badged || timed) && (
                            <span className="livetv-prog-sub">
                              {badged && (
                                <span className="livetv-prog-badges">
                                  <SportBadges kind={b.prog.kind} sport={b.prog.sport} size="sm" />
                                </span>
                              )}
                              {timed && (
                                <span className="livetv-prog-time">
                                  {short(b.prog.start)}–{short(b.prog.stop)}
                                  {b.prog.catchup ? " · catch-up" : ""}
                                </span>
                              )}
                            </span>
                          )}
                        </button>
                        );
                      })}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      )}
      {sheet && (
        <div className="livetv-sheet-back" onClick={closeSheet}>
          <div className="livetv-sheet" role="dialog" aria-label={sheet.prog?.title ?? sheet.ch.name} onClick={(e) => e.stopPropagation()}>
            <SheetClose onClose={closeSheet} />
            {sheet.prog ? (
              <>
                <p className="iptv-hint">
                  {sheet.ch.name} · {new Date(sheet.prog.start * 1000).toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short" })} {clock(sheet.prog.start)}–{clock(sheet.prog.stop)}
                </p>
                <h2>{sheet.prog.title}</h2>
                {sheet.prog.desc && <p className="livetv-desc">{sheet.prog.desc}</p>}
              </>
            ) : (
              <h2>{sheet.ch.name}</h2>
            )}
            <div className="buttons">
              {sheet.prog && sheet.prog.catchup && sheet.prog.stop <= now && (
                <button className="btn primary" data-nav data-autofocus onClick={() => playChannel(sheet.ch, { start: sheet.prog!.start, stop: sheet.prog!.stop }, sheet.prog!.title)}>
                  Watch (catch-up)
                </button>
              )}
              {sheet.prog && sheet.prog.start > now && (
                <button className="btn primary" data-nav data-autofocus aria-disabled={recBusy || undefined} onClick={() => void record(sheet)}>
                  {recBusy ? "Recording…" : "Record"}
                </button>
              )}
              <button className="btn" data-nav data-autofocus={!sheet.prog || (sheet.prog.start <= now && !(sheet.prog.catchup && sheet.prog.stop <= now)) || undefined} onClick={() => playChannel(sheet.ch, {}, sheet.ch.name, sheet.prog && sheet.prog.start <= now && now < sheet.prog.stop ? liveExtrasOf(sheet.prog) : undefined)}>
                Watch {sheet.ch.name} now
              </button>
              {!sheet.prog && (
                <button className="btn" data-nav onClick={() => (void fav(sheet.ch), closeSheet())}>
                  {sheet.ch.favourite ? "Remove from favourites" : "Add to favourites"}
                </button>
              )}
              {/* Owner only: hides it in the provider for everyone on it (Undo for 8 s, or show it again in Settings) */}
              {hideTarget(sheet.ch, owned) && (
                <button className="btn" data-nav onClick={() => void hide(sheet.ch)}>
                  Hide this channel
                </button>
              )}
              <button className="btn" data-nav onClick={closeSheet}>
                Close
              </button>
            </div>
          </div>
        </div>
      )}
      {hidden && (
        <p className="livetv-toast livetv-undo" role="status">
          <span className="livetv-undo-text">Hid {hidden.ch.name} from the guide (for everyone on this provider)</span>
          <button
            data-nav
            onClick={() => void undo(hidden)}
            onKeyDown={(e) => {
              // An arrow or Back: back to the guide on the neighbouring row (never also leaving the page)
              if (["Escape", "Backspace", "ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight"].includes(e.key)) {
                e.preventDefault();
                e.stopPropagation();
                leaveUndo(hidden);
              }
            }}
          >
            Undo
          </button>
        </p>
      )}
      {toast && (
        <p className="livetv-toast" role="status">
          {toast}
          {toastView && (
            <button data-nav onClick={() => go("/recordings")}>
              View
            </button>
          )}
        </p>
      )}
    </div>
  );
}
