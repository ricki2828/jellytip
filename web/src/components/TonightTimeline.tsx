// Home: "Tonight" under the "Pick for tonight" entry: the game(s) with their time, then film alternatives that fit before bed.
// It sits at the end of Home (below everything), so arriving late moves nothing above it; it is never the first focus target.
import { useTonightTimeline } from "../api/tonightTimeline";
import { deviceZone } from "../lib/recap";
import { chips, openTarget, S } from "../lib/tonightTimeline";
import { openMatchInfo } from "./MatchInfo";
import { go } from "../lib/router";
import "./TonightTimeline.css";

export function TonightTimeline() {
  const t = useTonightTimeline();
  if (!t) return null;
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
