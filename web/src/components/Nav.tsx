import { useDayPart } from "./useDayPart";
import { useEffect, useRef, useState } from "react";
import { useSlidingPill } from "../lib/slidingPill";
import { go, isRootRoute, systemBack } from "../lib/router";
import { useInbox } from "../api/inboxStore";
import { unreadCount } from "../lib/inbox";
import { useRecUnread } from "../api/recommend";
import { isTitlePage, menuItems, menuTap, navActive } from "../lib/navModel";
import type { Route } from "../lib/routeParse";
import { MODAL_SELECTOR } from "../lib/spatialScope";
import { AvatarMenu } from "./AvatarMenu";
import { useLiveFlags } from "./navFlags";
import { useHomeMovieEntries } from "../api/homeVideos";
import { JtDipIcon } from "../kit/JtDipIcon.tsx";
import { JtIcon } from "../kit/JtIcon.tsx";
import { jtPress } from "../kit/press.ts";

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

/** The menu (lib/navModel menuItems): on top on wide screens, the tab bar on phones. */
export function Nav({ route }: { route: Route }) {
  const current = route.name;
  const { hasRecs, ready } = useLiveFlags();
  const active = navActive(route);
  const dayPart = useDayPart(); // Home is called Today, and Tonight from 5 pm
  const items = menuItems(dayPart);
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

  // Global Cmd+K / Ctrl+K opens Search with the box ready; on Search it goes to the box and keeps the words
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        if (document.querySelector(MODAL_SELECTOR) && document.querySelector(".sr-box")) return; // the box is behind an open sheet
        const box = document.querySelector<HTMLInputElement>(".sr-box input");
        if (!box) return go("/search");
        box.focus();
        box.select();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const root = isRootRoute(current);
  const openLib = active === "homevideos" ? route.params.lib : null;
  const [phone, setPhone] = useState(() => typeof matchMedia !== "undefined" && matchMedia("(max-width: 767px)").matches);
  useEffect(() => {
    const m = matchMedia("(max-width: 767px)");
    const on = () => setPhone(m.matches);
    m.addEventListener("change", on);
    return () => m.removeEventListener("change", on);
  }, []);

  // A title page has no bell: its Inbox is in the avatar menu. On a wide screen Search is a field there (the same page: search and ask)
  const noBell = isTitlePage(current);

  const bar = useRef<HTMLDivElement>(null);
  const barPill = useRef<HTMLSpanElement>(null);
  useSlidingPill(bar, barPill, active ?? "", 22);

  const again = (href: string) => (e: React.MouseEvent) => {
    if (menuTap(current, href) === "open") return;
    e.preventDefault();
    window.scrollTo({ top: 0, behavior: "smooth" });
  };

  return (
    <nav className={`nav${scrolled ? " solid" : ""}${root ? "" : " has-back"}${noBell && !phone ? " on-title" : ""}`}>
      {!root && (
        <button className="nav-back" onClick={systemBack} aria-label="Back" title="Back">
          <JtIcon name="back" />
        </button>
      )}
      <button className="nav-logo" onClick={() => go("/home")} tabIndex={-1} aria-label={dayPart}>
        <Logo />
      </button>
      <div className="nav-links">
        {items.map((r) => (
          <a
            key={r.key}
            href={`#/${r.href}`}
            aria-label={r.key === "live" && dot ? `Live, ${ready} recordings ready` : undefined}
            aria-keyshortcuts={r.key === "search" ? "Meta+K Control+K" : undefined}
            title={r.key === "search" ? "Search (⌘K or Ctrl+K)" : undefined}
            data-nav
            onClick={again(r.href)}
            className={`${active === r.key ? "active" : ""}${r.key === "search" ? " menu-search" : ""}`.trim()}
            aria-current={active === r.key ? "page" : undefined}
          >
            <JtDipIcon name={r.icon} size={20} on={active === r.key} offAtOnce />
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
        {noBell && !phone && (
          <a href="#/search" className="nav-field" data-nav title="Search (⌘K or Ctrl+K)">
            <JtIcon name="ask" size={18} />
            Search or ask anything
          </a>
        )}
        {!noBell && (
          <a href="#/inbox" className={`nav-icon nav-inbox${active === "inbox" ? " active" : ""}`} aria-label={unreadN > 0 ? `Inbox, ${unreadN} unread` : "Inbox"} title="Inbox" data-nav>
            <JtDipIcon name="inbox" on={active === "inbox"} offAtOnce />
            {unreadN > 0 && <span className="nav-badge">{unreadN}</span>}
          </a>
        )}
        <AvatarMenu active={active === "you" || (active === "homevideos" && phone)} inbox={noBell ? unreadN : null} />
      </div>
      {/* Phone: the same five items along the bottom */}
      <div className="tabbar" role="tablist" ref={bar}>
        <span className="tab-pill" ref={barPill} aria-hidden />
        {items.map((r) => (
          <a
            key={r.key}
            href={`#/${r.href}`}
            role="tab"
            aria-label={r.key === "live" && dot ? `Live, ${ready} recordings ready` : undefined}
            onClick={(e) => {
              if (active !== r.key) jtPress(e.currentTarget.querySelector(".jt-icon")!);
              again(r.href)(e);
            }}
            aria-selected={active === r.key}
            className={active === r.key ? "active" : ""}
          >
            <JtDipIcon name={r.icon} size={26} on={active === r.key} offAtOnce />
            <span>{r.label}</span>
            {r.key === "live" && dot && <span className="nav-dot" aria-hidden />}
          </a>
        ))}
      </div>
    </nav>
  );
}
