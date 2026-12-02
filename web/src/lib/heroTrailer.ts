import { soundHoldDeadline } from "./heroRest.ts";
// Shared state of the Home hero trailer: what plays (and since when, with or without sound) so the carousel can hold its rotation,
// and the input / at-rest-trailer count the cap is measured against. A tiny external store; one Home hero is on screen at a time.
export interface HeroPlaying {
  itemId: string;
  startedAt: number;
  sound: boolean;
  /** Epoch ms when a sound-on hold gives up (clip length based; heroRest.soundHoldDeadline). */
  deadline: number;
}

let playing: HeroPlaying | null = null;
let lastInputAt = 0;
let restTrailers = 0;
const subs = new Set<() => void>();
// A snapshot: a subscriber that unsubscribes and re-subscribes while being called must not be visited again in the same emit
const emit = () => [...subs].forEach((f) => f());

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
export function setHeroPlaying(itemId: string, o: { now?: number; durationMs?: number; offsetMs?: number } = {}): () => void {
  const now = o.now ?? Date.now();
  const mine: HeroPlaying = { itemId, startedAt: now, sound: false, deadline: soundHoldDeadline(now, o.durationMs ?? NaN, o.offsetMs ?? 0) };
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

/** A new person (or a sign-out): no trailer, no count, no remembered input. */
export function resetHeroTrailer(emitToo = false) {
  playing = null;
  lastInputAt = 0;
  restTrailers = 0;
  if (emitToo) emit();
}
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => resetHeroTrailer(true));

/** Test hook. */
export function resetHeroTrailerForTest() {
  resetHeroTrailer();
  subs.clear();
}

let installed = false;
/** Listen for input once for the page's life (capture, passive; never consumes). Mouse movement is not input (hover only holds the hero). */
export function installHeroInput() {
  if (installed || typeof window === "undefined") return;
  installed = true;
  for (const e of ["keydown", "pointerdown", "touchstart", "wheel"] as const) window.addEventListener(e, () => noteHeroInput(), { capture: true, passive: true });
}
