import { companionCall } from "./companionCall";
import { deleteFromServer } from "./libdelete";
import { parseSpace, type DeleteResult, type SpaceReply } from "../lib/freeSpace";

/** Admin only: 403 = denied, 202 = the first scan is still running. `refresh` asks for a new scan (the server rate-limits it). */
export async function fetchSpace(refresh = false, signal?: AbortSignal): Promise<SpaceReply> {
  const r = await companionCall("GET", `v1/admin/space${refresh ? "?refresh=1" : ""}`, undefined, { signal, timeoutMs: 20_000 });
  return parseSpace(r.status, r.data);
}

/** The existing per-title delete (never a bulk one). */
export async function deleteTitle(itemId: string): Promise<DeleteResult> {
  return deleteFromServer(itemId);
}
