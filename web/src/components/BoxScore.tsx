// NFL / basketball box score sheet (TV JellytipBoxScore.kt): Team stats tab (NFL) plus one tab per team.
import { useState } from "react";
import { boxColWidth, boxTabIndex, boxTabs, type BoxScore, type BoxTeam } from "../lib/sportSheets";
import { SportSheet } from "./SportSheet";

export function BoxScoreSheet({ box, onClose }: { box: BoxScore; onClose: () => void }) {
  // Selection is the tab key, so a refresh that adds or drops "Team stats" does not move it
  const [key, setKey] = useState<string | null>(null);
  const tabs = boxTabs(box);
  const tab = boxTabIndex(box, key);
  const sel = tabs[tab];
  const away = box.teams.find((t) => t.side === "away");
  const home = box.teams.find((t) => t.side === "home");
  return (
    <SportSheet title="Box score" hint="◀ ▶ tabs · Back closes" tabs={tabs} tab={tab} onTab={(k) => setKey(tabs[k]?.key ?? null)} onClose={onClose}>
      {sel?.key === "compare" ? (
        <>
          <div className="cmp head"><b>{away?.abbr ?? away?.name ?? "Away"}</b><span /><b>{home?.abbr ?? home?.name ?? "Home"}</b></div>
          {box.compare.map((c) => (
            <div className="cmp" key={c.label}><b>{c.away}</b><span>{c.label}</span><b>{c.home}</b></div>
          ))}
        </>
      ) : (
        box.teams.filter((t) => t.side === sel?.key).map((t) => <Team key={t.side} t={t} />)
      )}
    </SportSheet>
  );
}

function Team({ t }: { t: BoxTeam }) {
  return (
    <>
      <p className="sportsheet-title">{t.name ?? t.abbr ?? t.side}</p>
      {t.sections.map((s) => {
        const widths = s.labels.map((l, i) => boxColWidth(l, s.rows.map((r) => r.stats[i] ?? "")));
        return (
          <div key={s.title}>
            {s.title && <h4>{s.title}</h4>}
            <table>
              <thead>
                <tr><th> </th>{s.labels.map((l, i) => <th key={i} style={{ minWidth: widths[i] }}>{l}</th>)}</tr>
              </thead>
              <tbody>
                {s.rows.map((r, ri) => (
                  <tr key={`${ri}${r.name}`} className={r.total ? "total" : undefined}>
                    <td>{r.name}{r.pos && <span className="pos">{r.pos}</span>}</td>
                    {s.labels.map((_, i) => <td key={i}>{r.stats[i] ?? ""}</td>)}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      })}
      {t.dnp.length > 0 && <p className="note">{"Did not play: " + t.dnp.join(", ")}</p>}
    </>
  );
}
