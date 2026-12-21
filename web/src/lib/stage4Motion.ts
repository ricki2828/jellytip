// Stage 4: small pure helpers for the live-sport motion (hero cross-slide, press scale). No DOM.
export const HERO_SLIDE_PX = 36;
export const PRESS_SCALE = 0.97;

/** Keyframes for the hero's cross-slide in: new game enters from the side the user is moving toward (dir 1 = next). */
export function heroSlideKeyframes(dir: 1 | -1): Keyframe[] {
  const x = dir === -1 ? -HERO_SLIDE_PX : HERO_SLIDE_PX;
  return [
    { transform: `translate3d(${x}px, 0, 0)`, opacity: 0 },
    { transform: "translate3d(0, 0, 0)", opacity: 1 },
  ];
}
