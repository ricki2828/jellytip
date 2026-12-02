// The person's taste profile (GET /v1/me/taste), read once and shared. A server without it (404) or a signed-out person
// means null and the app behaves as it did before profiles. The unreachable case is not remembered, so the next ask retries.
import { useEffect, useState } from "react";
import { companionCall } from "./companionCall";
import { getSession } from "./jellyfin";
import { backoffMs, classifyStatus } from "../lib/retry";
import { parseProfile, type TasteProfile } from "../lib/tasteProfile";

const TTL_MS = 30 * 60 * 1000;
/** Longest anything waits on it: a slow companion must not hold up the channels. */
const WAIT_MS = 3000;

export interface ProfileAnswer {
  profile: TasteProfile | null;
  /** false = the server could not be reached in time (the answer may differ next time). */
  settled: boolean;
}

let cache: { u: string; at: number; ans: ProfileAnswer } | null = null;
let inflight: { u: string; p: Promise<ProfileAnswer> } | null = null;

async function fetchProfile(): Promise<ProfileAnswer> {
  const a = await companionCall("GET", "v1/me/taste");
  if (a.status === 200) return { profile: parseProfile((a.data as { profile?: unknown } | null)?.profile ?? a.data), settled: true };
  if (classifyStatus(a.status) === "missing") return { profile: null, settled: true }; // 404/501: no taste on this server
  if (a.status === 401 && !getSession()?.token) return { profile: null, settled: true }; // signed out
  return { profile: null, settled: false }; // 503, 401 with a session, unreachable...: not an answer, never cached, asked again
}

/** The profile, from memory when fresh. Never rejects. */
export function tasteProfile(fresh = false): Promise<ProfileAnswer> {
  const u = getSession()?.userId ?? "";
  if (!u) return Promise.resolve({ profile: null, settled: true });
  if (!fresh && cache && cache.u === u && Date.now() - cache.at < TTL_MS) return Promise.resolve(cache.ans);
  if (inflight && inflight.u === u) return inflight.p;
  const p = fetchProfile()
    .then((ans) => {
      if (ans.settled && (getSession()?.userId ?? "") === u) cache = { u, at: Date.now(), ans };
      return ans;
    })
    .catch((): ProfileAnswer => ({ profile: null, settled: false }))
    .finally(() => {
      if (inflight?.p === p) inflight = null;
    });
  inflight = { u, p };
  return p;
}

/** The profile, waiting at most WAIT_MS for it. */
export const tasteProfileSoon = (): Promise<ProfileAnswer> => Promise.race([tasteProfile(), new Promise<ProfileAnswer>((r) => setTimeout(() => r({ profile: null, settled: false }), WAIT_MS))]);

window.addEventListener("jellytip-session", () => {
  cache = null;
  inflight = null;
});

/** The answer so far: undefined while asking; `settled` false while the server hasn't really answered (it keeps asking). */
export function useTasteProfileAnswer(): ProfileAnswer | undefined {
  const [p, setP] = useState<ProfileAnswer | undefined>(undefined);
  useEffect(() => {
    let alive = true;
    let retry: number | undefined;
    let failures = 0;
    let runId = 0;
    const run = () => {
      window.clearTimeout(retry);
      const id = ++runId; // an earlier user's late answer must not land on the next one
      void tasteProfileSoon().then((a) => {
        if (!alive || id !== runId) return;
        setP(a);
        if (a.settled) failures = 0;
        else retry = window.setTimeout(run, backoffMs(++failures)); // not an answer: ask again, 5 s doubling to 5 min
      });
    };
    const onSession = () => {
      failures = 0;
      run();
    };
    run();
    window.addEventListener("jellytip-session", onSession);
    return () => {
      alive = false;
      window.clearTimeout(retry);
      window.removeEventListener("jellytip-session", onSession);
    };
  }, []);
  return p;
}

/** undefined while asking; null when there is no profile. */
export function useTasteProfile(): TasteProfile | null | undefined {
  const a = useTasteProfileAnswer();
  return a === undefined ? undefined : a.profile;
}
