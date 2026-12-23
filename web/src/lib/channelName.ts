/** The channel's name without the country in front ("UK: " / "NZ | "), which would fill the narrow phone column. A dash is part
 * of a name ("BBC - One", "TV-3"), so it stays. Display only. */
export const plainName = (name: string): string => name.replace(/^[A-Z]{2,3}\s*[|:]\s*/, "") || name;
