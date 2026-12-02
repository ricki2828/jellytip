// Home: a quiet "Your November on Jellytip" card in the first week of a month. It sits after the rows (never the first focus
// target, never above the hero), can be dismissed for the month, and never makes a request of its own beyond the one recap read.
import { dismissRecapCard, useRecapCard } from "../api/recap";
import { cardTitle } from "../lib/recap";
import "./RecapCard.css";

export function RecapCard() {
  const card = useRecapCard();
  if (!card) return null;
  return (
    <div className="recap-card-row">
      <section className="recap-card" aria-label={cardTitle(card.month)}>
        <strong className="recap-card-title">{cardTitle(card.month)}</strong>
        <div className="recap-card-acts">
          <a className="btn small primary" role="button" data-nav href={`#/recap?month=${card.month}`}>
            See it
          </a>
          <button className="btn small" data-nav onClick={() => dismissRecapCard(card.month)}>
            Dismiss
          </button>
        </div>
      </section>
    </div>
  );
}
