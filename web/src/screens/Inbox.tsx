// #/inbox: when things the person cares about become watchable (requests that arrived, new episodes of followed
// series, a requested title appearing on their IPTV). Newest first, 30 days. Derivation lives in lib/inbox.ts.
import { LIST_WORDS } from "../lib/listWords";
import { useEffect, useState } from "react";
import { markRead, refreshInbox, useInbox } from "../api/inboxStore";
import { ago, eventText, unreadCount } from "../lib/inbox";
import { go } from "../lib/router";
import { RecommendInbox } from "../components/RecommendInbox";
import { useRecBox, useRecommendFeature } from "../api/recommend";
import "./Inbox.css";

export function Inbox() {
  const store = useInbox();
  useEffect(() => void refreshInbox(), []);
  const [markTick, setMarkTick] = useState(0);
  const recOn = useRecommendFeature() === "on";
  const { box } = useRecBox();
  const recUnread = recOn && box ? box.inn.filter((r) => !r.read).length : 0;
  const recShown = recOn && !!box && box.inn.length + box.out.length > 0;
  const unread = unreadCount(store);
  const events = store.events;
  return (
    <div className="inbox">
      <div className="inbox-head">
        <h1 className="page-title">Inbox</h1>
        <button className="btn small" data-nav disabled={unread === 0 && recUnread === 0} onClick={() => {
            markRead();
            setMarkTick((n) => n + 1);
          }}>
          Mark all read
        </button>
      </div>
      <RecommendInbox markAll={markTick} />
      {events.length === 0 ? (
        recShown ? null :
        <p className="empty">Follow or request titles to hear when they arrive.</p>
      ) : (
        <ul className="inbox-list">
          {events.map((e) => (
            <li key={e.id}>
              <button className={`inbox-item${e.read ? "" : " unread"}`} data-nav onClick={() => go(e.link)}>
                <span className="inbox-dot" aria-hidden />
                <span className="inbox-text">{eventText(e)}</span>
                <span className="inbox-when">{ago(e.at)}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      <p className="inbox-note">Covers series in {LIST_WORDS.name} and up next, and titles you requested here. Items drop off after 30 days.</p>
    </div>
  );
}
