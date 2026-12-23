// Opening something whose address has to be looked up first (pure; tested in web/test/openLater.test.ts). Leaving the page, new
// words or another tap drop it: nothing opens over what the person is doing now. A slow or failed lookup opens the fallback.

/** Longest wait before the fallback opens. */
export const OPEN_MS = 4000;

export class OpenLater {
  private go: (path: string) => void;
  private ms: number;
  private end: (() => void) | null = null;

  constructor(go: (path: string) => void, ms = OPEN_MS) {
    this.go = go;
    this.ms = ms;
  }

  /** `done`: it has opened, or was dropped (the button is itself again). */
  open(path: Promise<string>, fallback: string, done?: () => void): void {
    this.cancel();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const end = () => {
      clearTimeout(timer);
      this.end = null;
      done?.();
    };
    this.end = end;
    const land = (to: string) => {
      if (this.end !== end) return;
      end();
      this.go(to);
    };
    timer = setTimeout(() => land(fallback), this.ms);
    path.then(land, () => land(fallback));
  }

  cancel(): void {
    this.end?.();
  }

  /** Drops what is waiting when one of these happens. Returns the way to stop listening. */
  dropOn(target: EventTarget, events: readonly string[]): () => void {
    const drop = () => this.cancel();
    for (const e of events) target.addEventListener(e, drop);
    return () => events.forEach((e) => target.removeEventListener(e, drop));
  }
}
