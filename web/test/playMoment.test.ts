// Play on a phone (src/lib/playMoment.ts): whatever happens while the jelly rises, the player opens once or not at all, and
// nothing is left that would hold taps or keys. The kit's drawing is a stand-in here; kitPlay.test.ts has the real one.
import { beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { rolldown } from "rolldown";

const g = globalThis as Record<string, any>;
const stubs: Record<string, string> = {
  "../kit/play.ts": "export const createPlayMoment = () => globalThis.__t.moment();",
  "./device.ts": "export const isPhone = () => globalThis.__t.phone;",
  "./router.ts": "export const go = (p) => globalThis.__t.went.push(p);",
  "../screens/Player": "export default null;",
};
const bundle = await rolldown({
  input: new URL("../src/lib/playMoment.ts", import.meta.url).pathname,
  plugins: [{ name: "stubs", resolveId: (id) => (id in stubs ? `\0${id}` : null), load: (id) => (id.startsWith("\0") && stubs[id.slice(1)] ? { code: stubs[id.slice(1)], moduleType: "js" } : null) }],
});
const code = (await bundle.generate({ format: "cjs", codeSplitting: false } as any)).output[0].code;
await bundle.close();

let t: any;
let listeners: [string, (e: any) => void][];
let playFrom: (icon: Element | null, path: string) => void;
const send = (type: string, e: any = {}) => [...listeners].filter(([k]) => k === type).forEach(([, f]) => f(e));
const key = (k: string, more = {}) => {
  const e = { key: k, stopped: 0, preventDefault: () => e.stopped++, stopImmediatePropagation: () => e.stopped++, ...more };
  send("keydown", e);
  return e;
};

beforeEach(() => {
  listeners = [];
  const classes = new Set<string>();
  t = g.__t = {
    phone: true,
    went: [],
    classes,
    broken: false,
    surfaces: 0,
    covered: null as null | (() => void),
    moment: () => ({
      play(_: unknown, onCovered: () => void) {
        if (t.covered) return false;
        t.covered = onCovered;
        if (t.broken) throw new Error("no drawing");
        return true;
      },
      cancel() {
        const f = t.covered;
        t.covered = null;
        f?.();
      },
    }),
  };
  g.window = {
    addEventListener: (k: string, f: any) => listeners.push([k, f]),
    removeEventListener: (k: string, f: any) => (listeners = listeners.filter((l) => l[0] !== k || l[1] !== f)),
  };
  g.document = { body: { append: () => t.surfaces++ }, createElement: () => ({ classList: { add: (c: string) => classes.add(c), remove: (c: string) => classes.delete(c) }, remove() {} }) };
  const module = { exports: {} as any };
  new Function("module", "exports", "require", code)(module, module.exports, () => ({}));
  playFrom = module.exports.playFrom;
});
const atRest = () => {
  assert.equal(listeners.length, 0, "no listener left");
  assert.equal(t.classes.size, 0, "taps go through again");
};
const cover = () => {
  const f = t.covered;
  t.covered = null;
  f();
};

test("on a phone the player opens once, when the page is covered", () => {
  playFrom(null, "/play/a");
  assert.deepEqual(t.went, []);
  assert.ok(t.classes.has("rising"));
  playFrom(null, "/play/a");
  cover();
  assert.deepEqual(t.went, ["/play/a"]);
  atRest();
});

test("anything but a phone opens at once and draws nothing", () => {
  t.phone = false;
  playFrom(null, "/play/a");
  assert.deepEqual(t.went, ["/play/a"]);
  assert.equal(t.surfaces, 0);
});

test("the app's Back while it rises: the page stays, the player never opens, and Play works again", () => {
  playFrom(null, "/play/a");
  assert.equal(key("Escape").stopped, 2, "nobody else acts on it");
  assert.deepEqual(t.went, []);
  atRest();
  playFrom(null, "/play/a");
  cover();
  assert.deepEqual(t.went, ["/play/a"]);
});

test("other keys do not reach the page under the jelly; the browser's own do", () => {
  playFrom(null, "/play/a");
  assert.equal(key("Enter").stopped, 2);
  assert.equal(key("r", { ctrlKey: true }).stopped, 0);
  cover();
  assert.deepEqual(t.went, ["/play/a"]);
});

test("the page changes while it rises: the player does not open over it", () => {
  playFrom(null, "/play/a");
  send("hashchange");
  assert.deepEqual(t.went, []);
  atRest();
});

test("a drawing that throws: Play plays, and so does the next Play", () => {
  t.broken = true;
  playFrom(null, "/play/a");
  playFrom(null, "/play/b");
  assert.deepEqual(t.went, ["/play/a", "/play/b"]);
  atRest();
});
