// System 2030 Monochrome Editorial Critic Strip + Gold exclusively for your personal Letterboxd rating.
// Keeps source labels crisp, tabular, and color-disciplined so film stills carry all the visual color.
import type { Extras, LetterboxdMine, Score } from "../api/companion";

const fmt = (v: number) => (Number.isInteger(v) ? String(v) : v.toFixed(1));

function Chip({ s }: { s: Score }) {
  const v = s.value;
  switch (s.source) {
    case "imdb":
      return (
        <span className="critic-item" aria-label={`IMDb ${fmt(v)}`}>
          <span className="critic-mark">IMDb</span>
          <span className="critic-val">{fmt(v)}</span>
        </span>
      );
    case "rt_critic":
      return (
        <span className="critic-item" aria-label={`Rotten Tomatoes critics ${fmt(v)}%`}>
          <span className="critic-mark">RT</span>
          <span className="critic-val">{fmt(v)}%</span>
        </span>
      );
    case "rt_audience":
      return (
        <span className="critic-item" aria-label={`Rotten Tomatoes audience ${fmt(v)}%`}>
          <span className="critic-mark">AUD</span>
          <span className="critic-val">{fmt(v)}%</span>
        </span>
      );
    case "metacritic": {
      const score = Math.round(Math.min(Math.max(v, 0), 100));
      return (
        <span className="critic-item" aria-label={`Metacritic ${score}`}>
          <span className="critic-mark">MC</span>
          <span className="critic-val">{score}</span>
        </span>
      );
    }
    case "letterboxd": {
      const five = s.max && s.max > 0 ? (v / s.max) * 5 : v;
      return (
        <span className="critic-item" aria-label={`Letterboxd ${five.toFixed(1)} out of 5`}>
          <span className="critic-mark">LB</span>
          <span className="critic-val">{five.toFixed(1)}</span>
        </span>
      );
    }
    case "trakt":
      return (
        <span className="critic-item" aria-label={`Trakt ${fmt(v)}%`}>
          <span className="critic-mark">TRK</span>
          <span className="critic-val">{fmt(v)}%</span>
        </span>
      );
    default:
      return (
        <span className="critic-item">
          <span className="critic-mark">{s.label}</span>
          <span className="critic-val">{fmt(v)}</span>
        </span>
      );
  }
}

function stars(r: number): string {
  const whole = Math.floor(r);
  const half = r - whole >= 0.25;
  return whole === 0 && half ? "½" : half ? `${whole}½` : `${whole}`;
}

function Mine({ lb }: { lb: LetterboxdMine }) {
  const parts: string[] = [];
  if (lb.myRating != null) parts.push(`★ ${stars(lb.myRating)} You`);
  if (lb.liked) parts.push("♥");
  if (!parts.length) return null;
  return <span className="mine critic-you">{parts.join(" ")}</span>;
}

export function ScoreLine({ extras }: { extras: Extras | null }) {
  if (!extras) return null;
  const scores = extras.scores.slice(0, 6);
  const mine = extras.letterboxd && (extras.letterboxd.myRating != null || extras.letterboxd.liked) ? extras.letterboxd : null;
  if (!scores.length && !mine) return null;
  return (
    <div className="scores critic-strip">
      {scores.map((s, i) => (
        <span key={s.source + i} className="score">
          <Chip s={s} />
        </span>
      ))}
      {mine && (
        <span className="score">
          <Mine lb={mine} />
        </span>
      )}
    </div>
  );
}
