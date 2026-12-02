// Which element owns the arrow keys while a sheet is open (pure; tested in web/test/spatialScope.test.ts).

/**
 * What counts as an open sheet / dialog that owns the arrow keys: anything marked [data-modal], and every role="dialog"
 * sheet except the player's side panels and cards (live drawer, delay popover, catch-up cards), which share the screen
 * with the player's own keys. Pure and exported so it is tested.
 */
export const MODAL_SELECTOR = '[data-modal], [role="dialog"]:not(.live-drawer):not(.delay-pop):not(.cu-wrap)';
/** Several can be open at once (a sheet over a sheet): the one added last is on top. */
export const topmost = <T>(open: readonly T[]): T | null => (open.length ? open[open.length - 1]! : null);

