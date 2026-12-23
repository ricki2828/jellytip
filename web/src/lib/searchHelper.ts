// "Can't think of the name?" under the results (pure; tested in web/test/searchHelper.test.ts): the one door to the chat service.
// Nothing is sent before the row is tapped, not even a warm-up. The turn rules are lib/askChat's; this only opens, sends and closes.
import { applyBusy, applyError, applyResponse, ChatSender, emptyState, retry, startOver, submitText, tapChip, type Call, type ChatBody, type ChatState, type Op } from "./askChat.ts";
import { tidy } from "./searchRun.ts";

export interface HelperState {
  open: boolean;
  /** Chat is switched off on the server (it answered 404): the row goes away. */
  off: boolean;
  chat: ChatState;
}
export const emptyHelper = (off = false): HelperState => ({ open: false, off, chat: emptyState() });
const MIN_LETTERS = 2;

export class SearchHelper {
  state: HelperState;
  private sender: ChatSender;
  private onChange: (s: HelperState) => void;
  private again: ReturnType<typeof setTimeout> | null = null;

  constructor(call: Call, onChange: (s: HelperState) => void, from: HelperState = emptyHelper()) {
    this.sender = new ChatSender(call);
    this.onChange = onChange;
    this.state = from;
  }

  /** The row was tapped. With words in the box they are sent; with an empty box only the "describe it" line opens. */
  tap(words: string): void {
    if (this.state.open || this.state.off) return;
    this.set({ open: true });
    if (tidy(words).length >= MIN_LETTERS) this.describe(words);
  }

  /** A description, or a refinement of the last one. False when it was not taken (a turn is out). */
  describe(text: string): boolean {
    return this.go(this.state.open ? submitText(this.state.chat, text) : null);
  }
  change(op: Op): void {
    this.go(tapChip(this.state.chat, op));
  }
  retry(): void {
    this.go(retry(this.state.chat));
  }

  /** The way back: only the results. Also when the words in the box change: suggestions for other words don't stay. */
  close(): void {
    if (!this.state.open) return;
    this.stop();
    this.set({ open: false, chat: startOver(this.state.chat) });
  }

  stop(): void {
    if (this.again) clearTimeout(this.again);
    this.again = null;
    this.sender.cancel();
  }

  /** What to keep for Back: a turn that was out becomes a Retry, never re-sent by itself. */
  snapshot(): HelperState {
    const { chat } = this.state;
    return { ...this.state, chat: chat.pending ? applyError(chat, chat.rev, 0).state : chat };
  }

  private set(p: Partial<HelperState>): void {
    this.state = { ...this.state, ...p };
    this.onChange(this.state);
  }

  private go(r: { state: ChatState; body: ChatBody } | null): boolean {
    if (!r) return false;
    if (this.again) clearTimeout(this.again);
    this.again = null;
    this.set({ chat: r.state });
    void this.send(r.body);
    return true;
  }

  private async send(body: ChatBody): Promise<void> {
    const out = await this.sender.send(body);
    if (out.kind === "aborted" || !this.state.open) return;
    if (out.kind === "error") {
      const e = applyError(this.state.chat, body.rev, out.status);
      if (e.state.error === "off") return this.set({ open: false, off: true, chat: emptyState() });
      this.set({ chat: e.state });
      if (e.resend) void this.send(e.resend);
      return;
    }
    if (!out.resp.busy) return this.set({ chat: applyResponse(this.state.chat, out.resp) });
    const b = applyBusy(this.state.chat, out.resp);
    this.set({ chat: b.state });
    if (b.retryMs != null)
      this.again = setTimeout(() => {
        this.again = null;
        if (this.state.chat.pending && this.state.chat.rev === body.rev) void this.send(body);
      }, b.retryMs);
  }
}
