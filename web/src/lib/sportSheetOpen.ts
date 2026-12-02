// Whether a full scorecard / box score sheet is open (a tiny external store). The player reads it so the full-time card waits
// for the sheet to close, as on TV (GameStateLogic.fullTimeCardDue). Tested in web/test/sportSheets.test.ts.
let open = 0;
const subs = new Set<() => void>();
const emit = () => subs.forEach((f) => f());
export const sportSheetSubscribe = (f: () => void) => (subs.add(f), () => void subs.delete(f));
export const sportSheetIsOpen = () => open > 0;
/** Mark one sheet open; the returned function marks it closed (once). */
export function markSportSheetOpen(): () => void {
  let on = true;
  open++;
  emit();
  return () => {
    if (!on) return;
    on = false;
    open = Math.max(0, open - 1);
    emit();
  };
}
/** The page step for Up / Down inside the sheet: 80% of the visible body, never under 260 px (TV sheetScrollStep). */
export const sheetScrollStep = (viewportPx: number): number => Math.max(260, viewportPx * 0.8);
