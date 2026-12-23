// The one clock of the app: "7:40 pm", in the device's own zone, whatever language the browser is set to (the TV shows the same).

export function clock(ms: number): string {
  const d = new Date(ms);
  const h = d.getHours();
  return `${h % 12 === 0 ? 12 : h % 12}:${String(d.getMinutes()).padStart(2, "0")} ${h < 12 ? "am" : "pm"}`;
}
/** The same from Unix seconds, as the companion sends them. */
export const clockS = (s: number): string => clock(s * 1000);
/** "Sat 26 Dec, 7:40 pm" from Unix seconds. */
export const dayClockS = (s: number): string => `${new Date(s * 1000).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short" }).replace(",", "")}, ${clockS(s)}`;
