import { useEffect, useRef, useState } from "react";
import { getSession, logout } from "../api/jellyfin";
import { isNative } from "../lib/native";
import { useAvatarUrl } from "../lib/avatar";
import { ProfilePhotoSheet } from "./ProfilePhotoSheet";
import { useHomeMovieEntries } from "../api/homeVideos";
import { useRecapAvailable } from "../api/recap";
import "./HomeMoviesNav.css";

/** The avatar button and its menu: Settings, Taste, Live TV setup, Downloads (app), Admin tools, Sign out.
 * [inbox] = unread messages, on a page whose top bar has no bell: the Inbox is then the first line here. */
export function AvatarMenu({ active, inbox = null }: { active: boolean; inbox?: number | null }) {
  const s = getSession();
  const [open, setOpen] = useState(false);
  const [photo, setPhoto] = useState(false);
  const photoUrl = useAvatarUrl(72);
  const homeMovies = useHomeMovieEntries();
  const recap = useRecapAvailable(); // no entry until the server has answered, none when it has no such route
  const box = useRef<HTMLDivElement>(null);
  const btn = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!open) return;
    const down = (e: MouseEvent | TouchEvent) => {
      if (box.current && !box.current.contains(e.target as Node)) setOpen(false);
    };
    // Back (hardware / on-screen) dispatches Escape on document first: closing the menu consumes it
    const esc = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      e.preventDefault();
      e.stopImmediatePropagation();
      setOpen(false);
      btn.current?.focus();
    };
    document.addEventListener("mousedown", down);
    document.addEventListener("touchstart", down);
    document.addEventListener("keydown", esc, true);
    // Open: focus the first item so keys and the D-pad land inside
    box.current?.querySelector<HTMLElement>("[role=menuitem]")?.focus();
    return () => {
      document.removeEventListener("mousedown", down);
      document.removeEventListener("touchstart", down);
      document.removeEventListener("keydown", esc, true);
    };
  }, [open]);

  // A route change (hash) closes it
  useEffect(() => {
    const close = () => setOpen(false);
    window.addEventListener("hashchange", close);
    return () => window.removeEventListener("hashchange", close);
  }, []);

  const items = () => [...(box.current?.querySelectorAll<HTMLElement>("[role=menuitem]") ?? [])];
  const onKey = (e: React.KeyboardEvent) => {
    if (!open) return;
    if (e.key !== "ArrowDown" && e.key !== "ArrowUp" && e.key !== "Home" && e.key !== "End") return;
    e.preventDefault();
    e.stopPropagation();
    const list = items();
    const i = list.indexOf(document.activeElement as HTMLElement);
    const next = e.key === "Home" ? 0 : e.key === "End" ? list.length - 1 : e.key === "ArrowDown" ? (i + 1) % list.length : (i - 1 + list.length) % list.length;
    list[next]?.focus();
  };

  const initial = (s?.userName?.trim()[0] ?? "?").toUpperCase();
  return (
    <div className="avatar-wrap" ref={box} onKeyDown={onKey} onBlur={(e) => open && e.relatedTarget && !box.current?.contains(e.relatedTarget as Node) && setOpen(false)}>
      <button
        ref={btn}
        className={`avatar-btn${active ? " active" : ""}${inbox ? " has-news" : ""}`}
        data-nav
        aria-haspopup="menu"
        aria-expanded={open}
        aria-label={`Account menu, ${s?.userName ?? ""}${inbox ? `, ${inbox} unread in the Inbox` : ""}`}
        onClick={() => setOpen((o) => !o)}
      >
        {photoUrl ? <img className="avatar-img" src={photoUrl} alt="" /> : initial}
      </button>
      {open && (
        <div className="avatar-menu" role="menu" aria-label="Account" onClick={(e) => (e.target as HTMLElement).closest("a, button") && setOpen(false)}>
          {inbox !== null && (
            <a role="menuitem" href="#/inbox" data-nav>
              Inbox{inbox > 0 && <span className="nav-badge">{inbox}</span>}
            </a>
          )}
          {homeMovies.map((e) => (
            <a key={e.id} className="hm-phone" role="menuitem" href={`#/homevideos/${e.id}`} data-nav>{e.label}</a>
          ))}
          <a role="menuitem" href="#/settings" data-nav>Settings</a>
          <a role="menuitem" href="#/taste" data-nav>Taste</a>
          {recap && <a role="menuitem" href="#/recap" data-nav>Your month</a>}
          <a role="menuitem" href="#/iptv" data-nav>Live TV setup</a>
          <button role="menuitem" data-nav onClick={() => setPhoto(true)}>Profile photo</button>
          {isNative && <a role="menuitem" href="#/downloads" data-nav>Downloads</a>}
          {s?.isAdmin && (
            <>
              <div className="avatar-sep" role="separator" />
              <a role="menuitem" href="#/discover" data-nav>Add titles</a>
              <a role="menuitem" href="#/manage" data-nav>Library tools</a>
              <a role="menuitem" href="#/freespace" data-nav>Free up space</a>
            </>
          )}
          <div className="avatar-sep" role="separator" />
          <button role="menuitem" data-nav onClick={() => logout()}>
            Sign out<span className="avatar-name">{s?.userName}</span>
          </button>
        </div>
      )}
      {photo && <ProfilePhotoSheet onClose={() => { setPhoto(false); btn.current?.focus(); }} />}
    </div>
  );
}
