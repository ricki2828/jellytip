// The library's own items behind Search's tiles (pictures, watched marks), kept for the session, for one person at a time (pure;
// tested in web/test/itemStore.test.ts). An answer that comes after a profile switch belongs to nobody here and is dropped.

const norm = (id: string) => id.toLowerCase().replace(/-/g, "");

export class ItemStore<T extends { Id: string }> {
  private user: () => string;
  private who = "";
  private items = new Map<string, T>();
  private lost = new Set<string>();

  constructor(user: () => string) {
    this.user = user;
  }

  private mine(): void {
    if (this.who === this.user()) return;
    this.who = this.user();
    this.items = new Map();
    this.lost = new Set();
  }

  get(id: string): T | undefined {
    this.mine();
    return this.items.get(norm(id));
  }

  /** The server doesn't give this person the item (deleted, or not theirs to see). */
  gone(id: string): boolean {
    this.mine();
    return this.lost.has(norm(id));
  }

  /** `asker`: whose items these are (the person when they were asked for). */
  keep(list: T[], asker: string): void {
    if (asker !== this.user()) return;
    this.mine();
    for (const i of list) this.items.set(norm(i.Id), i);
  }

  /** Fetches the ones not known yet. False: nothing changed. */
  async load(ids: string[], fetch: (ids: string[]) => Promise<T[]>): Promise<boolean> {
    const asker = this.user();
    const missing = ids.filter((id) => !this.get(id) && !this.gone(id));
    if (!missing.length) return false;
    const list = await fetch(missing).catch(() => null); // failed: the tiles keep their titles
    if (!list || asker !== this.user()) return false;
    this.keep(list, asker);
    for (const id of missing) if (!this.get(id)) this.lost.add(norm(id));
    return true;
  }
}
