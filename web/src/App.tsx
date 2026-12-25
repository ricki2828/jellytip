import { vodIdKind } from "./lib/vodId";
import { lazy, Suspense, useEffect, useState } from "react";
import { getSession } from "./api/jellyfin";
import type { Media } from "./lib/missingTitle";
import { useRoute } from "./lib/router";
import { DetailsLoading } from "./components/DetailsScaffold";
import { MatchInfoHost } from "./components/MatchInfo";
import { SportSetup } from "./components/SportSetup";
import { SportMuteHost } from "./components/SportMute";
import { ReminderNudge, ReminderToast } from "./components/Reminders";
import { KickoffCard } from "./components/KickoffCard";
import { Nav } from "./components/Nav";
import { LiveTabs } from "./components/LiveTabs";
import { WatchTabs } from "./components/WatchTabs";
import { LiveHome } from "./components/LiveHome";
import { LIVE_ROUTES, navActive, pageTabFor } from "./lib/navModel";
import { Login } from "./screens/Login";
import { Home } from "./screens/Home";
import { LIST_WORDS } from "./lib/listWords";
import { myListRow } from "./lib/myList";
import { TileMenuHost } from "./components/TasteButtons";
import { parseLiveExtras, parseTarget } from "./lib/iptvPlay";
import { VOD_ID_RE } from "./lib/iptvVod";
import { isNative } from "./lib/native";
import { go, isRestoring } from "./lib/router";

// Non-Home screens load on demand so the initial Home bundle stays lean
const Library = lazy(() => import("./screens/Library").then((m) => ({ default: m.Library })));
const Browse = lazy(() => import("./screens/Browse").then((m) => ({ default: m.Browse })));
const Details = lazy(() => import("./screens/Details").then((m) => ({ default: m.Details })));
const Player = lazy(() => import("./screens/Player").then((m) => ({ default: m.Player })));
const Collections = lazy(() => import("./screens/Collections").then((m) => ({ default: m.Collections })));
const CollectionRow = lazy(() => import("./screens/CollectionRow").then((m) => ({ default: m.CollectionRow })));
const Search = lazy(() => import("./screens/Search").then((m) => ({ default: m.Search })));
const Tonight = lazy(() => import("./screens/Tonight").then((m) => ({ default: m.Tonight })));
const Channels = lazy(() => import("./screens/Channels").then((m) => ({ default: m.Channels })));
const MovieNight = lazy(() => import("./screens/MovieNight").then((m) => ({ default: m.MovieNight })));
const Downloads = lazy(() => import("./screens/Downloads").then((m) => ({ default: m.Downloads })));
const Person = lazy(() => import("./screens/Person").then((m) => ({ default: m.Person })));
const Collection = lazy(() => import("./screens/Collection").then((m) => ({ default: m.Collection })));
const Discover = lazy(() => import("./screens/Discover").then((m) => ({ default: m.Discover })));
const Manage = lazy(() => import("./screens/Manage").then((m) => ({ default: m.Manage })));
const FreeSpace = lazy(() => import("./screens/FreeSpace").then((m) => ({ default: m.FreeSpace })));
const Recap = lazy(() => import("./screens/Recap").then((m) => ({ default: m.Recap })));
const Settings = lazy(() => import("./screens/Settings").then((m) => ({ default: m.Settings })));
const ListPage = lazy(() => import("./screens/ListPage").then((m) => ({ default: m.ListPage })));
const Taste = lazy(() => import("./screens/Taste").then((m) => ({ default: m.Taste })));
const Inbox = lazy(() => import("./screens/Inbox").then((m) => ({ default: m.Inbox })));
const Journeys = lazy(() => import("./screens/Journeys").then((m) => ({ default: m.Journeys })));
const Journey = lazy(() => import("./screens/Journey").then((m) => ({ default: m.Journey })));
const HomeMovies = lazy(() => import("./screens/HomeMovies").then((m) => ({ default: m.HomeMovies })));
const FantasyPage = lazy(() => import("./screens/FantasyPage").then((m) => ({ default: m.FantasyPage })));

// IPTV screens (and mpegts.js / hls.js behind them) load only when someone opens them
const RemindersPage = lazy(() => import("./screens/iptv/RemindersPage").then((m) => ({ default: m.RemindersPage })));
const IptvSettings = lazy(() => import("./screens/iptv/IptvSettings").then((m) => ({ default: m.IptvSettings })));
const RecordingsPage = lazy(() => import("./screens/iptv/RecordingsPage").then((m) => ({ default: m.RecordingsPage })));
const UpcomingPage = lazy(() => import("./screens/iptv/UpcomingPage").then((m) => ({ default: m.UpcomingPage })));
const SportRoute = lazy(() => import("./screens/iptv/SportPage").then((m) => ({ default: m.SportRoute })));
const GameCentre = lazy(() => import("./screens/iptv/GameCentre").then((m) => ({ default: m.GameCentre })));
const MissingTitle = lazy(() => import("./screens/MissingTitle").then((m) => ({ default: m.MissingTitle })));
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
        {!isNative && <ReminderToast key={`r-${session.userId}`} />}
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
        {!isNative && <ReminderToast key={`r-${session.userId}`} />}
        <Suspense fallback={null}>
          <Player key={route.query.get("ch") ? `${route.params.id}:${route.query.get("start")}` : route.params.id} id={route.params.id} startParam={route.query.get("start")} thenId={route.query.get("then")} chId={route.query.get("ch")} offSchedule={route.query.get("off") === "1"} />
        </Suspense>
      </>
    );

  const liveHub = route.name !== "live" && LIVE_ROUTES.includes(route.name);
  const pageHub = pageTabFor(route.name) !== null;
  return (
    <>
      <Nav route={route} />
      <TileMenuHost />
      {session && <SportMuteHost />}
      {session && <SportSetup />}
      {session && <MatchInfoHost />}
      {session && <ReminderNudge key={`r-${session.userId}`} />}
      {session && <KickoffCard key={session.userId} />}
      <main>
        {route.name === "live" && <LiveHome />}
        {liveHub && <LiveTabs current={route.name} />}
        {pageHub && <WatchTabs place={route} />}
        {route.name === "home" && <Home />}
        <Suspense fallback={route.name === "item" || route.name === "iptvitem" || route.name === "title" || route.name === "collection" ? <DetailsLoading /> : null}>
          {route.name === "fantasy" && <FantasyPage />}
          {route.name === "movies" && <Library key="movie" kind="movie" />}
          {route.name === "shows" && <Library key="tv" kind="tv" />}
          {route.name === "moviesall" && <Browse key="movie" kind="movie" query={route.query} />}
          {route.name === "showsall" && <Browse key="tv" kind="tv" query={route.query} />}
          {route.name === "mylistmovies" && <CollectionRow key="my-movies" id="my-movies" load={() => myListRow("movie")} missingText={`No favorites yet. Add movies with ${LIST_WORDS.add}.`} />}
          {route.name === "mylistshows" && <CollectionRow key="my-shows" id="my-shows" load={() => myListRow("tv")} missingText={`No favorites yet. Add shows with ${LIST_WORDS.add}.`} />}
          {route.name === "search" && <Search key={session.userId} initial={route.query.get("q") ?? ""} />}
          {route.name === "tonight" && <Tonight key={session.userId} />}
          {route.name === "channels" && <Channels key={session.userId} />}
          {route.name === "movienight" && <MovieNight key={session.userId} joinParam={route.query.get("join")} />}
          {route.name === "downloads" && isNative && <Downloads />}
          {route.name === "collections" && <Collections key={navActive(route)} place={route} />}
          {route.name === "collectionrow" && <CollectionRow key={route.params.id} id={route.params.id} />}
          {route.name === "person" && <Person key={route.params.id} id={route.params.id} name={route.query.get("name")} />}
          {route.name === "title" && <MissingTitle key={`${session.userId}:${route.params.id}`} media={route.params.media as Media} tmdbId={Number(route.params.tmdb)} words={route.query} />}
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
          {route.name === "iptv" && <IptvSettings />}
          {route.name === "livetv" && <LiveTv />}
          {route.name === "recordings" && <RecordingsPage />}
          {/* The Sport page; on a server without the board, today's two pages */}
          {route.name === "upcoming" && <SportRoute key="sport"><UpcomingPage /></SportRoute>}
          {route.name === "games" && <SportRoute key="sport"><GameCentre /></SportRoute>}
          {route.name === "reminders" && <RemindersPage />}
          {route.name === "iptvitem" && (VOD_ID_RE.test(route.query.get("id") ?? "") || vodIdKind(route.query.get("id")) === "episode") && <IptvDetails key={route.query.get("id")} id={route.query.get("id")!} />}
        </Suspense>
      </main>
    </>
  );
}
