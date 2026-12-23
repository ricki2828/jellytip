// Why a title can't be added, in plain words (pure; tested in web/test/getItText.test.ts). The server's `reason` is free text with
// no code (companion request.py); one it doesn't know is shown as sent.
export function refusalText(code: number, b: { reason?: string | null; error?: string | null; code?: string | null }): string {
  if (code === 0) return "Can't reach the server. Check your connection and try again.";
  if (code === 401) return "You're signed out. Sign in again to add titles.";
  if (code === 403) return "This profile can't add titles.";
  const why = b.reason ?? b.error ?? "";
  let m = /^you have used your (\d+) requests/i.exec(why);
  if (m) return `You've added ${m[1]} titles today, which is the most for one person. Try again tomorrow.`;
  m = /^daily request limit reached \((\d+)/i.exec(why);
  if (m) return `${m[1]} titles have been added today, which is the most for everyone together. Try again tomorrow.`;
  m = /(\d+) GB would leave (-?\d+) GB free.*minimum (\d+) GB/i.exec(why);
  if (m) return `There isn't enough space for this. It needs about ${m[1]} GB, and ${m[3]} GB must stay free.`;
  if (/could not read free space/i.test(why)) return "The server can't check how much space is left. Try again later.";
  if (/^already requested or in the library/i.test(why)) return "Already in the library or on its way.";
  if (code === 404) return "The server doesn't know this title.";
  if (code >= 500) return "The server couldn't add it. Try again later.";
  return why || `The server said no (${code}).`;
}

/** What a title's request is at, in words; null when nothing was asked for. */
export function stateText(state?: string | null, progress?: number | null): string | null {
  switch (state) {
    case "in_library":
      return "In library";
    case "requested":
      return "Requested";
    case "downloading":
      return progress != null ? `Downloading ${progress}%` : "Downloading";
    default:
      return null;
  }
}
