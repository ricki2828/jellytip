// The sport board's pieces, shared by the Home row and the Sport page (screens/iptv/SportPage): a game's crests, card, line and
// button, and the rule that nothing changes place under a finger or a keyboard focus. Words and order: lib/sportBoard.ts.
import { feedName } from "../lib/channelName";
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from "react";
import { logoSrc } from "../api/iptv";
import { addReminder, removeReminder, useReminders } from "../api/reminderStore";
import { boardAge, refreshBoard, useBoardView, useNowMs } from "../api/sportBoard";
import { logSportAt, useSportShown, type SportPlace } from "../api/sportEvents";
import { livePath } from "../lib/iptvPlay";
import { findReminder } from "../lib/reminders";
import { go } from "../lib/router";
import { actOf, boardEmpty, canWatch, emptyText, freshness, fromStartPath, initials, isFull, isOn, liveCount, muteSport, playExtras, resolve, rowKeys, sameSlots, shortTitle, shouldHold, sidesOf, subLine, tagOf, teamLabel, toUpEvent, type Board, type BoardGame, type BoardTeam, type Slot } from "../lib/sportBoard";
import type { SportSurface } from "../lib/sportEvents";
import { pickPlayable, skippedNote } from "../lib/streamFail";
import { JtIcon } from "../kit/JtIcon.tsx";
import { GameSheet } from "./GameSheet";
import { MuteButton } from "./SportMute";
import { flashNote } from "./TasteButtons";
import "../screens/iptv/iptv.css";
import "./sportBoard.css";

/** Crest hosts the page's CSP allows (public CDNs); anything else must be a companion-proxied path. */
const CDN = /^https:\/\/(a\.espncdn\.com|[a-z0-9-]+\.thesportsdb\.com)\//i;

/** A team's badge, or its initials on its colour when there is no picture (or it fails to load). */
export function Crest({ team, label }: { team: Pick<BoardTeam, "logo" | "color"> | null; label: string }) {
  const [failed, setFailed] = useState<string | null>(null);
  const logo = team?.logo ?? null;
  const src = logo && failed !== logo ? (CDN.test(logo) ? logo : logoSrc(logo, 96)) : null;
  if (src) return <img className="sb-crest" src={src} width={26} height={26} alt="" loading="lazy" decoding="async" onError={() => setFailed(logo)} />;
  return (
    <span className="sb-crest blank" style={team?.color ? { background: team.color } : undefined} aria-hidden>
      {initials(label)}
    </span>
  );
}

/** Two crests in the title's order; a sideless event shows its league's initials. */
export function Crests({ g }: { g: BoardGame }) {
  const s = sidesOf(g);
  return (
    <span className="sb-pair" aria-hidden>
      {s ? s.map((t, i) => <Crest key={i} team={t} label={teamLabel(t, g.leagueKey)} />) : <Crest team={null} label={g.league ?? g.sport ?? g.title} />}
    </span>
  );
}

/** The photo that shows which sport it is. Nothing when there is none or it fails to load: the card or line is then as it was. */
function usePhoto(art: string | null, size: 192 | 480) {
  const [failed, setFailed] = useState<string | null>(null);
  const src = art && failed !== art ? logoSrc(art, size) : null;
  return src ? <img className="sb-photo" src={src} alt="" loading="lazy" decoding="async" onError={() => setFailed(art)} /> : null;
}

/** The picture at the start of a line of the page; a line without one keeps the same width, so the titles stay in line. */
/** True from the first time on: one answer without photos must not change the height of every card. */
export function useOnce(now: boolean): boolean {
  const [was, setWas] = useState(now);
  if (now && !was) setWas(true);
  return was || now;
}
export function LinePhoto({ art, children }: { art: string | null; children?: ReactNode }) {
  const photo = usePhoto(art, 192);
  return (
    <span className="sb-thumb" aria-hidden>
      {photo ?? children ?? <JtIcon name="live" size={22} />}
    </span>
  );
}

// ---------- doing things ----------
/** Sport events for the ranker, as Game Centre and the Home hero send them; only games with a fixture id count. */
const placeOf = (g: BoardGame, surface: SportSurface, pos?: number): SportPlace | null => (g.fid && !g.gone ? { fid: g.fid, surface, section: isFull(g) ? "finished" : g.state === "live" ? "live" : g.yours ? "yours" : "big", pos } : null);
export const logGame = (type: "watch" | "remind" | "record" | "opened", g: BoardGame, surface: SportSurface) => {
  const p = placeOf(g, surface);
  if (p) logSportAt(type, p);
};

/** Play the best channel, passing over one that failed earlier; the same link today's tiles make, with the match and the other channels. */
export function watchGame(g: BoardGame, surface: SportSurface): void {
  const nowS = Date.now() / 1000;
  const best = g.channels[0];
  if (!best) return;
  if (isFull(g)) {
    const path = fromStartPath(g, nowS);
    if (!path) return;
    logGame("watch", g, surface);
    return go(path);
  }
  const p = pickPlayable(best, g.channels, nowS);
  if (p.skipped) flashNote(skippedNote(feedName(p.skipped)));
  logGame("watch", g, surface);
  go(livePath(p.chosen.id, p.chosen.name, playExtras(g, p.chosen.id, nowS)));
}

/** The person's reminder for a game, and its switch. Null when the server has no reminders. */
export function useGameReminder(g: BoardGame, surface: SportSurface): { on: boolean; busy: boolean; toggle: () => Promise<void> } | null {
  const { items, available } = useReminders();
  const [busy, setBusy] = useState(false);
  const flying = useRef(false);
  const mine = items ? (findReminder(items, { key: g.eventKey, fid: g.fid, matchId: g.matchId }) ?? items.find((r) => g.reminderId != null && String(r.id) === String(g.reminderId)) ?? null) : null;
  const id = items ? (mine?.id ?? null) : g.reminderId;
  const toggle = async () => {
    if (flying.current) return; // a second press while the first is on its way
    flying.current = true;
    setBusy(true);
    if (id == null) logGame("remind", g, surface);
    let msg: string | null;
    try {
      msg = (id != null ? await removeReminder(id) : await addReminder(toUpEvent(g), { fid: g.fid, matchId: g.matchId })) ?? (id != null ? "Reminder removed." : "We'll remind you before it starts.");
    } catch {
      msg = "Couldn't save the reminder. Try again.";
    }
    flying.current = false;
    setBusy(false);
    flashNote(msg);
  };
  return available ? { on: id != null, busy, toggle } : null;
}

// ---------- holding still ----------
/**
 * `want` as it may be shown now: the order on screen stays while a finger, a moving mouse or a keyboard focus is in it (lib shouldHold),
 * and changes as soon as they leave. The words on each game keep following the clock and the newest answer meanwhile. When the
 * order does change, a focused control keeps the focus wherever its game goes.
 */
export function useHeldSlots(root: RefObject<HTMLElement | null>, want: Slot[], sheet: boolean): Slot[] {
  const [shown, setShown] = useState(want);
  const touch = useRef({ down: false, at: 0, key: Date.now() });
  const focusKey = useRef<string | null>(null);
  const latest = useRef(want);
  latest.current = want;
  const same = sameSlots(shown, want);

  const settle = useCallback(() => {
    const el = root.current;
    const act = document.activeElement as HTMLElement | null;
    const inside = !!el && !!act && act !== document.body && el.contains(act);
    const hold = !!el && shouldHold({ sheet, keyFocus: inside && act!.matches(":focus-visible"), pointerDown: touch.current.down, lastTouch: touch.current.at, lastKey: touch.current.key, now: Date.now() });
    if (hold) return false;
    focusKey.current = inside ? (act!.dataset.fkey ?? null) : null;
    setShown(latest.current);
    return true;
  }, [root, sheet]);

  useLayoutEffect(() => {
    if (same) return;
    // Nothing shown yet: there is nothing to hold
    if (!shown.some((s) => s.keys.length)) return setShown(latest.current);
    if (settle()) return;
    const t = window.setInterval(settle, 400);
    return () => window.clearInterval(t);
  }, [same, settle, shown]);

  useLayoutEffect(() => {
    const k = focusKey.current;
    focusKey.current = null;
    if (!k || (document.activeElement && document.activeElement !== document.body)) return;
    [...(root.current?.querySelectorAll<HTMLElement>("[data-fkey]") ?? [])].find((e) => e.dataset.fkey === k)?.focus({ preventScroll: true });
  }, [root, shown]);

  useEffect(() => {
    const t = touch.current;
    const within = (e: Event) => !!root.current && e.target instanceof Node && root.current.contains(e.target);
    const down = (e: PointerEvent) => {
      if (within(e)) (t.down = true), (t.at = Date.now());
    };
    const up = () => {
      if (t.down) (t.down = false), (t.at = Date.now());
    };
    const move = (e: Event) => {
      if (within(e)) t.at = Date.now();
    };
    // A touch scroll that glides on after the finger lifted keeps counting; any other scroll (the page's own) does not
    const scroll = () => {
      if (Date.now() - t.at < 1000) t.at = Date.now();
    };
    const key = () => (t.key = Date.now());
    const o = { capture: true, passive: true } as const;
    window.addEventListener("pointerdown", down, o);
    window.addEventListener("pointermove", move, o);
    window.addEventListener("pointerup", up, o);
    window.addEventListener("pointercancel", up, o); // the browser took the gesture over as a scroll: touchmove goes on
    window.addEventListener("touchmove", move, o);
    window.addEventListener("scroll", scroll, o);
    window.addEventListener("keydown", key, o);
    return () => {
      window.removeEventListener("pointerdown", down, o);
      window.removeEventListener("pointermove", move, o);
      window.removeEventListener("pointerup", up, o);
      window.removeEventListener("pointercancel", up, o);
      window.removeEventListener("touchmove", move, o);
      window.removeEventListener("scroll", scroll, o);
      window.removeEventListener("keydown", key, o);
    };
  }, [root]);
  // A list the person just opened appears at once: it is what they pressed for, not something moving under them
  const added = want.filter((w) => !shown.some((s) => s.section === w.section));
  return added.length ? [...shown, ...added] : shown;
}

/** Remembers every game shown, so one that leaves the board while its place is held can still be drawn. */
export function useGames(board: Board | null, extra: readonly BoardGame[] = []): (keys: readonly string[]) => BoardGame[] {
  const known = useRef(new Map<string, BoardGame>());
  return useCallback(
    (keys) => {
      if (!board) return [];
      const out = resolve(keys, board, extra, known.current);
      for (const g of out) if (!g.gone) known.current.set(g.key, g);
      return out;
    },
    [board, extra],
  );
}

/** Cards glide to a new place in the row instead of jumping (not with reduced motion). */
function useGlide(root: RefObject<HTMLElement | null>, order: string) {
  const at = useRef(new Map<string, number>());
  useLayoutEffect(() => {
    const next = new Map<string, number>();
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    for (const el of root.current?.querySelectorAll<HTMLElement>("[data-key]") ?? []) {
      const k = el.dataset.key!;
      next.set(k, el.offsetLeft);
      const was = at.current.get(k);
      if (!still && was != null && was !== el.offsetLeft) el.animate([{ transform: `translateX(${was - el.offsetLeft}px)` }, { transform: "none" }], { duration: 520, easing: "cubic-bezier(.3,0,.1,1)" });
    }
    at.current = next;
  }, [root, order]);
}

// ---------- Home ----------
/** `photos`: the row has pictures, so every card has the place for one. */
function GameCard({ g, pos, nowMs, photos, onOpen }: { g: BoardGame; pos: number; nowMs: number; photos: boolean; onOpen: () => void }) {
  const nowS = nowMs / 1000;
  const on = isOn(g, nowS);
  const watch = canWatch(g, nowS);
  const rem = useGameReminder(g, "home_row");
  const li = useRef<HTMLLIElement>(null);
  const photo = usePhoto(g.art, 480);
  useSportShown(li, placeOf(g, "home_row", pos));
  const sides = sidesOf(g);
  const tag = tagOf(g, nowMs);
  const meta = [g.stage ?? g.league, on && !watch ? "no channel yet" : !on && rem?.on ? "Reminder on" : null].filter(Boolean).join(" · ");
  const p = Math.min(100, Math.max(3, ((nowS - g.start) / Math.max(1, g.stop - g.start)) * 100));
  const labels = (
    <>
      <span className="sb-tag">
        <i aria-hidden />
        {tag}
      </span>
      {g.yours && <span className="sb-star">★ Yours</span>}
    </>
  );
  return (
    <li className="sb-slot" data-key={g.key} ref={li}>
      <MuteButton
        target={{ title: g.title, league: g.league, sportName: muteSport(g) }}
        className={`sb-card${on ? " live" : ""}${photos ? " pics" : ""}${g.gone ? " gone" : ""}`}
        data-nav
        data-fkey={`sport-${g.key}`}
        aria-label={[g.title, tag, g.yours ? "your team or league" : null, meta, watch ? "Watch" : "Open"].filter(Boolean).join(", ")}
        onClick={() => (watch ? watchGame(g, "home_row") : g.gone ? undefined : onOpen())}
      >
        <span className="sb-fill" aria-hidden />
        {photos ? (
          <span className="sb-band">
            {photo ?? <JtIcon name="live" size={30} />}
            {labels}
          </span>
        ) : (
          labels
        )}
        {sides ? (
          sides.map((t, i) => (
            <span key={i} className="sb-team">
              <Crest team={t} label={teamLabel(t, g.leagueKey)} />
              <span className="sb-name">{teamLabel(t, g.leagueKey)}</span>
            </span>
          ))
        ) : (
          <span className="sb-solo">{g.title}</span>
        )}
        <span className={`sb-meta${!on && rem?.on ? " set" : ""}`}>{meta}</span>
        <span className="sb-prog" style={{ width: on ? `${p}%` : 0 }} aria-hidden />
      </MuteButton>
    </li>
  );
}

/** Home's one Sport row. Hidden only when the board has no games at all. */
export function SportRow() {
  const v = useBoardView();
  const nowMs = useNowMs();
  const root = useRef<HTMLUListElement>(null);
  const [open, setOpen] = useState<BoardGame | null>(null);
  const age = boardAge(v, nowMs);
  const want = useMemo<Slot[]>(() => [{ section: "row", keys: v.board ? rowKeys(v.board, nowMs, age) : [] }], [v.board, nowMs, age]);
  const slots = useHeldSlots(root, want, !!open);
  const gamesOf = useGames(v.board);
  const keys = slots[0]?.keys ?? [];
  useGlide(root, keys.join("|"));
  const photos = useOnce(!!v.board?.row.some((g) => g.art));
  if (!v.board && !v.failing) return null;
  if (v.board && boardEmpty(v.board)) return null;
  return (
    <section data-row-id="sport" className="row sb-row">
      <div className="sb-head">
        <h2 className="row-title">Sport</h2>
        <button className="sb-all" data-nav data-fkey="sport-all" onClick={() => go("/games")}>
          All sport <span aria-hidden>›</span>
        </button>
      </div>
      {v.board ? (
        <>
          <p className="sb-fresh">{freshness(liveCount(v.board, nowMs, age), age)}</p>
          {!keys.length && <p className="sb-empty">{emptyText("live", v.board, nowMs)}</p>}
          <ul className="row-scroll sb-cards" ref={root}>
            {gamesOf(keys).map((g, i) => (
              <GameCard key={g.key} g={g} pos={i + 1} nowMs={nowMs} photos={photos} onOpen={() => setOpen(g)} />
            ))}
          </ul>
        </>
      ) : (
        <p className="sb-fresh sb-fail" role="status">
          Could not load sport.{" "}
          <button className="btn small" data-nav onClick={() => void refreshBoard(true)}>
            Try again
          </button>
        </p>
      )}
      {open && <GameSheet g={gamesOf([open.key])[0] ?? open} surface="home_row" onClose={() => setOpen(null)} />}
    </section>
  );
}

// ---------- the page's line ----------
/** One button whatever it does, so a game that kicks off under the focus turns Remind me into Watch without losing it. */
function ActButton({ g, nowMs }: { g: BoardGame; nowMs: number }) {
  const rem = useGameReminder(g, "gamecentre");
  const act = actOf(g, nowMs / 1000);
  if (!act || (act === "remind" && !rem)) return null;
  const watch = act === "watch";
  const on = !watch && !!rem?.on;
  return (
    <button
      className={`sb-act${watch ? " go" : on ? " rem set" : " rem"}`}
      data-nav
      data-fkey={`sport-act-${g.key}`}
      aria-pressed={watch ? undefined : on}
      aria-disabled={(!watch && rem?.busy) || undefined}
      aria-label={watch ? `Watch ${g.title}` : on ? `Reminder on for ${g.title}. Press to remove` : `Remind me about ${g.title}`}
      onClick={() => (watch ? watchGame(g, "gamecentre") : void rem!.toggle())}
    >
      {watch ? "Watch" : rem!.busy ? "Saving…" : on ? "Reminder on" : "Remind me"}
    </button>
  );
}

/** `photos`: the board has pictures, so every line starts with the place for one. */
export function GameLine({ g, pos, nowMs, photos, onOpen }: { g: BoardGame; pos: number; nowMs: number; photos: boolean; onOpen: () => void }) {
  const on = g.state !== "replay" && isOn(g, nowMs / 1000);
  const sub = subLine(g, nowMs);
  const li = useRef<HTMLLIElement>(null);
  useSportShown(li, placeOf(g, "gamecentre", pos));
  return (
    <li ref={li} className={`sb-line${on ? " live" : ""}${photos ? " pics" : ""}${g.gone ? " gone" : ""}`} data-key={g.key} data-fid={g.fid ?? g.key}>
      <MuteButton
        target={{ title: g.title, league: g.league, sportName: muteSport(g) }}
        className="sb-main"
        data-nav
        data-fkey={`sport-${g.key}`}
        aria-label={`${g.title}, ${sub}${g.yours ? ", your team or league" : ""}. More`}
        aria-disabled={g.gone || undefined}
        onClick={g.gone ? undefined : onOpen}
      >
        {photos && <LinePhoto art={g.art} />}
        <Crests g={g} />
        <span className="sb-text">
          <span className="sb-title">
            {g.yours && <span className="sb-gold">★ </span>}
            {shortTitle(g)}
          </span>
          <span className="sb-sub">{sub.replace(/ (am|pm|min)\b/g, "\u00a0$1")}</span>
        </span>
      </MuteButton>
      <ActButton g={g} nowMs={nowMs} />
    </li>
  );
}
