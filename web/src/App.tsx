import { vodIdKind } from "./lib/vodId";
import { lazy, Suspense, useEffect, useState } from "react";
import { getSession } from "./api/jellyfin";
import { useRoute } from "./lib/router";
import { MatchInfoHost } from "./components/MatchInfo";
import { SportSetup } from "./components/SportSetup";
import { SportMuteHost } from "./components/SportMute";
import { RemindersPage } from "./screens/iptv/RemindersPage";
import { ReminderNudge } from "./components/Reminders";
import { KickoffCard } from "./components/KickoffCard";
import { Nav } from "./components/Nav";
import { LiveTabs } from "./components/LiveTabs";
import { WatchTabs } from "./components/WatchTabs";
import { LiveHome } from "./components/LiveHome";
import { LIVE_ROUTES, WATCH_ROUTES } from "./lib/navModel";
import { Login } from "./screens/Login";
import { FantasyPage } from "./screens/FantasyPage";
import { Home } from "./screens/Home";
import { Library } from "./screens/Library";
import { Browse } from "./screens/Browse";
import { myListRow } from "./lib/myList";
import { Details } from "./screens/Details";
import { Player } from "./screens/Player";
import { Collections } from "./screens/Collections";
import { CollectionRow } from "./screens/CollectionRow";
import { Search } from "./screens/Search";
import { Tonight } from "./screens/Tonight";
import { Channels } from "./screens/Channels";
import { MovieNight } from "./screens/MovieNight";
import { Downloads } from "./screens/Downloads";
import { Person } from "./screens/Person";
import { Collection } from "./screens/Collection";
import { Discover } from "./screens/Discover";
import { Manage } from "./screens/Manage";
import { FreeSpace } from "./screens/FreeSpace";
import { Recap } from "./screens/Recap";
import { Settings } from "./screens/Settings";
import { ListPage } from "./screens/ListPage";
import { Taste } from "./screens/Taste";
import { Inbox } from "./screens/Inbox";
import { Journeys } from "./screens/Journeys";
import { HomeMovies } from "./screens/HomeMovies";
import { Journey } from "./screens/Journey";
import { TileMenuHost } from "./components/TasteButtons";
import { parseLiveExtras, parseTarget } from "./lib/iptvPlay";
import { VOD_ID_RE } from "./lib/iptvVod";
import { isNative } from "./lib/native";
import { go, isRestoring } from "./lib/router";

// IPTV screens (and mpegts.js / hls.js behind them) load only when someone opens them
const IptvSettings = lazy(() => import("./screens/iptv/IptvSettings").then((m) => ({ default: m.IptvSettings })));
const RecordingsPage = lazy(() => import("./screens/iptv/RecordingsPage").then((m) => ({ default: m.RecordingsPage })));
const UpcomingPage = lazy(() => import("./screens/iptv/UpcomingPage").then((m) => ({ default: m.UpcomingPage })));
const GameCentre = lazy(() => import("./screens/iptv/GameCentre").then((m) => ({ default: m.GameCentre })));
const LiveTv = lazy(() => import("./screens/iptv/LiveTv").then((m) => ({ default: m.LiveTv })));
const IptvDetails = lazy(() => import("./screens/iptv/IptvDetails").then((m) => ({ default: m.IptvDetails })));
const IptvPlayer = lazy(() => import("./screens/iptv/IptvPlayer").then((m) => ({ default: m.IptvPlayer })));

export function App() {
  const [session, setSessionState] = useState(getSession);
  const route = useRoute();

  useEffect(() => {
    const on = () => setSessionState(getSession());
    window.addEventListener("jellytip-session", on);
    return () => window.removeEventListener("jellytip-session", on);
  }, []);

  useEffect(() => {
    if (route.name !== "play" && route.name !== "iptvplay" && !isRestoring()) window.scrollTo(0, 0);
  }, [route.name, route.params.id]);

  // Phone app started without a connection: the downloads are what works
  useEffect(() => {
    if (isNative && !navigator.onLine && route.name === "home") go("/downloads", true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  if (!session) return <Login />;
  // Discover is for admins; anyone else landing on it (old link, other account) goes Home
  if ((route.name === "discover" || route.name === "manage" || route.name === "freespace") && !session.isAdmin) {
    go("/home", true);
    return null;
  }
  if (route.name === "iptvplay") {
    const target = parseTarget(route.query);
    if (!target) {
      go("/livetv", true);
      return null;
    }
    return (
      <div data-fs-host>
        {/* the kick-off card also over a live channel (not for the channel already playing) */}
        <KickoffCard key={session.userId} />
        <Suspense fallback={null}>
          <IptvPlayer key={route.query.toString()} target={target} title={route.query.get("t") ?? "Live TV"} resume={Number(route.query.get("resume")) || 0} extras={parseLiveExtras(route.query)} channelId={route.query.get("ch")} offSchedule={route.query.get("off") === "1"} />
        </Suspense>
      </div>
    );
  }
  if (route.name === "play")
    return (
      <>
        <KickoffCard key={session.userId} />
        <Player key={route.query.get("ch") ? `${route.params.id}:${route.query.get("start")}` : route.params.id} id={route.params.id} startParam={route.query.get("start")} thenId={route.query.get("then")} chId={route.query.get("ch")} offSchedule={route.query.get("off") === "1"} />
      </>
    );

  const liveHub = route.name !== "live" && LIVE_ROUTES.includes(route.name);
  const watchHub = WATCH_ROUTES.includes(route.name);
  return (
    <>
      <Nav current={route.name} />
      <TileMenuHost />
      {session && <SportMuteHost />}
      {session && <SportSetup />}
      {session && <MatchInfoHost />}
      {session && <ReminderNudge />}
      {session && <KickoffCard key={session.userId} />}
      <main>
        {route.name === "live" && <LiveHome />}
        {liveHub && <LiveTabs current={route.name} />}
        {watchHub && <WatchTabs current={route.name} />}
        {route.name === "fantasy" && <FantasyPage />}
        {route.name === "home" && <Home />}
        {route.name === "movies" && <Library key="movie" kind="movie" />}
        {route.name === "shows" && <Library key="tv" kind="tv" />}
        {route.name === "moviesall" && <Browse key="movie" kind="movie" query={route.query} />}
        {route.name === "showsall" && <Browse key="tv" kind="tv" query={route.query} />}
        {route.name === "mylistmovies" && <CollectionRow key="my-movies" id="my-movies" load={() => myListRow("movie")} missingText="Nothing in your list yet. Add films with + My list." />}
        {route.name === "mylistshows" && <CollectionRow key="my-shows" id="my-shows" load={() => myListRow("tv")} missingText="Nothing in your list yet. Add shows with + My list." />}
        {route.name === "search" && <Search key={session.userId} initial={route.query.get("q") ?? ""} />}
        {route.name === "tonight" && <Tonight key={session.userId} />}
        {route.name === "channels" && <Channels key={session.userId} />}
        {route.name === "movienight" && <MovieNight key={session.userId} joinParam={route.query.get("join")} />}
        {route.name === "downloads" && isNative && <Downloads />}
        {route.name === "collections" && <Collections />}
        {route.name === "collectionrow" && <CollectionRow key={route.params.id} id={route.params.id} />}
        {route.name === "person" && <Person key={route.params.id} id={route.params.id} name={route.query.get("name")} />}
        {route.name === "discover" && session.isAdmin && <Discover />}
        {route.name === "manage" && session.isAdmin && <Manage key={route.query.get("item") ?? ""} itemId={route.query.get("item")} />}
        {route.name === "freespace" && session.isAdmin && <FreeSpace />}
        {route.name === "recap" && <Recap key={session.userId} month={route.query.get("month")} />}
        {route.name === "collection" && <Collection key={route.params.id} tmdbId={Number(route.params.id)} />}
        {route.name === "item" && <Details key={route.params.id} id={route.params.id} />}
        {route.name === "settings" && <Settings />}
        {route.name === "taste" && <Taste />}
        {route.name === "inbox" && <Inbox />}
        {route.name === "homevideos" && <HomeMovies key={`${session?.userId}:${route.params.lib}:${route.params.folder ?? ""}`} lib={route.params.lib} folder={route.params.folder ?? null} photo={route.query.get("photo")} />}
        {route.name === "journeys" && <Journeys key={session?.userId} />}
        {route.name === "journey" && <Journey key={`${session?.userId}:${route.params.id}`} id={route.params.id} />}
        {route.name === "list" && <ListPage key={route.params.id} slug={route.params.id} />}
        <Suspense fallback={null}>
          {route.name === "iptv" && <IptvSettings />}
          {route.name === "livetv" && <LiveTv />}
          {route.name === "recordings" && <RecordingsPage />}
          {route.name === "upcoming" && <UpcomingPage />}
          {route.name === "games" && <GameCentre />}
          {route.name === "reminders" && <RemindersPage />}
          {route.name === "iptvitem" && (VOD_ID_RE.test(route.query.get("id") ?? "") || vodIdKind(route.query.get("id")) === "episode") && <IptvDetails key={route.query.get("id")} id={route.query.get("id")!} />}
        </Suspense>
      </main>
    </>
  );
}
