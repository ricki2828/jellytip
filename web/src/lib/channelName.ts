// A provider's channel name as a person reads it. Names come with country marks, dates, decorations and raised letters, in many
// shapes. Display only: rules that look for words in a name get it as sent. The same rules as the TV's ChannelName.kt.

/** Where the provider keeps the channel (a country between bars, "US| ", "CA EN: ", "(AU) ", "VIP: "), not its name. */
const LEAD = /^\s*(?:\|+\s*[A-Z]{2,7}\s*\|+|\([A-Z]{2}\)|(?:USA|VIP|[A-Z]{2}(?:-[A-Z]| [A-Z]{2})?)\s*[|:])\s*/;
const STAMP = /\(\d{4}-\d{2}-\d{2}[^)]*\)/g;
/** "@ Jan 1 8:00 PM": the provider's own time zone, so it would be read wrong. */
const AT = /\s@\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2}\s+\d{1,2}:\d{2}\s*[AP]M\b/g;
const DECORATION = /[\u25C9\u272A\u2726]|#{2,}/g;
/** "Storm v Broncos :ORB  04": the feed stands behind the game. */
const FEED = /(?:^|\s):\s*(?=\p{L})/gu;
/** "ORB: ORB TV" */
const TWICE = /^([A-Za-z0-9]+)\s*:\s*(?=\1\b)/;
const GAME = /\svs?\.?\s/i;
const SEP = " · ";

/** The name without the provider's marks; the name as sent when nothing would be left. A dash is part of a name ("ABC - One",
 * "TV-3"), so it stays. Cleaning twice changes nothing. */
export function plainName(name: string): string {
  const s = name
    .replace(/\p{Lm}+/gu, (m) => m.normalize("NFKC"))
    .replace(STAMP, " ")
    .replace(AT, " ")
    .replace(DECORATION, " ")
    .replace(LEAD, "")
    .replace(LEAD, "")
    .replace(TWICE, "")
    .replace(FEED, "|");
  const parts = s.split("|").map((p) => p.replace(/\s+/g, " ").replace(/^[ \-·:]+|[ \-·:]+$/g, "")).filter(Boolean);
  return parts.join(SEP) || name.trim();
}

/** On a game's own sheet: the feed without the game's name again. "ORB US 17| Storm vs. Broncos" -> "ORB US 17". */
export function feedName(name: string): string {
  const s = plainName(name);
  return s.split(SEP).filter((p) => !GAME.test(p)).join(SEP) || s;
}

/** The marks in front of a name, both when there are two: "VIP: US| ORB" -> "VIP US". */
const country = (name: string): string => {
  const marks: string[] = [];
  for (let s = name; marks.length < 2; ) {
    const m = LEAD.exec(s)?.[0];
    if (!m) break;
    marks.push(m.replace(/[^A-Z-]/g, ""));
    s = s.slice(m.length);
  }
  return marks.join(" ");
};

/** [feedName] of one channel in a list to choose from. Two that read the same get their country when that tells them apart: "ORB HD (US)". */
export function feedIn(name: string, all: readonly { name: string }[]): string {
  const s = feedName(name);
  const c = country(name);
  return c && new Set(all.filter((x) => feedName(x.name) === s).map((x) => country(x.name))).size > 1 ? `${s} (${c})` : s;
}
