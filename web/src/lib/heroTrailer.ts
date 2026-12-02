// Shared state of the Home hero trailer: what plays (and since when, with or without sound) so the carousel can hold its rotation,
// and the input / at-rest-trailer count the cap is measured against. A tiny external store; one Home hero is on screen at a time.
export interface HeroPlaying {
  itemId: string;
  startedAt: number;
  sound: boolean;
}

let playing: HeroPlaying | null = null;
let lastInputAt = 0;
let restTrailers = 0;
const subs = new Set<() => void>();
const emit = () => subs.forEach((f) => f());

export const heroSubscribe = (f: () => void) => (subs.add(f), () => void subs.delete(f));
export const heroPlaying = () => playing;
export const heroLastInputAt = () => lastInputAt;
export const heroRestTrailers = () => restTrailers;

/** Any key, pointer or touch input: Home is not at rest, and the at-rest trailer count starts again. */
export function noteHeroInput(now = Date.now()) {
  lastInputAt = now;
  const changed = restTrailers !== 0;
  restTrailers = 0;
  if (changed) emit(); // a cap that was holding autoplay back may lift
}
/** An at-rest (autoplayed) trailer started. */
export function noteRestTrailer() {
  restTrailers++;
}

/** The hero's trailer for `itemId` is playing; the returned function clears it (only if it is still this one). */
export function setHeroPlaying(itemId: string, now = Date.now()): () => void {
  const mine: HeroPlaying = { itemId, startedAt: now, sound: false };
  playing = mine;
  emit();
  return () => {
    if (playing === mine) {
      playing = null;
      emit();
    }
  };
}
export function setHeroSound(itemId: string, sound: boolean) {
  if (!playing || playing.itemId !== itemId || playing.sound === sound) return;
  playing.sound = sound; // same object: the owner's clear function still matches it
  emit();
}

/** Test hook. */
export function resetHeroTrailer() {
  playing = null;
  lastInputAt = 0;
  restTrailers = 0;
  subs.clear();
}

let installed = false;
/** Listen for input once for the page's life (capture, passive; never consumes). Mouse movement is not input (hover only holds the hero). */
export function installHeroInput() {
  if (installed || typeof window === "undefined") return;
  installed = true;
  for (const e of ["keydown", "pointerdown", "touchstart", "wheel"] as const) window.addEventListener(e, () => noteHeroInput(), { capture: true, passive: true });
}
