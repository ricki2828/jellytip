// The name of a provider episode on its tile. Providers title episodes "Show Name (2026) - S01E03", "Show Name - S01E03 - Real
// Title" or "Show Name S01E03 Real Title", so every tile of a row started with the same words. Same rule as the TV
// (JellytipIptvEpisodeName.kt). Display only: what is played, stored or sent keeps the provider's title. Pure (tested).

/** "S01E03", "s1 e3", "S01.E03", "S01E03E04", "S01E03-04"; never the start of a longer word. */
const SEASON_CODE = /^s\d{1,4}[\s._-]*e\d{1,4}(?:[\s._-]*e\d{1,4}|-\d{1,4})*(?![\p{L}\p{N}])/iu;
/** "1x03": two digits after the x, so "4x4" stays a word. */
const CROSS_CODE = /^\d{1,2}x(\d{2,3})(?![\p{L}\p{N}])/iu;
/** "Episode 3", "Ep. 3" followed by a separator or the end. */
const WORD_CODE = /^(?:episode|ep\.?)\s*(\d{1,4})(?=\s*(?:[-–—|·•:]|$))/i;
/** What stands between the parts; not the dots of "...And Goodnight". */
const LEAD_SEP = /^(?:[\s\-–—|·•:_]|\.(?!\.))+/;
const YEAR = /^\s*[([](?:19|20)\d{2}[)\]]/;
const YEAR_END = /\s*[([](?:19|20)\d{2}[)\]]\s*$/;
/** What a provider puts after the show's name. A colon belongs to a title. */
const PART_SEP = /^(?:\s+[-–—]\s|\s*[|·•])/;
const WORD = /&|[\p{L}\p{M}\p{N}]+(?:['’`][\p{L}\p{M}\p{N}]+)*/gu;
/** The TV's own pattern (JellytipIptvTitleBlock.kt): nothing but the number, with or without words and a separator before it. */
const GENERIC = /^(.*[-–·:|]\s*)?(?:(?:episode|ep\.?|e)\s*(\d+)|s\d+\s*e\d+|\d+x(\d+))$/i;

const norm = (w: string) => (w === "&" ? "and" : w.normalize("NFD").replace(/[\p{M}'’`]/gu, "").toLowerCase());

/** Index after the leading whole words of `title` that spell `want`, or null. */
function endOf(title: string, want: string): number | null {
  let got = "";
  for (const m of title.matchAll(WORD)) {
    got += norm(m[0]);
    if (got === want) return m.index + m[0].length;
    if (!want.startsWith(got)) return null;
  }
  return null;
}
/** "Anything - S01E03" is only the number again; "The Crossing - Episode 3", or "Episode 12" on episode 3, still says something. */
function onlyNumber(t: string, number: number): boolean {
  const m = GENERIC.exec(t);
  if (!m) return false;
  const said = m[2] ?? m[3];
  return said == null || (!m[1] && Number(said) === number);
}
function codeEnd(t: string, number: number): number | null {
  const s = SEASON_CODE.exec(t);
  if (s) return s[0].length;
  const m = CROSS_CODE.exec(t) ?? WORD_CODE.exec(t);
  return m && Number(m[1]) === number ? m[0].length : null;
}
function stripCode(t: string, number: number): string {
  const end = codeEnd(t, number);
  return end == null ? t : t.slice(end).replace(LEAD_SEP, "").trim();
}
function stripShow(title: string, number: number, shows: (string | null | undefined)[]): string {
  for (const show of shows) {
    const want = [...(show ?? "").replace(YEAR_END, "").matchAll(WORD)].map((m) => norm(m[0])).join("");
    const end = want ? endOf(title, want) : null;
    if (end == null) continue;
    const rest = title.slice(end).replace(/^[!?.…"”'’]+/, ""); // punctuation of the show's own name
    const year = YEAR.exec(rest);
    const after = year ? rest.slice(year[0].length) : rest;
    const bare = after.replace(LEAD_SEP, "");
    if (!bare || year || PART_SEP.test(after) || codeEnd(bare, number) != null) return bare.trim();
  }
  return title;
}

/** What is left without the show's name and the episode code at the start, or null when nothing real is left. */
export function episodeName(title: string | null | undefined, number: number, ...shows: (string | null | undefined)[]): string | null {
  const whole = (title ?? "").trim();
  let t = stripCode(stripShow(whole, number, shows), number);
  if (t !== whole) t = stripCode(stripShow(t, number, shows), number); // "S01E03 - Show Name - Real Title"
  return t && !onlyNumber(t, number) ? t : null;
}
/** "3 · Real Title" / "3. Real Title", or "Episode 3" once when the provider gave no name. */
export const episodeLine = (name: string | null, number: number, sep: string): string => (name ? `${number}${sep}${name}` : `Episode ${number}`);
