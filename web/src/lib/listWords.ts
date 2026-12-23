// The words for the person's own list on rows, buttons and messages: change them here and nowhere else (test/listWords.test.ts).
// The tab in Movies and Shows and its page heading are named Favorites on their own (lib/navModel, lib/myList).
const NAME = "Favorites";
const INLINE = "Favorites"; // inside a sentence
const FILMS = "Movies"; // the server's row is "My list · Films"

export const LIST_WORDS = {
  name: NAME,
  add: `+ ${NAME}`,
  addTo: `Add to ${INLINE}`,
  isIn: `In ${INLINE}`,
  failed: `Couldn't update ${NAME}. Try again.`,
};

/** The title of a row the server calls "My list…". */
export const listRowTitle = (title: string): string => title.replace(/^my list/i, NAME).replace(/ · films$/i, ` · ${FILMS}`);
