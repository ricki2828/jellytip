// #/channels: personal scheduled channels. Each is a deterministic lineup from the person's own library, so "on now" is
// the same whenever they tune in. Schedule maths in lib/channels.ts; queries in api/channels.ts.
import { useEffect, useMemo, useRef, useState } from "react";
import { channelItems, commitChannelOrder, peekChannelOrder, readHiddenChannels, rememberPersonal, writeHiddenChannels } from "../api/channels";
import { useTasteProfileAnswer } from "../api/tasteProfile";
import { channelNumber, orderByAffinity, orderForView, shouldCommitOrder } from "../lib/channelsRow";
import { personalDefs, personalItems } from "../lib/personalChannels";
import { CHANNELS, channelViable, fromStartTarget, itemLabel, poolOf, schedule, toggleHidden, tuneTarget, tunePath, type ChanItem, type ChannelDef } from "../lib/channels";
import { uid } from "../api/jellyfin";
import { comingUp, readPlace, resumeTarget, savedLine, savedPlace } from "../lib/channelPlaces";
import { go } from "../lib/router";
import "./Channels.css";
import { clock } from "../lib/clock";

type Load = { state: "loading" } | { state: "error" } | { state: "ok"; items: ChanItem[] };


function Card({ def, items, now, onHide, hidden, number }: { def: ChannelDef; items: ChanItem[]; now: number; onHide: () => void; hidden: boolean; number: number | null }) {
  const pool = useMemo(() => poolOf(items, def), [items, def]);
  const { slots, offsetS, progress } = schedule(pool, def.id, now, 4);
  const target = tuneTarget(slots, offsetS);
  if (!slots.length || !target) return null;
  const cur = itemLabel(slots[0].item);
  const saved = savedPlace(readPlace(uid() ?? "anon", def.id), pool);
  const savedText = saved ? savedLine(saved, slots[0].item.Id) : "";
  return (
    <li className={`ch-card${hidden ? " hidden" : ""}`}>
      <div className="ch-head">
        <h2 className="ch-name">
          {number != null && <span className="ch-num">{number}</span>}
          {def.name}
        </h2>
        <span className="ch-blurb">{def.blurb}</span>
      </div>
      <div className="ch-now">
        <span className="ch-chip">On now</span>
        <p className="ch-title">{cur.title}</p>
        {cur.sub && <p className="ch-sub">{cur.sub}</p>}
        <div className="ch-bar" role="progressbar" aria-label={`${def.name}: ${cur.title}`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(progress * 100)}>
          <span style={{ width: `${Math.round(progress * 100)}%` }} />
        </div>
        <p className="ch-times">
          {clock(slots[0].startMs)} to {clock(slots[0].endMs)}
        </p>
      </div>
      {saved && (
        <p className="ch-saved">
          <span className="ch-chip">Your place</span>
          {savedText}
        </p>
      )}
      <p className="ch-coming">
        <span className="ch-chip">Coming up</span>
        {comingUp(slots.slice(1), def.type === "Episode", clock)}
      </p>
      <ul className="ch-next">
        {slots.slice(1).map((s) => (
          <li key={`${s.item.Id}-${s.startMs}`}>
            <span className="ch-at">{clock(s.startMs)}</span>
            <span className="ch-nt">{itemLabel(s.item).title}</span>
          </li>
        ))}
      </ul>
      <div className="ch-actions">
        <button className="btn primary small" data-nav onClick={() => go(tunePath(target, def.id))}>
          Tune in
        </button>
        {saved && (
          <button className="btn small" data-nav onClick={() => go(tunePath(resumeTarget(saved, slots), def.id, true))} aria-label={`${def.name}: resume ${itemLabel(saved.item).title}, ${savedText}`}>
            Resume
          </button>
        )}
        <button className="btn small" data-nav onClick={() => { const t = fromStartTarget(slots); if (t) go(tunePath(t, def.id, true)); }} aria-label={`${def.name}: play ${cur.title} from the start`}>
          From start
        </button>
        <button className="btn small" data-nav onClick={onHide} aria-label={`${hidden ? "Show" : "Hide"} ${def.name}`}>
          {hidden ? "Show" : "Hide"}
        </button>
      </div>
    </li>
  );
}

export function Channels() {
  const [loads, setLoads] = useState<Record<string, Load>>(() => Object.fromEntries(CHANNELS.map((c) => [c.id, { state: "loading" } as Load])));
  const [hidden, setHidden] = useState<string[]>(readHiddenChannels);
  const [showHidden, setShowHidden] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  const [attempt, setAttempt] = useState(0);
  const failed = useRef(new Set<string>());

  useEffect(() => {
    const prev = document.title;
    document.title = "My Channels";
    const t = setInterval(() => setNow(Date.now()), 20_000);
    return () => {
      document.title = prev;
      clearInterval(t);
    };
  }, []);

  useEffect(() => {
    let alive = true;
    for (const def of CHANNELS) {
      channelItems(def, attempt > 0 && failed.current.has(def.id)).then(
        (items) => {
          if (!alive) return;
          failed.current.delete(def.id);
          setLoads((l) => ({ ...l, [def.id]: { state: "ok", items } }));
        },
        () => {
          if (!alive) return;
          failed.current.add(def.id);
          setLoads((l) => ({ ...l, [def.id]: { state: "error" } }));
        },
      );
    }
    return () => {
      alive = false;
    };
  }, [attempt]);

  const toggle = (id: string) => {
    const next = toggleHidden(hidden, id);
    setHidden(next);
    writeHiddenChannels(next);
  };

  // Personal channels come from the taste profile, cut from the loaded pools; the list is ordered by how well what is on now
  // fits the person's taste, once per load (not per clock tick) so cards stay put
  const profileAnswer = useTasteProfileAnswer();
  const profile = profileAnswer === undefined ? undefined : profileAnswer.profile;
  const baseItems = useMemo(() => {
    const m: Record<string, ChanItem[] | undefined> = {};
    for (const c of CHANNELS) {
      const l = loads[c.id];
      if (l.state === "ok") m[c.id] = l.items;
    }
    return m;
  }, [loads]);
  const personal = useMemo(() => personalDefs(profile ?? null, baseItems), [profile, baseItems]);
  useEffect(() => {
    if (profile) rememberPersonal(personal);
  }, [profile, personal]);
  const itemsOf = useMemo(() => {
    const m = { ...baseItems };
    for (const d of personal) m[d.id] = personalItems(d, baseItems, d.genres?.[0]);
    return m;
  }, [baseItems, personal]);
  const defs = useMemo(() => [...personal, ...CHANNELS], [personal]);
  const ranked = useMemo(
    () => orderByAffinity(defs.filter((c) => { const l = itemsOf[c.id]; return !!l && channelViable(l, c); }), itemsOf, Date.now()),
    [defs, itemsOf],
  );
  const pending = CHANNELS.some((c) => loads[c.id].state === "loading");
  // The session order (shared with Home's row): drawn when committed; committed here once the load settled and the profile is known
  const [orderVer, setOrderVer] = useState(0);
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const viable = useMemo(() => orderForView(peekChannelOrder(), ranked), [ranked, orderVer]);
  useEffect(() => {
    if (shouldCommitOrder(!pending, !!profileAnswer?.settled, ranked.length) && commitChannelOrder(ranked)) setOrderVer((v) => v + 1);
  }, [pending, profileAnswer, ranked]);
  const errored = CHANNELS.filter((c) => loads[c.id].state === "error").length;
  const visible = viable.filter((c) => !hidden.includes(c.id));
  const hiddenViable = viable.filter((c) => hidden.includes(c.id));
  const shown = showHidden ? viable : visible;

  return (
    <div className="channels">
      <h1 className="page-title">My Channels</h1>
      <p className="ask-sub">Always-on channels made from your own library. What's on is the same whenever you tune in (on devices that see the same library), and the order is reshuffled after each full run through a channel.</p>
      {errored > 0 && !pending && (
        <p className="ask-sub" role="status">
          Couldn't load {errored === CHANNELS.length ? "your library" : "some channels"}.{" "}
          <button className="btn small" data-nav data-autofocus onClick={() => setAttempt((n) => n + 1)}>
            Try again
          </button>
        </p>
      )}
      {pending && shown.length === 0 && <p className="ask-sub" role="status">Looking…</p>}
      {!pending && errored === 0 && viable.length === 0 && (
        <div className="ch-empty" role="status">
          <h2>No channels yet</h2>
          <p>A channel needs at least 3 titles of one kind in your library. Add some films or shows and it starts by itself.</p>
          <div className="buttons">
            <button className="btn primary" data-nav data-autofocus onClick={() => go("/movies")}>
              Browse Movies
            </button>
            <button className="btn" data-nav onClick={() => go("/games")}>
              Open Sport
            </button>
          </div>
        </div>
      )}
      <ul className="ch-list">
        {shown.map((c) => {
          const items = itemsOf[c.id];
          // numbered as on Home's My Channels row and the TV: 101 up, in this order, hidden ones unnumbered
          const at = visible.indexOf(c);
          return items ? <Card key={c.id} def={c} items={items} now={now} hidden={hidden.includes(c.id)} onHide={() => toggle(c.id)} number={at >= 0 ? channelNumber(at) : null} /> : null;
        })}
      </ul>
      {hiddenViable.length > 0 && (
        <button className="btn small ch-toggle" data-nav aria-pressed={showHidden} onClick={() => setShowHidden((v) => !v)}>
          {showHidden ? "Hide the hidden ones" : `Hidden channels (${hiddenViable.length})`}
        </button>
      )}
    </div>
  );
}
