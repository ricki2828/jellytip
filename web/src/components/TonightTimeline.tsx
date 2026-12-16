// System 2030 Living Night Ribbon: bedtime-aware evening program surfaced directly inside Tonight's Stage
// (live followed-team games + unwatched films that fit before bedtime), with scroll-snap on Phone.
import { useTonightTimeline } from "../api/tonightTimeline";
import { deviceZone } from "../lib/recap";
import { chips, openTarget, S } from "../lib/tonightTimeline";
import { openMatchInfo } from "./MatchInfo";
import { go } from "../lib/router";
import "./TonightTimeline.css";

export function TonightTimeline({ variant = "ribbon" }: { variant?: "ribbon" | "footer" }) {
  const t = useTonightTimeline();
  if (!t) return null;
  const items = chips(t, !!deviceZone()).filter((c) => c.kind !== "or");
  if (!items.length) return null;

  if (variant === "footer") {
    return (
      <section className="tl" aria-label={S.title}>
        <h2 className="tl-h">{S.title}</h2>
        <div className="tl-chips">
          {chips(t, !!deviceZone()).map((c) => {
            if (c.kind === "or") return <span key={c.key} className="tl-or">{c.text}</span>;
            return (
              <button
                key={c.key}
                className={`chip tl-chip${c.kind === "game" ? " game" : ""}`}
                data-nav
                onClick={() => {
                  const x = openTarget(c);
                  if (x?.kind === "matchinfo") openMatchInfo(x.id);
                  else if (x?.kind === "games") go("/games");
                  else if (x?.kind === "item") go(`/item/${x.id}`);
                }}
              >
                {c.text}
              </button>
            );
          })}
        </div>
      </section>
    );
  }

  return (
    <section className="night-ribbon-wrap" aria-label={S.title}>
      <div className="night-ribbon">
        {items.slice(0, 3).map((c, idx) => (
          <button
            key={c.key}
            type="button"
            data-nav
            className={`ribbon-slot${c.kind === "game" ? " is-game" : ""}${idx === 0 ? " active" : ""}`}
            onClick={() => {
              const x = openTarget(c);
              if (x?.kind === "matchinfo") openMatchInfo(x.id);
              else if (x?.kind === "games") go("/games");
              else if (x?.kind === "item") go(`/item/${x.id}`);
            }}
          >
            <div className="ribbon-top">
              {c.kind === "game" ? (
                <span className="ribbon-live">
                  <span className="live-dot" aria-hidden />
                  Tonight · Live sport
                </span>
              ) : (
                <span>{idx === 0 ? "Fits tonight" : "Before bed"}</span>
              )}
              <span className="ribbon-arrow" aria-hidden>›</span>
            </div>
            <div className="ribbon-title">{c.text}</div>
          </button>
        ))}
      </div>
    </section>
  );
}
