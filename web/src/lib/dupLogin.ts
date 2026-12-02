// Sources screen: two source rows with the same provider login share ONE connection. The server marks the LATER row with
// `duplicateOf` = the id of the earliest row it shares a login with (GET /v1/iptv/providers; not deployed everywhere yet).
// Pure; tested in test/dupLogin.test.ts. Only display names are ever shown: never a login, host, URL or digest.

interface Row {
  id: number | string;
  name: string;
  duplicateOf?: unknown;
}

/** The warning for [p], or null. Nothing when the field is absent / null / empty / not a plain id, points at itself, or names a row not in the list (or one with no name). */
export function dupLoginWarning(p: Row, list: readonly Row[]): string | null {
  const raw = p.duplicateOf;
  if (typeof raw !== "string" && typeof raw !== "number") return null; // absent, null, object, array, boolean
  const want = String(raw).trim();
  if (!want || want === String(p.id)) return null;
  const other = list.find((r) => String(r.id) === want);
  const name = typeof other?.name === "string" ? other.name.trim() : "";
  if (!name) return null;
  return `This source uses the same login as "${name}", so they share one connection.`;
}
