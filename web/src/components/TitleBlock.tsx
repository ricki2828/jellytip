import { logoUrl, runtimeText, type Item } from "../api/jellyfin";
import { logoOwner } from "../lib/logoStyle";
import { HeroLogo } from "./DetailsScaffold";

/** Clearlogo drawn as an off-white silhouette (never repeats the coloured tile logo), else the typeset title. */
export function TitleLogo({ item, big = false }: { item: Item; big?: boolean }) {
  return <HeroLogo url={logoUrl(item)} name={item.Type === "Episode" ? item.SeriesName ?? item.Name : item.Name} owner={logoOwner(item)} big={big} />;
}

export function infoLine(item: Item): string {
  return [
    item.ProductionYear?.toString(),
    item.OfficialRating,
    item.Type === "Series" ? null : runtimeText(item.RunTimeTicks),
    item.Genres?.slice(0, 3).join(", ") || null,
  ]
    .filter(Boolean)
    .join("  ·  ");
}
