import { useState } from "react";
import { imageUrl, type Item } from "../api/jellyfin";
import type { Way } from "../lib/availability";
import { AvailBadge } from "./AvailBadge";
import { TechBadges } from "./TechBadges";
import { useTileMenu, type IptvMenuSubject } from "./TasteButtons";
import { techOf, tileBadges } from "../lib/techBadges";
import "./PosterCard.css";

const POSTER_IMG_W = 300;
const POSTER_IMG_H = 450;

/**
 * 2:3 poster tile. Primary posters carry their title, so nothing is drawn below or over them; the title sits on the
 * dark tile until the picture loads (never blank), stays when there is no picture, and is drawn over art known to have
 * no title in it (`untitled`).
 */
export function PosterCard({ item, width = 150, onOpen, onFocus, autoFocus, faded, lit, src, label, name: nameProp, untitled, tag: chip, avail, tech: techProp, watched, iptvMenu, fkey }: {
  item?: Item;
  width?: number;
  onOpen?: () => void;
  /** Focus / hover (the home hero follows the tile). */
  onFocus?: () => void;
  autoFocus?: boolean;
  faded?: boolean;
  lit?: boolean;
  src?: string | null;
  /** Accessible name / tooltip (defaults to the title). */
  label?: string;
  /** Title drawn on the tile (defaults to the item name). */
  name?: string;
  untitled?: boolean;
  /** Small corner chip (franchise part number). */
  tag?: string;
  /** Availability chip (Library / IPTV / Downloaded / Request); drawn only when passed. */
  avail?: Way["badge"];
  /** Premium formats (defaults to what the server said for `item`). */
  tech?: readonly string[];
  /** Watched tick for tiles without a Jellyfin item (IPTV). */
  watched?: boolean;
  /** An IPTV title: gives the tile the same long-press / right-click menu. */
  iptvMenu?: IptvMenuSubject;
  /** What Back finds the tile by when its label may have changed meanwhile (else the label). */
  fkey?: string;
}) {
  const tag = item?.ImageTags?.Primary;
  // One size for every poster tile (rows, grids, phone): the seedbox resizes on first request and caches per size
  const url = src ?? (item && tag ? imageUrl(item.Id, "Primary", { tag, fillWidth: POSTER_IMG_W, fillHeight: POSTER_IMG_H, quality: 85 }) : null);
  const [failed, setFailed] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const name = nameProp ?? item?.Name ?? label ?? "";
  const hasImg = !!url && !failed;
  const overlay = hasImg && loaded && untitled;
  const menu = useTileMenu(item, iptvMenu);
  const tech = techProp ?? (item && item.Type !== "Episode" ? techOf(item.Id) : []);
  const techShown = tileBadges(tech).length > 0;
  const cls = `poster${faded ? " faded" : ""}${lit ? " lit" : ""}${techShown ? " has-tech" : ""}`;
  const inner = (
    <>
      {hasImg && <img className={loaded ? "in" : undefined} src={url} alt="" loading="lazy" decoding="async" onLoad={() => setLoaded(true)} onError={() => setFailed(true)} />}
      {overlay && <span className="poster-fade" />}
      {(!hasImg || !loaded || overlay) && <span className={`poster-title${hasImg && !loaded ? " pending" : ""}`}>{name}</span>}
      {chip && <span className="card-tag">{chip}</span>}
      {avail && <span className="card-avail"><AvailBadge badge={avail} /></span>}
      {techShown && <TechBadges tech={tech} />}
      {(item?.UserData?.Played || watched) && <span className="card-watched">✓</span>}
    </>
  );
  const aria = label ?? name;
  if (!onOpen)
    return (
      <div className={cls} style={width ? { width } : undefined} aria-label={aria} title={aria}>
        {inner}
      </div>
    );
  return (
    <button
      className={cls}
      style={width ? { width } : undefined}
      data-nav
      data-autofocus={autoFocus || undefined}
      data-fkey={fkey}
      aria-label={aria}
      title={aria}
      onClick={() => !menu.swallowClick() && onOpen()}
      {...menu.props}
      onFocus={onFocus}
      onMouseEnter={onFocus}
    >
      {inner}
    </button>
  );
}
