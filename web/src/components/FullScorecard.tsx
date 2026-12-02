// Cricket full scorecard sheet (TV JellytipFullScorecard.kt): innings tabs, batting, extras, did not bat, fall of wickets, bowling.
import { useState } from "react";
import { fullTabIndex, fullTabLabel, type FullCard, type FullInnings } from "../lib/sportSheets";
import { SportSheet } from "./SportSheet";

export function FullScorecardSheet({ card, onClose }: { card: FullCard; onClose: () => void }) {
  // Selection is the innings number, so a new innings arriving at the front does not move it
  const [n, setN] = useState<number | null>(null);
  const tab = fullTabIndex(card, n);
  const tabs = card.innings.map((i) => ({ key: String(i.n), label: fullTabLabel(i) + (i.current ? " *" : "") }));
  const i = card.innings[tab];
  return (
    <SportSheet title="Full scorecard" hint="◀ ▶ innings · Back closes" tabs={tabs} tab={tab} onTab={(k) => setN(card.innings[k]?.n ?? null)} onClose={onClose}>
      <Innings i={i} />
    </SportSheet>
  );
}

function Innings({ i }: { i: FullInnings }) {
  const total = [i.score, i.overs ? `(${i.overs} ov)` : null].filter(Boolean).join(" ");
  const c = (v: string | null) => v ?? "";
  return (
    <>
      <p className="sportsheet-title">
        {i.title}
        <b>{total}</b>
        {i.result && <span>{i.result}</span>}
        {i.target && <span>target {i.target}</span>}
      </p>
      <table>
        {i.batting.length > 0 && (
          <>
            <thead>
              <tr><th>Batter</th><th style={{ textAlign: "left" }}> </th><th>R</th><th>B</th><th>4s</th><th>6s</th><th>SR</th></tr>
            </thead>
            <tbody>
              {i.batting.map((b) => (
                <tr key={b.name} className={b.atCrease ? "strong" : undefined}>
                  <td>{b.name + (b.atCrease ? " *" : "")}</td>
                  <td className={`out${b.out === "not out" ? " no" : ""}`}>{b.out}</td>
                  <td>{c(b.runs)}</td><td>{c(b.balls)}</td><td>{c(b.fours)}</td><td>{c(b.sixes)}</td><td>{c(b.sr)}</td>
                </tr>
              ))}
            </tbody>
          </>
        )}
        <tbody>
          {i.extras && <tr className="muted"><td>Extras</td><td className="out" colSpan={6}>{i.extras}</td></tr>}
          <tr className="strong"><td>Total</td><td className="out" colSpan={6}>{total}</td></tr>
        </tbody>
      </table>
      {i.didNotBat.length > 0 && <p className="note">{(i.current ? "Yet to bat: " : "Did not bat: ") + i.didNotBat.join(", ")}</p>}
      {i.fow.length > 0 && (
        <>
          <h4>Fall of wickets</h4>
          <p className="note fow">{i.fow.map((f) => `${f.wicket ?? "?"}-${f.runs ?? "?"} (${[f.name, f.overs ? `${f.overs} ov` : null].filter(Boolean).join(", ")})`).join("   ")}</p>
        </>
      )}
      {i.bowling.length > 0 && (
        <>
          <h4>Bowling</h4>
          <table>
            <thead>
              <tr><th>Bowler</th><th>O</th><th>M</th><th>R</th><th>W</th><th>Econ</th></tr>
            </thead>
            <tbody>
              {i.bowling.map((b) => (
                <tr key={b.name}><td>{b.name}</td><td>{c(b.overs)}</td><td>{c(b.maidens)}</td><td>{c(b.runs)}</td><td>{c(b.wickets)}</td><td>{c(b.econ)}</td></tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </>
  );
}
