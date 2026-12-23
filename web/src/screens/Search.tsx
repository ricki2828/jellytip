// Search (#/search?q=), one box and one kind of answer (Ricki 23-Dec, layout "Groups"): the best match, then groups by what you can do.
// When it asks and what stays on screen: lib/searchRun; the groups: lib/searchPage; the helper, the only door to the chat service:
// lib/searchHelper. This file draws them.
import { useEffect, useId, useMemo, useRef, useState, type ReactNode } from "react";
import { getItems, getSession, uid, type Item } from "../api/jellyfin";
import { askSearch, clearRecent as clearServerRecent, recordClick, recordRecent, suggestions } from "../api/search";
import { searchJellyfin } from "../api/searchTask";
import { chatCall, chatState } from "../api/chat";
import { serverRows } from "../api/companion";
import { NOTICE_TEXT, dismissNotice, noticeSeen, MAX_TEXT } from "../lib/askChat";
import { isRestoring, go } from "../lib/router";
import { withoutFilter, type SearchEntry } from "../lib/search";
import { emptyHelper, SearchHelper, type HelperState } from "../lib/searchHelper";
import { parseIntent } from "../lib/searchIntent";
import { announcement, HEADING, pageFromItems, positionOf, toPage, withoutGone, type Group, type Page, type PageItem } from "../lib/searchPage";
import { iptvLanguageNote } from "../lib/searchRank";
import { addRecent, clearRecent as clearLocalRecent, loadRecent } from "../lib/searchRecent";
import { emptyRun, nothingFound, SearchRun, tidy, type RunState } from "../lib/searchRun";
import { useVoice, type Voice } from "../lib/useVoice";
import { ChatAnswer } from "../components/ChatAnswer";
import { GetItSheet } from "../components/GetItSheet";
import { MATCH_INFO_EVENT } from "../components/MatchInfo";
import { ChannelLine, OnNowLines, ProgrammeLine, useOnNow } from "../components/SearchLive";
import { BestMatch, CollectionLine, EpisodeTile, keepItems, ListLine, opener, PersonLine, TitleTile, useLibItems, type LibItems } from "../components/SearchTiles";
import "./Search.css";

const PLACEHOLDER = "Movies, shows, sport";
const FAILED = "Search isn't answering.";
const PARTIAL = "Some results may be missing.";
/** A list group shows this many rows; the rest open in place. */
const ROWS = 5;

/** Everything on screen, kept when something is opened so Back shows the same page without asking anything again (per user). */
interface Snapshot {
  user: string;
  /** The ?q= the page wrote: Back to that entry restores, anything else starts fresh. */
  urlQ: string;
  q: string;
  run: RunState;
  helper: HelperState;
  /** Added from this page: the answer on screen is from before that. */
  requested: ReadonlySet<string>;
}
let snapshot: Snapshot | null = null;
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => (snapshot = null));

/** What had the focus may just have gone (Try again, the helper's row): it stays on the page, nothing scrolls, no keyboard opens. */
const keepFocus = () =>
  requestAnimationFrame(() => {
    if (document.activeElement === document.body) document.querySelector<HTMLElement>(".sr-results")?.focus({ preventScroll: true });
  });

export function Search({ initial }: { initial: string }) {
  const userId = uid();
  const [restored] = useState<Snapshot | null>(() => (isRestoring() && snapshot && snapshot.user === userId && snapshot.urlQ === initial ? snapshot : null));
  const [q, setQ] = useState(restored?.q ?? initial);
  const [found, setFound] = useState<RunState>(restored?.run ?? emptyRun);
  const [help, setHelp] = useState<HelperState>(restored?.helper ?? (() => emptyHelper(chatState.off)));
  const [run] = useState(
    () =>
      new SearchRun(
        {
          ask: askSearch,
          toPage: (r, words) => toPage(r, words, parseIntent(words), !!getSession()?.isAdmin),
          fallback: async (words) => {
            const intent = parseIntent(words);
            const asker = uid();
            const items = await searchJellyfin(intent, words);
            keepItems(items, asker);
            return pageFromItems(items, intent);
          },
          onChange: setFound,
        },
        restored?.run,
      ),
  );
  const [helper] = useState(
    () =>
      new SearchHelper(
        chatCall,
        (s) => {
          setHelp(s);
          if (!s.off || chatState.off) return;
          chatState.off = true;
          keepFocus();
        },
        restored?.helper ?? emptyHelper(chatState.off),
      ),
  );
  const [recent, setRecent] = useState<string[]>(() => loadRecent(localStorage, userId));
  const [getIt, setGetIt] = useState<SearchEntry | null>(null);
  const [requested, setRequested] = useState<ReadonlySet<string>>(restored?.requested ?? new Set());
  const requestedRef = useRef(requested);
  requestedRef.current = requested;
  const input = useRef<HTMLInputElement>(null);
  const qRef = useRef(q);
  qRef.current = q;
  const words = tidy(q);
  const idle = words.length < 2;

  const setWords = (v: string) => {
    // Suggestions were for the words that were in the box
    if (tidy(v) !== tidy(qRef.current)) helper.close();
    setQ(v);
  };
  const voice = useVoice({ getText: () => qRef.current, setText: setWords, onSend: setWords, disabled: false });

  useEffect(() => {
    go(words ? `/search?q=${encodeURIComponent(words)}` : "/search", true);
    if (!voice.listening) run.setWords(words); // while speech is coming in the words are not finished
  }, [words, voice.listening, run]);

  // What a tap was still looking up was for the page as it was
  useEffect(() => () => opener.cancel(), [words]);
  // Leaving by any road (this page stays mounted until the next one's code has arrived), and match info over the page
  useEffect(() => opener.dropOn(window, ["hashchange", MATCH_INFO_EVENT]), []);

  const lacking = found.failed || found.partial;
  const wasLacking = useRef(false);
  useEffect(() => {
    if (wasLacking.current && !lacking) keepFocus();
    wasLacking.current = lacking;
  }, [lacking]);

  // Recent searches from the person's other devices join this one's
  useEffect(() => {
    let alive = true;
    void suggestions().then((s) => {
      if (!alive || !s) return;
      setRecent((mine) => {
        const seen = new Set(mine.map((x) => x.toLowerCase()));
        return [...mine, ...s.recent.filter((x) => !seen.has(x.toLowerCase()) && !!seen.add(x.toLowerCase()))].slice(0, 10);
      });
    });
    return () => {
      alive = false;
    };
  }, []);

  useEffect(
    () => () => {
      run.stop();
      helper.stop();
      const text = qRef.current;
      snapshot = { user: userId, urlQ: tidy(text), q: text, run: run.state, helper: helper.snapshot(), requested: requestedRef.current };
    },
    [run, helper, userId],
  );

  /** Something was opened: remember the words, and which place it had. */
  const opened = (it: PageItem) => {
    const { page, shown } = run.state;
    if (!page) return;
    recordRecent(shown);
    setRecent(addRecent(localStorage, userId, shown));
    if (it.t === "title" || it.t === "person" || it.t === "collection") recordClick(shown, it.e, positionOf(page, it.key));
  };

  const all = idle ? null : found.page;
  const lib = useLibItems(useMemo(() => (all ? libraryIds(all) : []), [all]));
  const page = useMemo(() => all && withoutGone(all, lib.gone), [all, lib]);
  // Once per search, when it is complete: an answer that only adds to the page says nothing twice
  const spoken = !idle && page && !found.busy && !found.failed && found.shown === words ? `${announcement(page, words)}${found.partial ? `. ${PARTIAL}` : ""}` : "";

  return (
    <div className="search sr">
      <SearchBox
        q={q}
        inputRef={input}
        voice={voice}
        onChange={setWords}
        onDown={() => {
          const root = document.querySelector(".sr-results");
          (root?.querySelector<HTMLElement>(".sr-play") ?? root?.querySelector<HTMLElement>("[data-nav]"))?.focus();
        }}
      />
      <p className="sr-only" role="status" aria-live="polite">
        {spoken}
      </p>
      {!idle && found.failed && (
        <div className="rows-error sr-failed" role="alert">
          <p>
            {FAILED}
            {page && found.shown !== words && <span> These are the results for “{found.shown}”.</span>}
          </p>
          <button className="btn" data-nav onClick={() => run.retry()}>
            Try again
          </button>
        </div>
      )}
      <div className="sr-results" tabIndex={-1} aria-busy={!idle && found.busy}>
        {idle ? (
          <Idle
            recent={recent}
            onPick={(v) => {
              setWords(v);
              input.current?.focus({ preventScroll: true });
            }}
            onClear={() => {
              setRecent(clearLocalRecent(localStorage, userId));
              void clearServerRecent();
              input.current?.focus({ preventScroll: true });
            }}
          />
        ) : (
          <>
            {found.busy && (!page || (page.groups.length === 0 && !page.best)) && <p className="sr-quiet">Searching…</p>}
            {nothingFound({ ...found, page }) && <p className="sr-quiet">Nothing found for “{words}”.</p>}
            {page && <Results page={page} lib={lib} key={found.shown} onOpened={opened} onPick={setWords} onGetIt={setGetIt} requested={requested} />}
            {page && found.partial && (
              <div className="sr-quiet sr-partial">
                <p>{PARTIAL}</p>
                <button className="btn" data-nav onClick={() => run.retry()}>
                  Try again
                </button>
              </div>
            )}
          </>
        )}
        <Helper s={help} helper={helper} words={words} />
      </div>
      {getIt && (
        <GetItSheet
          pick={{ title: getIt.title, year: getIt.year, tmdbId: getIt.tmdbId, mediaType: getIt.kind === "series" ? "tv" : "movie", posterUrl: getIt.posterUrl, state: getIt.requested, progress: getIt.progress }}
          onClose={() => setGetIt(null)}
          onRequested={() => setRequested((s) => new Set(s).add(getIt.key))}
        />
      )}
    </div>
  );
}

// ---------- the box ----------

const ICON = {
  search: (
    <>
      <circle cx="11" cy="11" r="6.5" />
      <path d="m16 16 4.5 4.5" />
    </>
  ),
  mic: (
    <>
      <rect x="9" y="3" width="6" height="11" rx="3" />
      <path d="M5 11a7 7 0 0 0 14 0M12 18v3" />
    </>
  ),
  clear: <path d="m6 6 12 12M18 6 6 18" />,
  help: <path d="M5 5h14a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 19 17h-8l-4.5 3.5V17H5a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 5 5ZM8 9.5h8M8 13h5" />,
};
const Icon = ({ d }: { d: ReactNode }) => (
  <svg className="sr-icon" viewBox="0 0 24 24" aria-hidden>
    {d}
  </svg>
);

function SearchBox({ q, inputRef, voice, onChange, onDown }: { q: string; inputRef: React.RefObject<HTMLInputElement | null>; voice: Voice; onChange: (v: string) => void; onDown: () => void }) {
  const { listening, error } = voice;
  const clear = () => {
    onChange("");
    inputRef.current?.focus();
  };
  return (
    <>
      <form
        className="sr-box"
        role="search"
        onSubmit={(e) => {
          e.preventDefault();
          // Enter only closes the keyboard; where there is none, nothing moves
          if (window.matchMedia("(pointer: coarse)").matches) inputRef.current?.blur();
        }}
      >
        <Icon d={ICON.search} />
        <input
          ref={inputRef}
          data-nav
          autoFocus
          type="search"
          enterKeyHint="search"
          autoComplete="off"
          maxLength={MAX_TEXT}
          aria-label="Search"
          placeholder={PLACEHOLDER}
          value={q}
          onChange={(e) => onChange(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "ArrowDown") {
              e.preventDefault();
              onDown();
            } else if (e.key === "Escape" && q) {
              e.preventDefault(); // the first Escape empties the box
              onChange("");
            }
          }}
        />
        {q && !listening ? (
          <button type="button" className="sr-boxbtn" data-nav aria-label="Clear" onClick={clear}>
            <Icon d={ICON.clear} />
          </button>
        ) : (
          voice.available && (
            <button
              type="button"
              className={`sr-boxbtn sr-mic${listening ? " on" : ""}`}
              data-nav
              title={voice.phone ? "Tap to talk, or hold and release. Voice uses your phone's speech service" : "Tap to talk, or hold and release (or hold Space). Voice uses your browser's speech service"}
              aria-label={listening ? "Listening" : "Talk"}
              aria-pressed={listening}
              onPointerDown={(e) => {
                if (e.button !== 0) return;
                e.currentTarget.setPointerCapture?.(e.pointerId); // the release is seen even off the button
                voice.down();
              }}
              onPointerUp={voice.up}
              onPointerCancel={voice.up}
              onKeyDown={(e) => {
                if (e.key !== " " && e.key !== "Enter") return;
                e.preventDefault(); // no click from the keyboard: the hold is the gesture
                if (!e.repeat) voice.down();
              }}
              onKeyUp={(e) => {
                if (e.key !== " " && e.key !== "Enter") return;
                e.preventDefault();
                voice.up();
              }}
              onBlur={() => voice.up()}
              onContextMenu={(e) => e.preventDefault()}
            >
              <Icon d={ICON.mic} />
            </button>
          )
        )}
      </form>
      {(listening || error) && (
        <p className="sr-quiet sr-voice" role="status">
          {listening ? "Listening…" : error}
        </p>
      )}
    </>
  );
}

// ---------- the groups ----------

function Section({ title, small, action, children }: { title: string; small?: string; action?: ReactNode; children: ReactNode }) {
  const h = useId();
  return (
    <section className="sr-group" aria-labelledby={h}>
      <div className="sr-head">
        <h2 className="row-title" id={h}>
          {title}
        </h2>
        {small && <small>{small}</small>}
        {action}
      </div>
      {children}
    </section>
  );
}

/** Rows below each other: the first few, the rest behind one button (so rows that arrive later don't push the page around). */
function Lines({ items, row }: { items: PageItem[]; row: (it: PageItem) => ReactNode }) {
  const [all, setAll] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  const shown = all ? items : items.slice(0, ROWS);
  return (
    <div className="sr-lines" ref={box}>
      {shown.map((it) => (
        <div key={it.key}>{row(it)}</div>
      ))}
      {shown.length < items.length && (
        <button
          className="btn sr-more"
          data-nav
          onClick={() => {
            setAll(true);
            requestAnimationFrame(() => box.current?.children[ROWS]?.querySelector<HTMLElement>("[data-nav]")?.focus({ preventScroll: true }));
          }}
        >
          Show {items.length - shown.length} more
        </button>
      )}
    </div>
  );
}

const libraryIds = (page: Page): string[] =>
  [page.best as PageItem | null, ...page.groups.flatMap((g) => g.items)].flatMap((i) => (i?.t === "title" && i.e.source === "library" ? [i.e.id!] : i?.t === "episode" && i.ep.source === "library" ? [i.ep.showId] : []));

function Results({ page, lib, onOpened, onPick, onGetIt, requested }: { page: Page; lib: LibItems; onOpened: (it: PageItem) => void; onPick: (q: string) => void; onGetIt: (e: SearchEntry) => void; requested: ReadonlySet<string> }) {
  const untitled = useMemo(() => new Set(page.untitled), [page.untitled]);
  const draw = (it: PageItem): ReactNode => {
    const open = () => onOpened(it);
    switch (it.t) {
      case "title":
        return <TitleTile key={it.key} itemKey={it.key} e={it.e} lib={lib} untitled={untitled.has(it.e.id ?? "")} note={iptvLanguageNote(it.e, page)} onOpened={open} onGetIt={onGetIt} requested={requested.has(it.e.key)} />;
      case "episode":
        return <EpisodeTile key={it.key} ep={it.ep} lib={lib} onOpened={open} />;
      case "programme":
        return <ProgrammeLine h={it.h} itemKey={it.key} onOpened={open} />;
      case "channel":
        return <ChannelLine c={it.c} itemKey={it.key} onOpened={open} />;
      case "person":
        return <PersonLine e={it.e} itemKey={it.key} onOpened={open} />;
      case "collection":
        return <CollectionLine e={it.e} itemKey={it.key} onOpened={open} />;
      case "list":
        return <ListLine l={it.l} itemKey={it.key} onOpened={open} />;
    }
  };
  const group = (g: Group) => (
    <Section key={g.type} title={HEADING[g.type]} small={g.type === "get" ? "not here yet" : undefined}>
      {g.type === "ready" || g.type === "get" ? <div className="row-scroll" data-row-id={`search-${g.type}`}>{g.items.map(draw)}</div> : <Lines items={g.items} row={draw} />}
    </Section>
  );
  return (
    <>
      {page.fixed && <p className="sr-quiet">{page.fixed}</p>}
      {page.chips.length > 0 && (
        <div className="chips sr-chips" role="group" aria-label="Filters read from your search">
          {page.chips.map((c) => (
            <button key={c.id} className="chip on" data-nav onClick={() => onPick(withoutFilter(page.text, page.filters, c.id))} aria-label={`Remove ${c.label}`}>
              {c.label}
              <span aria-hidden> ×</span>
            </button>
          ))}
        </div>
      )}
      {page.best && <BestMatch e={page.best.e} itemKey={page.best.key} lib={lib} onOpened={() => onOpened(page.best!)} />}
      {page.groups.map(group)}
    </>
  );
}

// ---------- an empty box ----------

const NEW_COUNT = 16;
let newMemo: { user: string; list: SearchEntry[] } | null = null;
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => (newMemo = null));

const fromItem = (i: Item): SearchEntry => {
  const id = i.Id.toLowerCase().replace(/-/g, "");
  return { key: `l:${id}`, kind: i.Type === "Series" ? "series" : "film", source: "library", title: i.Name, id, year: i.ProductionYear, seasons: i.Type === "Series" ? i.ChildCount : null, score: 0, quality: [], tech: [] };
};
/** Home's "New to the library" row (picked for this person) when the server has one, else the newest unwatched titles. */
async function newToWatch(): Promise<SearchEntry[]> {
  const asker = uid();
  const row = (await serverRows("home").catch(() => null))?.find((r) => r.family === "new" && r.itemIds.length > 0);
  const params = row ? { Ids: row.itemIds.slice(0, NEW_COUNT).join(",") } : { IncludeItemTypes: "Movie,Series", Recursive: true, Filters: "IsUnplayed", SortBy: "DateCreated,SortName", SortOrder: "Descending,Ascending", Limit: NEW_COUNT };
  const { Items } = await getItems(params);
  keepItems(Items, asker);
  const at = row ? new Map(row.itemIds.map((id, i) => [id.toLowerCase().replace(/-/g, ""), i])) : null;
  const list = Items.filter((i) => i.Type === "Movie" || i.Type === "Series").map(fromItem);
  return at ? list.sort((a, b) => (at.get(a.id!) ?? 99) - (at.get(b.id!) ?? 99)) : list;
}
function useNewToWatch(): SearchEntry[] {
  const [list, setList] = useState<SearchEntry[]>(newMemo?.user === uid() ? newMemo.list : []);
  useEffect(() => {
    if (newMemo?.user === uid()) return;
    let alive = true;
    const user = uid();
    newToWatch().then(
      (l) => {
        if (!alive || uid() !== user) return;
        newMemo = { user, list: l };
        setList(l);
      },
      () => undefined, // no block; asked again next time
    );
    return () => {
      alive = false;
    };
  }, []);
  return list;
}

function Idle({ recent, onPick, onClear }: { recent: string[]; onPick: (q: string) => void; onClear: () => void }) {
  const on = useOnNow();
  const now = Date.now() / 1000;
  const live = (on ?? []).filter((o) => o.stop > now);
  const fresh = useNewToWatch();
  const lib = useLibItems(useMemo(() => fresh.map((e) => e.id!), [fresh]));
  return (
    <>
      {live.length > 0 && (
        <Section title="On now">
          <div className="sr-lines">
            <OnNowLines list={live} />
          </div>
        </Section>
      )}
      {fresh.length > 0 && (
        <Section title="New to watch">
          <div className="row-scroll" data-row-id="search-new">
            {fresh.map((e) => (
              <TitleTile key={e.key} e={e} lib={lib} />
            ))}
          </div>
        </Section>
      )}
      {recent.length > 0 && (
        <Section
          title="Recent"
          action={
            <button className="link sr-clear" data-nav onClick={onClear} aria-label="Clear recent searches">
              Clear
            </button>
          }
        >
          <div className="chips sr-chips">
            {recent.map((r) => (
              <button key={r} className="chip" data-nav onClick={() => onPick(r)}>
                {r}
              </button>
            ))}
          </div>
        </Section>
      )}
    </>
  );
}

// ---------- the helper ----------

const seen = () => {
  try {
    return noticeSeen(localStorage);
  } catch {
    return false;
  }
};

function Helper({ s, helper, words }: { s: HelperState; helper: SearchHelper; words: string }) {
  const [text, setText] = useState("");
  const [notice, setNotice] = useState(() => !seen());
  const row = useRef<HTMLButtonElement>(null);
  const head = useRef<HTMLHeadingElement>(null);
  const line = useRef<HTMLInputElement>(null);
  const h = useId();
  const pending = !!s.chat.pending;
  if (s.off) return null;
  if (!s.open)
    return (
      <button
        ref={row}
        className="sr-help"
        data-nav
        data-testid="helper"
        onClick={() => {
          setText("");
          helper.tap(words);
          // the row makes way for what it opened: focus goes there, the page does not scroll
          requestAnimationFrame(() => (words.length < 2 ? line : head).current?.focus({ preventScroll: true }));
        }}
      >
        <Icon d={ICON.help} />
        <span>
          <strong>Can't think of the name?</strong> <span>Describe it and get suggestions here</span>
        </span>
      </button>
    );
  return (
    <section className="sr-group sr-helper" aria-labelledby={h}>
      <div className="sr-head">
        <h2 className="row-title" id={h} ref={head} tabIndex={-1}>
          Suggestions
        </h2>
        <small>from the helper</small>
        <button
          className="btn sr-close"
          data-nav
          aria-label="Close suggestions"
          onClick={() => {
            helper.close();
            requestAnimationFrame(() => row.current?.focus({ preventScroll: true }));
          }}
        >
          Close
        </button>
      </div>
      {notice && (
        <p className="sr-notice">
          <span>{NOTICE_TEXT}</span>
          <button
            className="link"
            data-nav
            onClick={() => {
              dismissNotice(localStorage);
              setNotice(false);
            }}
          >
            Got it
          </button>
        </p>
      )}
      <ChatAnswer state={s.chat} onTap={(op) => helper.change(op)} onRetry={() => helper.retry()} />
      <form
        className="sr-describe"
        onSubmit={(e) => {
          e.preventDefault();
          if (tidy(text) && helper.describe(text)) setText("");
        }}
      >
        <input ref={line} data-nav type="text" maxLength={MAX_TEXT} enterKeyHint="send" autoComplete="off" aria-label="Describe it" placeholder={s.chat.turns.length ? "Shorter, funnier" : "A slow thriller at sea"} value={text} onChange={(e) => setText(e.target.value)} />
        <button type="submit" className="btn" data-nav aria-disabled={pending || !tidy(text) || undefined}>
          Suggest
        </button>
      </form>
    </section>
  );
}
