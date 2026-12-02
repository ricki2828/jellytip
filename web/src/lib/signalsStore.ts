// Thumbs / "not interested" remembered on this device are PER PERSON (pure; tested in web/test/signalsStore.test.ts):
// a second person signing in on the same browser must never see the first one's reactions.
export type Signal = { thumb?: 1 | -1; notInterested?: boolean };
export interface KV {
  getItem(k: string): string | null;
  setItem(k: string, v: string): void;
  removeItem(k: string): void;
}
export const LEGACY_SIGNALS_KEY = "jellytip.signals"; // before per-person keys: whose it was is unknown, so it is dropped
export const signalsKey = (uid: string | null | undefined): string | null => (uid ? `jellytip.signals.${uid}` : null);

export function readSignals(store: KV, uid: string | null | undefined): Record<string, Signal> {
  const k = signalsKey(uid);
  if (!k) return {};
  try {
    const v: unknown = JSON.parse(store.getItem(k) ?? "{}");
    return v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, Signal>) : {};
  } catch {
    return {};
  }
}

/** Saves one person's signals (bounded to the newest `max`); nothing is written without a person. */
export function writeSignals(store: KV, uid: string | null | undefined, signals: Record<string, Signal>, max = 2000): void {
  const k = signalsKey(uid);
  if (!k) return;
  const keys = Object.keys(signals);
  for (const x of keys.slice(0, Math.max(0, keys.length - max))) delete signals[x];
  store.setItem(k, JSON.stringify(signals));
}

export const dropLegacySignals = (store: KV): void => store.removeItem(LEGACY_SIGNALS_KEY);

/** An answer or event may only land for the person who started it: both known and the same. */
export const sameOwner = (started: string | null | undefined, now: string | null | undefined): boolean => !!started && started === now;
