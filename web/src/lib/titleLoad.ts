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
  if (code === "provider_auth") return "Your IPTV provider refused the login, so this can't be opened. Any place you had is kept. Check the login in Settings → Live TV / IPTV.";
  if (code === "provider_error") return "Your IPTV provider isn't answering right now. Any place you had is kept. Try again in a minute.";
  return failureMessage(status);
}

type Loaded = { status: number; data: { code?: string } | null };

/** Asks for the title until it is there or there is nothing left to try. `failed`: what to say and when it is asked again (null = not by
 *  itself); `again`: that repeat has just gone out. Returns the stop for leaving the page: no request and no call after it. */
export function loadTitle<A extends Loaded>(ask: () => Promise<A>, on: { answer: (a: A) => void; failed: (message: string, retryAt: number | null) => void; again: () => void }): () => void {
  let alive = true;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const load = (n: number) => {
    const fail = (status: number, code?: string | null) => {
      const { wait, show } = titleRetry(status, code, n);
      if (wait != null)
        timer = setTimeout(() => {
          on.again();
          load(n + 1);
        }, wait);
      if (show) on.failed(titleFailure(status, code), wait == null ? null : Date.now() + wait);
    };
    ask().then(
      (a) => {
        if (!alive) return;
        if ((a.status === 200 && a.data) || a.status === 404) on.answer(a);
        else fail(a.status, a.data?.code);
      },
      () => alive && fail(0),
    );
  };
  load(0);
  return () => {
    alive = false;
    clearTimeout(timer);
  };
}

/** A show whose episode list came back empty (a server from before 24-Dec takes a provider's half answer for one). */
export const NO_EPISODES = "Your IPTV provider didn't send the episodes. Any place you had is kept. Try again in a minute.";
