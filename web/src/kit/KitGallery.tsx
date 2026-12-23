import { JtIcon } from "./JtIcon.tsx";
import { JT_ICONS, JT_ICON_NAMES, type JtIconData, type JtIconName } from "./icons.gen.ts";
import { JT_DURATIONS, JT_EASINGS, JT_RADII } from "./tokens.gen.ts";
import "./kit.css";

const TOKENS: [string, string][] = [
  ...Object.entries(JT_DURATIONS).map(([k, v]): [string, string] => [k, `${v} ms`]),
  ...Object.entries(JT_EASINGS).map(([k, v]): [string, string] => [`${k} easing`, v]),
  ...Object.entries(JT_RADII).map(([k, v]): [string, string] => [`${k} radius`, `${v} px`]),
];

const isSpot = (name: JtIconName) => (JT_ICONS[name] as JtIconData).viewBox[2] !== 24;

/**
 * Every icon at 16 (its small drawing), 24 and 48 px, off above on, on the void and on the cream focus fill; then the spot
 * drawings and the tokens. Not in the router.
 */
export function KitGallery() {
  return (
    <section className="jt-gallery">
      <h2>Icons</h2>
      <ul>
        {JT_ICON_NAMES.filter((n) => !isSpot(n)).map((name) => (
          <li key={name}>
            <div className="jt-gallery-pair">
              {["void", "cream"].map((ground) => (
                <div key={ground} className={ground}>
                  {[false, true].map((on) => (
                    <span key={String(on)}>
                      {[16, 24, 48].map((size) => (
                        <JtIcon key={size} name={name} size={size} on={on} />
                      ))}
                    </span>
                  ))}
                </div>
              ))}
            </div>
            <div className="jt-gallery-name">{name}</div>
          </li>
        ))}
      </ul>
      <h2>Spot drawings</h2>
      <ul>
        {JT_ICON_NAMES.filter(isSpot).map((name) => (
          <li key={name}>
            <JtIcon name={name} size={120} />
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
