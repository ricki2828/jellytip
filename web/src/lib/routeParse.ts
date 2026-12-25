// Hash route parsing (pure, no imports: tested in web/test/rows.test.ts). The router in router.ts reads location.hash through this.

export interface Route {
  name: string;
  params: Record<string, string>;
  query: URLSearchParams;
}

const ID_RE = /^[0-9a-f]{32}$/i;

/** A hash ("#/collections/franchise%3A645", with or without the #) → the route. Ids are percent-decoded where they may hold ":" or "~". */
export function parseHash(hash: string): Route {
  const raw = hash.replace(/^#/, "") || "/home";
  const [path, q = ""] = raw.split("?");
  const seg = path.split("/").filter(Boolean);
  const query = new URLSearchParams(q);
  switch (seg[0]) {
    case "item":
    case "play":
    case "person":
      // Ids go into API paths: anything but a Jellyfin id falls back to Home
      if (!ID_RE.test(seg[1] ?? "")) return { name: "home", params: {}, query };
      return { name: seg[0], params: { id: seg[1].toLowerCase() }, query };
    case "list":
      // Letterboxd list slugs
      if (!/^[a-z0-9][a-z0-9_-]{0,120}$/i.test(seg[1] ?? "")) return { name: "home", params: {}, query };
      return { name: "list", params: { id: seg[1] }, query };
    case "title":
      // A film or series that isn't here: #/title/movie/<TMDB id>
      if (!/^(movie|tv)$/.test(seg[1] ?? "") || !/^[1-9]\d{0,8}$/.test(seg[2] ?? "")) return { name: "home", params: {}, query };
      return { name: "title", params: { id: `${seg[1]}:${seg[2]}`, media: seg[1], tmdb: seg[2] }, query };
    case "collection":
      // TMDB collection ids are numeric
      if (!/^\d{1,9}$/.test(seg[1] ?? "")) return { name: "home", params: {}, query };
      return { name: "collection", params: { id: seg[1] }, query };
    case "collections":
      // #/collections = the hub; #/collections/<id> = one collection (ids are the server's row ids)
      if (seg[1] == null) return { name: "collections", params: {}, query };
      {
        // The link carries the id percent-encoded ("franchise:645" → "franchise%3A645"): decode, then check it
        let id = seg[1];
        try {
          id = decodeURIComponent(id);
        } catch {
          return { name: "collections", params: {}, query };
        }
        if (!/^[^\s/?#%]{1,160}$/.test(id)) return { name: "collections", params: {}, query };
        return { name: "collectionrow", params: { id }, query };
      }
    case "homevideos": {
      // #/homevideos/<library id>[/<folder id>][?photo=<photo id>]: Home Movies (Jellyfin ids only; they go into API paths)
      if (!ID_RE.test(seg[1] ?? "")) return { name: "home", params: {}, query };
      const params: Record<string, string> = { lib: seg[1].toLowerCase() };
      if (seg[2] != null) {
        if (!ID_RE.test(seg[2])) return { name: "home", params: {}, query };
        params.folder = seg[2].toLowerCase();
      }
      const photo = query.get("photo");
      if (photo != null && !ID_RE.test(photo)) query.delete("photo");
      return { name: "homevideos", params, query };
    }
    case "journeys": {
      // #/journeys = all journeys; #/journeys/<id> = one (v1 ids: "cur:<slug>", "l:<list slug>", "d:<TMDB person id>",
      // "f:<TMDB collection id>"; lib/journeysV1.ts isJourneyId is the same rule)
      if (seg[1] == null) return { name: "journeys", params: {}, query };
      let id = seg[1];
      try {
        id = decodeURIComponent(id);
      } catch {
        return { name: "journeys", params: {}, query };
      }
      if (!/^(cur:[a-z0-9][a-z0-9_-]{0,159}|l:[a-z0-9][a-z0-9_-]{0,159}|d:\d{1,10}|f:\d{1,10})$/i.test(id)) return { name: "journeys", params: {}, query };
      return { name: "journey", params: { id }, query };
    }
    case "movies":
    case "shows":
      // #/movies = the Movies page; #/movies/all?… = the full filterable grid (same for shows)
      if (seg[1] === "mylist") return { name: seg[0] === "movies" ? "mylistmovies" : "mylistshows", params: {}, query };
      if (seg[1] === "all") return { name: seg[0] === "movies" ? "moviesall" : "showsall", params: {}, query };
      return { name: seg[0], params: {}, query };
    case "iptv":
      // #/iptv = settings for the person's providers; #/iptv/play?… = the IPTV player; #/iptv/item?id=… = film / series
      return { name: seg[1] === "play" ? "iptvplay" : seg[1] === "item" ? "iptvitem" : "iptv", params: {}, query };
    case "ask":
      // Ask and Chat are the one box now (Ricki 23-Nov): old links (#/ask, #/ask/chat, ...) open it, keeping ?q=
      return { name: "search", params: {}, query };
    case "settings":
    case "fantasy":
    case "taste":
    case "live":
    case "livetv":
    case "recordings":
    case "upcoming":
    case "games":
    case "reminders":
    case "inbox":
    case "discover":
    case "manage":
    case "freespace":
    case "recap":
    case "search":
    case "tonight":
    case "channels":
    case "movienight":
    case "downloads":
    case "home":
      return { name: seg[0], params: {}, query };
    default:
      return { name: "home", params: {}, query };
  }
}

