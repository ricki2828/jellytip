// How big a picture a hero needs. A cover image is cut to its box, so a tall phone hero (72svh) is filled by the picture's
// HEIGHT: asking by the screen's width gave a phone 800 px where about 3,000 fill the box, stretched almost 4 times.
// Pure; tested in web/test/heroSize.test.ts.

export interface HeroView {
  w: number;
  h: number;
  dpr: number;
  saveData?: boolean;
  /** A touch screen (the phone layout also covers a phone on its side). */
  coarse?: boolean;
}

/** The widest hero ever asked for: the companion warms this size for every hero title (imgwarm.py), so it is there at once. */
export const HERO_MAX_WIDTH = 1920;
const STEP = 160; // few distinct sizes: they are cached by size
/** The phone layout, as in styles.css: (max-width: 760px), (hover: none) and (pointer: coarse) and (max-height: 520px). */
const isPhone = (v: HeroView) => v.w <= 760 || (!!v.coarse && v.h <= 520);

/** The drawn height of the hero's picture (styles.css .hero / .details-hero .backdrop). */
export function heroHeight(v: HeroView, details: boolean): number {
  const phone = isPhone(v);
  if (!details) return phone ? Math.max(420, v.h * 0.72) : Math.max(460, v.h * 0.78);
  return phone ? Math.min(v.w * 0.66, v.h * 0.48) : Math.max(520, v.h * 0.92);
}

/** The width a 16:9 picture needs to fill the hero sharply; at most HERO_MAX_WIDTH. Save-Data: by the screen's width only. */
export function heroWidth(v: HeroView, details = false): number {
  const dpr = Math.max(1, v.dpr || 1);
  const css = v.saveData ? v.w : Math.max(v.w, (heroHeight(v, details) * 16) / 9);
  const px = css * (v.saveData ? Math.min(dpr, 2) : dpr);
  return Math.min(HERO_MAX_WIDTH, Math.max(STEP, Math.ceil(px / STEP) * STEP)) || HERO_MAX_WIDTH;
}

export function heroView(): HeroView {
  const c = (navigator as Navigator & { connection?: { saveData?: boolean } }).connection;
  return { w: window.innerWidth, h: window.innerHeight, dpr: window.devicePixelRatio || 1, saveData: c?.saveData === true, coarse: window.matchMedia?.("(hover: none) and (pointer: coarse)").matches };
}

const TMDB = /^(https:\/\/image\.tmdb\.org\/t\/p\/)([^/]+)(\/[^/?#]+)$/;
const FULL = "w1920_and_h1080_bestv2";

/** A TMDB picture in a size that fills `need` px; anything else (the companion's own proxy) is left as it is. Never smaller than sent. */
export function tmdbHero(url: string | null, need: number, poster = false): string | null {
  const m = url ? TMDB.exec(url) : null;
  if (!m) return url;
  const sent = /^w(\d+)$/.exec(m[2]);
  if (!sent) return url; // already the full size
  const has = Number(sent[1]);
  if (need <= has) return url;
  // (a poster is never cut to 16:9 by TMDB: 1280 is its largest)
  if (need <= 780) return `${m[1]}w780${m[3]}`;
  if (need <= 1280 || poster) return `${m[1]}w1280${m[3]}`;
  return `${m[1]}${FULL}${m[3]}`;
}

/** The picture to load: the wanted one, or its fallback once the wanted one has failed. */
export const pictureToLoad = (wanted: string | null, fallback: string | null, failed: string | null): string | null => (wanted && failed === wanted && fallback ? fallback : wanted);

/** What to remember when `tried` did not load: only the wanted picture. A failed fallback changes nothing, so nothing is asked for again. */
export const failedAfter = (failed: string | null, wanted: string | null, tried: string): string | null => (tried === wanted ? wanted : failed);
