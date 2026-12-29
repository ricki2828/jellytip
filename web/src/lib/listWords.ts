// The words for the person's own list on rows, buttons and messages: change them here and nowhere else (test/listWords.test.ts).
// The tab in Movies and Shows and its page heading use them too (lib/navModel, lib/myList). One word on the TV, the phone and the web.
const NAME = "My list";
const INLINE = "my list"; // inside a sentence
const FILMS = "Movies"; // the server's row is "My list · Films"

export const LIST_WORDS = {
  name: NAME,
  add: `+ ${NAME}`,
  addTo: `Add to ${INLINE}`,
  isIn: `In ${INLINE}`,
  failed: `Couldn't update ${INLINE}. Try again.`,
};

/** The title of a row the server calls "My list…". */
export const listRowTitle = (title: string): string => title.replace(/^my list/i, NAME).replace(/ · films$/i, ` · ${FILMS}`);
