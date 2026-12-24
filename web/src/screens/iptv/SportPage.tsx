// #/games and #/upcoming: the Sport page. Live now, Later today, This week and Replays from the one board (lib/sportBoard.ts);
// ?fid= opens that game. A server without the board gets today's two pages, passed in as children.
import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { boardAge, findByFid, groupState, refreshBoard, retryGroup, toggleGroup, useBoardMode, useBoardView, useNowMs } from "../../api/sportBoard";
import { GameSheet } from "../../components/GameSheet";
import { LoadError } from "../../components/LoadError";
import { Crest, GameLine, LinePhoto, useGames, useHeldSlots, useOnce } from "../../components/SportBoard";
import { legacyForced } from "../../lib/gameCentre";
import { failureMessage } from "../../lib/loadError";
import { go, isRestoring, useRoute } from "../../lib/router";
import { boardEmpty, emptyText, freshness, GROUP, groupText, isOver, liveCount, pageSlots, REST, SECTION_KEYS, SECTION_WORD, type Board, type BoardGame, type BoardGroup, type SectionKey, type Slot } from "../../lib/sportBoard";
import "./iptv.css";

export function SportRoute({ children }: { children: ReactNode }) {
  const mode = useBoardMode(false);
  const forced = legacyForced((k) => {
    try {
      return localStorage.getItem(k);
    } catch {
      return null;
    }
  });
  if (forced || mode === "legacy") return <>{children}</>;
  return <SportPage waiting={mode === "unknown"} />;
}

const openLists = (b: Board): { slot: string; items: BoardGame[] }[] => SECTION_KEYS.flatMap((k) => openGroups(b, k).map((g) => ({ slot: `${k}|${g.key}`, items: g.items })));
/** Leagues of a section that are opened, with what is loaded so far. */
const openGroups = (b: Board, k: SectionKey) => groupsSeen[k].flatMap((g) => {
  const s = groupState(k, g.key);
  if (!s?.items) return [];
  // "51 more replays" leaves out the leagues that have a line of their own
  return [{ key: g.key, items: g.key === REST ? s.items.filter((x) => !b.sections[k].groups.some((o) => o.key === x.leagueKey)) : s.items }];
});
/** Every group line met this visit: a held page may still show one the newest board no longer has. */
const groupsSeen: Record<SectionKey, BoardGroup[]> = { live: [], later: [], week: [], replays: [] };

function SportPage({ waiting }: { waiting: boolean }) {
  const v = useBoardView(true);
  const nowMs = useNowMs();
  const fid = useRoute().query.get("fid");
  const root = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState<BoardGame | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [retrying, setRetrying] = useState(false);
  const b = v.board;
  const age = boardAge(v, nowMs);

  useEffect(() => {
    const prev = document.title;
    document.title = "Sport";
    return () => {
      document.title = prev;
    };
  }, []);

  if (b)
    for (const k of SECTION_KEYS) {
      const fresh = b.sections[k].groups;
      groupsSeen[k] = [...fresh, ...groupsSeen[k].filter((g) => !fresh.some((x) => x.key === g.key))];
    }
  const lists = b ? openLists(b) : [];
  // The open sheet's game: its last copy stands in only while it may be inside a folded league; else it has left the list, and the sheet says so
  const folded = !!open && !!b && SECTION_KEYS.some((k) => b.sections[k].groups.some((x) => x.key === open.leagueKey || (x.key === REST && open.state === "replay")));
  const extra = [...lists.flatMap((l) => l.items), ...(open && folded ? [open] : [])];
  const gamesOf = useGames(b, extra);
  const want = ((): Slot[] => {
    if (!b) return [];
    const page = pageSlots(b, nowMs, age);
    const above = new Set(page.flatMap((s) => s.keys));
    return [...page, ...lists.map((l) => ({ section: l.slot, keys: l.items.filter((g) => !above.has(g.key) && !isOver(g, nowMs / 1000, age)).map((g) => g.key) }))];
  })();
  const slots = useHeldSlots(root, want, !!open);
  const keysOf = (s: string) => slots.find((x) => x.section === s)?.keys ?? [];

  // ?fid=: that game's sheet, once per link; Back to this link keeps the saved place instead
  const done = useRef<string | null>(null);
  const ready = !!b && (v.current || v.failing); // not an old list from the last visit: the game may be new since
  useEffect(() => {
    if (!fid || !ready || done.current === fid) return;
    done.current = fid;
    if (isRestoring()) return;
    setNote(null);
    let alive = true;
    void findByFid(fid).then((g) => {
      if (!alive) return;
      if (g === "missing") setNote("That game is no longer listed.");
      else if (g === "failed") setNote("Could not look for that game. Try the link again.");
      else setOpen(g);
    });
    return () => {
      alive = false;
    };
  }, [fid, ready]);

  // Section chips: jump to a section, and say which one is on screen
  const [at, setAt] = useState<SectionKey>("live");
  const jumped = useRef(false); // a pressed chip stays lit until the person scrolls (a short last section never reaches the top)
  useEffect(() => {
    let raf = 0;
    const read = () => {
      raf = 0;
      if (jumped.current) return;
      const line = (root.current?.querySelector(".sb-chips")?.getBoundingClientRect().bottom ?? 0) + 24;
      const secs = [...(root.current?.querySelectorAll<HTMLElement>("[data-sec]") ?? [])];
      const cur = secs.filter((e) => e.getBoundingClientRect().top <= line).pop() ?? secs[0];
      if (cur) setAt(cur.dataset.sec as SectionKey);
    };
    const on = () => (raf ||= requestAnimationFrame(read));
    const free = () => (jumped.current = false);
    window.addEventListener("scroll", on, { passive: true });
    window.addEventListener("wheel", free, { passive: true });
    window.addEventListener("touchmove", free, { passive: true });
    window.addEventListener("keydown", free);
    return () => {
      cancelAnimationFrame(raf);
      window.removeEventListener("scroll", on);
      window.removeEventListener("wheel", free);
      window.removeEventListener("touchmove", free);
      window.removeEventListener("keydown", free);
    };
  }, []);
  const jump = (k: SectionKey) => {
    jumped.current = true;
    setAt(k);
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    root.current?.querySelector(`[data-sec="${k}"]`)?.scrollIntoView({ behavior: still ? "auto" : "smooth", block: "start" });
  };

  const retry = useCallback(() => {
    setRetrying(true);
    void refreshBoard(true).finally(() => setRetrying(false));
  }, []);

  const photos = useOnce(!!b && SECTION_KEYS.some((k) => b.sections[k].items.some((g) => g.art)));
  const head = (
    <div className="page-head sb-page-head">
      <h1 className="page-title">Sport</h1>
      <button className="btn small" data-nav onClick={() => go("/reminders")}>
        Reminders
      </button>
    </div>
  );
  if (!b)
    return (
      <div className="iptv-page sb-page">
        {head}
        {v.failing && !waiting ? <LoadError inline title="Could not load sport." message={retrying ? "Trying again…" : failureMessage(v.status)} onRetry={retry} /> : <p className="iptv-hint">Loading…</p>}
      </div>
    );

  const empty = boardEmpty(b);
  const sections = SECTION_KEYS.filter((k) => keysOf(k).length || (!empty && emptyText(k, b, nowMs)));
  return (
    <div className="iptv-page sb-page" ref={root}>
      {head}
      <p className="sb-fresh">{freshness(liveCount(b, nowMs, age), age)}</p>
      {b.partial && <p className="sb-fresh">Some games may be missing.</p>}
      {note && (
        <p className="sb-note" role="status">
          {note}
        </p>
      )}
      {empty && <p className="sb-empty">No games on right now.</p>}
      {sections.length > 0 && (
        <div className="sb-chips" role="group" aria-label="Jump to">
          {sections.map((k) => (
            <button key={k} className={`sb-chip${at === k ? " on" : ""}`} data-nav aria-current={at === k || undefined} onClick={() => jump(k)}>
              {SECTION_WORD(k, nowMs)}
            </button>
          ))}
        </div>
      )}
      {sections.map((k) => {
        const keys = keysOf(k);
        const total = k === "live" ? liveCount(b, nowMs, age) : b.sections[k].total;
        return (
          <section key={k} className="sb-sec" data-sec={k} aria-label={SECTION_WORD(k, nowMs)}>
            <h2 className="sb-h">
              {SECTION_WORD(k, nowMs)} {total > 0 && <small>{total}</small>}
            </h2>
            {keys.length === 0 && <p className="sb-empty">{emptyText(k, b, nowMs)}</p>}
            <ul className="sb-list">
              {keys.map((key, i) => {
                if (key.startsWith(GROUP)) {
                  const group = groupsSeen[k].find((g) => GROUP + g.key === key);
                  return group ? <GroupLines key={key} k={k} group={group} shown={b.sections[k].items.filter((g) => g.leagueKey === group.key).length} games={gamesOf(keysOf(`${k}|${group.key}`))} nowMs={nowMs} photos={photos} onOpen={setOpen} /> : null;
                }
                const g = gamesOf([key])[0];
                return g ? <GameLine key={key} g={g} pos={i + 1} nowMs={nowMs} photos={photos} onOpen={() => setOpen(g)} /> : null;
              })}
            </ul>
          </section>
        );
      })}
      {open && <GameSheet key={open.key} g={gamesOf([open.key])[0] ?? open} surface="gamecentre" onClose={() => setOpen(null)} />}
    </div>
  );
}

/** "NBA: 10 more games on", and the league's other games under it once opened. */
function GroupLines({ k, group, shown, games, nowMs, photos, onOpen }: { k: SectionKey; group: BoardGroup; shown: number; games: BoardGame[]; nowMs: number; photos: boolean; onOpen: (g: BoardGame) => void }) {
  const s = groupState(k, group.key);
  const text = groupText(group, shown, k);
  const busy = !!s && !s.items && !s.failed;
  return (
    <>
      <li className={`sb-line${photos ? " pics" : ""}`} data-key={`${GROUP}${group.key}`}>
        <button className="sb-main sb-group" data-nav data-fkey={`sport-group-${k}-${group.key}`} aria-expanded={!!s} aria-label={`${text}. ${s ? "Hide" : "Show"}`} onClick={() => toggleGroup(k, group.key)}>
          {photos ? (
            <LinePhoto art={null}>
              <Crest team={null} label={group.label} />
            </LinePhoto>
          ) : (
            <span className="sb-pair" aria-hidden>
              <Crest team={null} label={group.label} />
            </span>
          )}
          <span className="sb-text">
            <span className="sb-title">{text}</span>
            <span className="sb-sub">{!s ? "Tap to open the list" : busy ? "Loading…" : s.failed && !s.items ? "Could not load the list." : group.key === REST ? "All are listed" : `All ${group.count} are listed`}</span>
          </span>
          <span className="sb-act" aria-hidden>
            {s ? "Hide" : "Show"}
          </span>
        </button>
        {s?.failed && !s.items && (
          <button className="sb-act" data-nav onClick={() => retryGroup(k, group.key)}>
            Try again
          </button>
        )}
      </li>
      {s && games.map((g, i) => <GameLine key={g.key} g={g} pos={shown + i + 1} nowMs={nowMs} photos={photos} onOpen={() => onOpen(g)} />)}
    </>
  );
}
