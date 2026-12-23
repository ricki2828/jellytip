import { useDayPart } from "./useDayPart";
import { useEffect, useRef, useState } from "react";
import { useSlidingPill } from "../lib/slidingPill";
import { go, isRootRoute, systemBack } from "../lib/router";
import { useInbox } from "../api/inboxStore";
import { unreadCount } from "../lib/inbox";
import { useRecUnread } from "../api/recommend";
import { navActive, roomFor, type RoomKey } from "../lib/navModel";
import { parseHash } from "../lib/routeParse";
import { AvatarMenu } from "./AvatarMenu";
import { useLiveFlags } from "./navFlags";
import { useHomeMovieEntries } from "../api/homeVideos";

export function Logo({ large = false }: { large?: boolean }) {
  return (
    <span className={large ? "logo large" : "logo"}>
      <svg viewBox="0 0 100 170" aria-hidden>
        <path fill="#D9A86C" d="M43,119 A7,7 0 0 1 57,119 V159 A7,7 0 0 1 43,159 Z" />
        <path fill="#F2F0EC" d="M48,18 H52 A30,30 0 0 1 82,48 V92 A30,30 0 0 1 52,122 H48 A30,30 0 0 1 18,92 V48 A30,30 0 0 1 48,18 Z" />
        <path fill="#5B3421" d="M18,70 V48 A32,32 0 0 1 82,48 V70 Q74,78 66,70 Q58,62 50,70 Q42,78 34,70 Q26,62 18,70 Z" />
        <path fill="#E2264D" d="M27,36 A23,23 0 0 1 73,36 Q67,42 61,36 Q56,31 50,36 Q44,42 39,36 Q33,31 27,36 Z" />
        <path fill="#5B3421" d="M44,84 L62,96 L44,108 Z" />
      </svg>
      <span className="logo-word">
        <span className="jelly">jelly</span>tip
      </span>
    </span>
  );
}

const ICONS: Record<RoomKey, React.ReactNode> = {
  tonight: <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />,
  watch: (
    <>
      <rect x="3" y="5" width="18" height="14" rx="2.5" />
      <path d="M8 5v14M16 5v14" />
    </>
  ),
  live: (
    <>
      <circle cx="12" cy="12" r="2.2" fill="currentColor" stroke="none" />
      <path d="M7.5 7.5a6.4 6.4 0 0 0 0 9M16.5 7.5a6.4 6.4 0 0 1 0 9" />
    </>
  ),
  journeys: (
    <>
      <circle cx="6" cy="18" r="2.2" />
      <circle cx="18" cy="6" r="2.2" />
      <path d="M8.2 18H15a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h6.8" />
    </>
  ),
  ask: (
    <>
      <circle cx="11" cy="11" r="6.5" />
      <path d="m16 16 4.5 4.5" />
    </>
  ),
};

/** System 2030 5-Room Spatial IA: Tonight · Watch · Live · Journeys · Ask. */
const ROOMS: { key: RoomKey; href: string; label: string }[] = [
  { key: "tonight", href: "home", label: "Tonight" },
  { key: "watch", href: "movies", label: "Watch" },
  { key: "live", href: "live", label: "Live" },
  { key: "journeys", href: "journeys", label: "Journeys" },
  { key: "ask", href: "search", label: "Ask" },
];

const BELL = (
  <svg viewBox="0 0 24 24" aria-hidden>
    <path d="M4 13.5 6.5 5.5h11L20 13.5V18a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1z" />
    <path d="M4 13.5h4.5a3.5 3.5 0 0 0 7 0H20" />
  </svg>
);

export function Nav({ current }: { current: string }) {
  const { hasRecs, ready } = useLiveFlags();
  const active = navActive(current);
  const dayPart = useDayPart(); // the Home room is called Today, and Tonight from 5 pm
  const rooms = ROOMS.map((r) => (r.key === "tonight" ? { ...r, label: dayPart } : r));
  const activeRoom = roomFor(current);
  const dot = hasRecs && ready > 0;
  const unreadN = unreadCount(useInbox({ soon: true, refresh: true })) + useRecUnread();
  const homeMovies = useHomeMovieEntries();

  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    if (typeof IntersectionObserver === "undefined") {
      const on = () => setScrolled(window.scrollY > 32);
      on();
      window.addEventListener("scroll", on, { passive: true });
      return () => window.removeEventListener("scroll", on);
    }
    const sentinel = document.createElement("div");
    sentinel.setAttribute("aria-hidden", "true");
    sentinel.style.cssText = "position:absolute;top:0;left:0;width:1px;height:32px;pointer-events:none;opacity:0;";
    document.body.appendChild(sentinel);
    const io = new IntersectionObserver(
      (entries) => {
        const entry = entries[entries.length - 1];
        if (entry) setScrolled(!entry.isIntersecting);
      },
      { threshold: 0 },
    );
    io.observe(sentinel);
    return () => {
      io.disconnect();
      sentinel.remove();
    };
  }, []);

  // Global Cmd+K / Ctrl+K opens Ask
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        go("/search");
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const root = isRootRoute(current);
  const openLib = active === "homevideos" ? parseHash(location.hash).params.lib : null;
  const [phone, setPhone] = useState(() => typeof matchMedia !== "undefined" && matchMedia("(max-width: 767px)").matches);
  useEffect(() => {
    const m = matchMedia("(max-width: 767px)");
    const on = () => setPhone(m.matches);
    m.addEventListener("change", on);
    return () => m.removeEventListener("change", on);
  }, []);

  const bar = useRef<HTMLDivElement>(null);
  const barPill = useRef<HTMLSpanElement>(null);
  useSlidingPill(bar, barPill, activeRoom ?? "", 22);

  const again = (targetRoute: string, roomKey?: RoomKey) => (e: React.MouseEvent) => {
    if (current === targetRoute || (roomKey && activeRoom === roomKey && current === targetRoute)) {
      e.preventDefault();
      window.scrollTo({ top: 0, behavior: "smooth" });
    }
  };

  return (
    <nav className={`nav${scrolled ? " solid" : ""}${root ? "" : " has-back"}`}>
      {!root && (
        <button className="nav-back" onClick={systemBack} aria-label="Back" title="Back">
          <svg viewBox="0 0 24 24" aria-hidden>
            <path d="M14.5 5.5 8 12l6.5 6.5" />
          </svg>
        </button>
      )}
      <button className="nav-logo" onClick={() => go("/home")} tabIndex={-1} aria-label={dayPart}>
        <Logo />
      </button>
      <div className="nav-links">
        {rooms.map((r) => (
          <a
            key={r.key}
            href={`#/${r.href}`}
            aria-label={r.key === "live" && dot ? `Live, ${ready} recordings ready` : undefined}
            data-nav
            onClick={again(r.href, r.key)}
            className={activeRoom === r.key ? "active" : ""}
            aria-current={activeRoom === r.key ? "page" : undefined}
          >
            {r.key === "live" && dot && <span className="nav-dot" aria-hidden />}
            {r.label}
          </a>
        ))}
        {homeMovies.map((e) => {
          const k = `homevideos/${e.id}`;
          return (
            <a key={k} href={`#/${k}`} data-nav onClick={again(k)} className={openLib === e.id ? "active" : ""} aria-current={openLib === e.id ? "page" : undefined}>
              {e.label}
            </a>
          );
        })}
      </div>
      <div className="nav-user">
        <a href="#/search" className={`nav-icon nav-search${active === "search" ? " active" : ""}`} aria-label="Ask Jellytip (Cmd+K)" title="Ask (⌘K)" data-nav>
          <svg viewBox="0 0 24 24" aria-hidden>
            {ICONS.ask}
          </svg>
        </a>
        <a href="#/inbox" className={`nav-icon nav-inbox${active === "inbox" ? " active" : ""}`} aria-label={unreadN > 0 ? `Inbox, ${unreadN} unread` : "Inbox"} title="Inbox" data-nav>
          {BELL}
          {unreadN > 0 && <span className="nav-badge">{unreadN}</span>}
        </a>
        <AvatarMenu active={active === "you" || (active === "homevideos" && phone)} />
      </div>
      {/* Phone: clean 5-Room bottom bar */}
      <div className="tabbar" role="tablist" ref={bar}>
        <span className="tab-pill" ref={barPill} aria-hidden />
        {rooms.map((r) => (
          <a
            key={r.key}
            href={`#/${r.href}`}
            role="tab"
            aria-label={r.key === "live" && dot ? `Live, ${ready} recordings ready` : undefined}
            onClick={again(r.href, r.key)}
            aria-selected={activeRoom === r.key}
            className={activeRoom === r.key ? "active" : ""}
          >
            <svg viewBox="0 0 24 24" aria-hidden>
              {ICONS[r.key]}
            </svg>
            <span>{r.label}</span>
            {r.key === "live" && dot && <span className="nav-dot" aria-hidden />}
          </a>
        ))}
      </div>
    </nav>
  );
}
