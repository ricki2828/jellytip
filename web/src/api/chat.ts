// The chat service behind Search's helper (POST /v1/ask/chat), through companionCall (native HTTP in the phone app).
import { companionCall as call } from "./companionCall";
import type { Call } from "../lib/askChat";

/** A chat turn: the server allows the AI 6 s; the phone's native timeout must not cut it at its 8 s default. */
const CHAT_TIMEOUT_MS = 12_000;

/** /v1/ask/chat answered 404 (chat switched off on the server): remembered for the session, the helper hides. */
export const chatState = { off: false };
if (typeof window !== "undefined") window.addEventListener("jellytip-session", () => (chatState.off = false));

export const chatCall: Call = (method, path, body, opts) => call(method, path, body, { ...opts, timeoutMs: CHAT_TIMEOUT_MS });
