// What the helper answered (screens/Search.tsx): its reading, the chips it used, notes and the suggestions as posters. Rendering only;
// the turn rules are lib/askChat.ts. While a turn is out the suggestions are hidden (skeleton) and the chips are the local reading,
// dimmed: nothing unfiltered ever shows under a text that may tighten safety (kids).
import { BUSY_TEXT, hasRelaxedNote, relaxedYearsText } from "../lib/searchFix";
import { cardKeyOf, displayChips, isIptvCard, libraryIds, normId, TOO_LONG_TEXT, type ChatCard, type ChatState, type Op } from "../lib/askChat";
import type { SearchEntry } from "../lib/search";
import { useThinkingVerb } from "../lib/aiReveal";
import { TitleTile, useLibItems, usePosterWidth } from "./SearchTiles";
import "./ChatAnswer.css";

function ThinkingStatus() {
  const verb = useThinkingVerb(true);
  return (
    <p className="ac-reply ac-think" role="status" aria-label="Reading">
      <span className="ac-think-verb" aria-hidden>
        {verb}…
      </span>
      <span className="ac-scan" aria-hidden />
    </p>
  );
}

const entryOf = (c: ChatCard): SearchEntry => {
  const base = { key: cardKeyOf(c), kind: c.kind, title: c.title ?? "", year: c.year ?? null, score: 0, quality: [], tech: [] };
  return isIptvCard(c)
    ? { ...base, source: "iptv", iptvId: c.iptvId, tmdbId: c.tmdbId ?? null, poster: c.poster ?? null, backdrop: c.backdrop ?? null, quality: c.quality ?? [], tech: c.tech ?? [] }
    : { ...base, source: "library", id: normId(c.id) };
};

export function ChatAnswer({ state, onTap, onRetry }: { state: ChatState; onTap: (op: Op) => void; onRetry: () => void }) {
  const lib = useLibItems(libraryIds(state.cards).map(normId));
  const width = usePosterWidth();
  const pending = state.pending != null;
  const chips = displayChips(state);
  const last = state.turns[state.turns.length - 1];
  const failure =
    state.error === "unreachable" ? "Suggestions aren't answering." : state.error === "busy" ? BUSY_TEXT.replace("Chat is", "Suggestions are") : state.error === "tooLong" ? TOO_LONG_TEXT : state.error === "signedOut" ? "You're signed out. Sign in again to get suggestions." : null;
  return (
    <div className="chat-answer">
      <div className="ac-turns" aria-live="polite">
        {pending ? (
          state.busyTry > 0 ? (
            <p className="ac-reply ac-dim">Busy, trying again…</p>
          ) : state.pending!.body.text ? (
            <ThinkingStatus />
          ) : (
            <p className="ac-reply ac-dim">Updating…</p>
          )
        ) : (
          last?.reply &&
          !failure && (
            <p className="ac-reply">
              {last.reply}
              {state.basic && (
                <span className="ac-tag" title="The AI wasn't available for this turn: a simpler reading was applied.">
                  basic mode
                </span>
              )}
            </p>
          )
        )}
      </div>
      {failure && (
        <div className="rows-error" role="alert">
          <p>{failure}</p>
          {state.failed && (
            <button className="btn" data-nav onClick={onRetry}>
              Try again
            </button>
          )}
        </div>
      )}
      {chips.length > 0 && (
        <div className="chips ac-chips" aria-label="How this was read">
          {chips.map((c) => {
            const prov = (c as { provisional?: boolean }).provisional;
            const off = (c as { applied?: boolean }).applied === false;
            const removable = !prov && (c as { removable?: boolean }).removable !== false;
            return removable ? (
              <button key={c.id} className={`chip on${off ? " ac-off" : ""}`} data-nav disabled={pending} aria-label={`Remove ${c.label}`} onClick={() => onTap({ remove: c.id })}>
                {c.label}
                {off && <span className="ac-sub"> (not applied)</span>}
                <span aria-hidden> ×</span>
              </button>
            ) : (
              <span key={c.id} className={`chip on ac-static${prov ? " ac-prov" : ""}`}>
                {c.label}
              </span>
            );
          })}
        </div>
      )}
      {state.relaxedYears && !pending && !hasRelaxedNote(state.notes) && <p className="ac-note-text">{relaxedYearsText(state.relaxedYears)}</p>}
      {state.notes.length > 0 && !pending && (
        <div className="ac-notes">
          {state.notes.map((n) => (
            <div key={n.code + n.text} className="ac-note">
              <p className="ac-note-text">{n.text}</p>
              {n.actions && (
                <div className="chips">
                  {n.actions.map((a) => (
                    <button key={a.label} className="btn small" data-nav onClick={() => onTap(a.op)}>
                      {a.label}
                    </button>
                  ))}
                </div>
              )}
            </div>
          ))}
        </div>
      )}
      {pending ? (
        <div className="row-scroll" data-row-id="search-helper-wait" aria-hidden>
          {[0, 1, 2, 3].map((i) => (
            <div key={i} className="poster card-skeleton" style={{ width }} />
          ))}
        </div>
      ) : (
        state.cards.length > 0 && (
          <div className="row-scroll" data-row-id="search-helper">
            {state.cards.map((c) => (
              <TitleTile key={cardKeyOf(c)} e={entryOf(c)} lib={lib} />
            ))}
          </div>
        )
      )}
    </div>
  );
}
