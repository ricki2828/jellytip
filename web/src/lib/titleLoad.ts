// An IPTV title's page that can't load: when to ask again, and the one sentence it says (pure; tested in web/test/titleLoad.test.ts).
// The person's place lives on our server, not with the provider, so a provider that is silent never loses it.
import { loadRetryDelay } from "./iptvSeries.ts";
import { failureMessage } from "./loadError.ts";

/** One quiet retry when the provider didn't answer: a slow answer is kept by the server and is there by then. */
export const PROVIDER_RETRY_MS = 4_000;

const providerFault = (code?: string | null): boolean => code === "provider_error" || code === "provider_auth";

/** Wait before asking again, null = stop. `show`: say what is wrong meanwhile (the server already waited for the provider). */
export function titleRetry(status: number, code: string | null | undefined, attempt: number): { wait: number | null; show: boolean } {
  if (!providerFault(code)) {
    const wait = loadRetryDelay(status, attempt);
    return { wait, show: wait == null };
  }
  return { wait: code === "provider_error" && attempt === 0 ? PROVIDER_RETRY_MS : null, show: true }; // a refused login is not asked again
}

export function titleFailure(status: number, code?: string | null): string {
  if (code === "provider_auth") return "Your IPTV provider refused the login, so this can't be opened. Your place is saved. Check the login in Settings → Live TV / IPTV.";
  if (code === "provider_error") return "Your IPTV provider isn't answering right now. Your place is saved. Try again in a minute.";
  return failureMessage(status);
}

/** A show whose episode list came back empty (a server from before 24-Dec takes a provider's half answer for one). */
export const NO_EPISODES = "Your IPTV provider didn't send the episodes. Your place is saved. Try again in a minute.";
