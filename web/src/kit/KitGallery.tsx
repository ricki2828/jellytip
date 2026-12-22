import { JtIcon } from "./JtIcon.tsx";
import { JT_ICON_NAMES } from "./icons.gen.ts";
import { JT_DURATIONS, JT_EASINGS, JT_RADII } from "./tokens.gen.ts";
import "./kit.css";

const TOKENS: [string, string][] = [
  ...Object.entries(JT_DURATIONS).map(([k, v]): [string, string] => [k, `${v} ms`]),
  ...Object.entries(JT_EASINGS).map(([k, v]): [string, string] => [`${k} easing`, v]),
  ...Object.entries(JT_RADII).map(([k, v]): [string, string] => [`${k} radius`, `${v} px`]),
];

/** Every kit drawing at 24 and 48 px on the void and on the cream focus fill, then the tokens. Not in the router. */
export function KitGallery() {
  return (
    <section className="jt-gallery">
      <h2>Icons</h2>
      <ul>
        {JT_ICON_NAMES.map((name) => (
          <li key={name}>
            <div className="jt-gallery-pair">
              {["void", "cream"].map((ground) => (
                <span key={ground} className={ground}>
                  <JtIcon name={name} size={24} />
                  <JtIcon name={name} size={48} />
                </span>
              ))}
            </div>
            <div className="jt-gallery-name">{name}</div>
          </li>
        ))}
      </ul>
      <h2>Tokens</h2>
      <dl>
        {TOKENS.map(([k, v]) => (
          <div key={k}>
            <dt>{k}</dt>
            <dd>{v}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}
