import type { IdeInfo } from "./discovery.ts";

export type BridgeState = "disconnected" | "connecting" | "connected";

interface Pending {
  id: number;
  resolve: (value: any) => void;
  reject: (err: Error) => void;
  cleanup: () => void;
}

/**
 * JSON-RPC 2.0 WebSocket client to the IDE bridge. Uses Node >= 22 global WebSocket
 * (zero runtime deps). Reconnects with backoff until close(); pending requests reject
 * on disconnect; abort sends diff_cancel and rejects with AbortError.
 */
export class BridgeClient {
  private ws: WebSocket | null = null;
  private _state: BridgeState = "disconnected";
  private nextId = 1;
  private pending = new Map<number, Pending>();
  private notifHandlers: ((method: string, params: any) => void)[] = [];
  private stateHandlers: ((s: BridgeState) => void)[] = [];
  private closed = false;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private backoff: number;
  private readonly baseBackoff: number;
  private readonly info: IdeInfo;
  private readonly requestTimeoutMs: number;

  constructor(info: IdeInfo, opts: { backoffMs?: number; requestTimeoutMs?: number } = {}) {
    this.info = info;
    this.baseBackoff = opts.backoffMs ?? 1000;
    this.backoff = this.baseBackoff;
    this.requestTimeoutMs = opts.requestTimeoutMs ?? 30_000;
  }

  get state(): BridgeState {
    return this._state;
  }

  /** Idempotent; begins connecting. Reconnects with backoff (1s -> 30s cap) until close(). */
  connect(): void {
    if (this.closed || this._state !== "disconnected") return;
    this.open();
  }

  onNotification(h: (method: string, params: any) => void): void {
    this.notifHandlers.push(h);
  }

  onStateChange(h: (s: BridgeState) => void): void {
    this.stateHandlers.push(h);
  }

  request<T = any>(method: string, params: unknown = {}, signal?: AbortSignal): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      if (this._state !== "connected" || !this.ws) {
        reject(new Error("IDE bridge not connected — is the IDE still open?"));
        return;
      }
      // Pre-aborted: reject before allocating an id or sending anything (tofix #20).
      if (signal?.aborted) {
        const err = new Error("Aborted");
        err.name = "AbortError";
        reject(err);
        return;
      }
      const id = this.nextId++;
      const ws = this.ws;
      let onAbort: (() => void) | null = null;
      let timer: ReturnType<typeof setTimeout> | null = null;
      let sent = false;
      const cleanup = () => {
        if (signal && onAbort) signal.removeEventListener("abort", onAbort);
        if (timer) { clearTimeout(timer); timer = null; }
      };
      const entry: Pending = {
        id,
        resolve: (v) => { cleanup(); resolve(v); },
        reject: (e) => { cleanup(); reject(e); },
        cleanup,
      };
      this.pending.set(id, entry);

      onAbort = () => {
        if (!this.pending.has(id)) return;
        this.pending.delete(id);
        cleanup();
        // diff_cancel only for an actually transmitted openDiff (tofix #20).
        if (method === "openDiff" && sent) {
          try {
            ws.send(JSON.stringify({ jsonrpc: "2.0", method: "diff_cancel", params: { id } }));
          } catch { /* socket already gone */ }
        }
        const err = new Error("Aborted");
        err.name = "AbortError";
        reject(err);
      };
      if (signal) signal.addEventListener("abort", onAbort, { once: true });

      // Deadline for non-interactive methods; openDiff waits on the human (tofix #11).
      if (method !== "openDiff" && this.requestTimeoutMs > 0) {
        timer = setTimeout(() => {
          if (!this.pending.has(id)) return;
          this.pending.delete(id);
          cleanup();
          reject(new Error(`IDE bridge request timed out: ${method}`));
        }, this.requestTimeoutMs);
      }

      try {
        ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params }));
        sent = true;
      } catch (e) {
        this.pending.delete(id);
        cleanup();
        reject(e instanceof Error ? e : new Error(String(e)));
      }
    });
  }

  close(): void {
    this.closed = true;
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer);
    this.reconnectTimer = null;
    const ws = this.ws;
    this.ws = null;
    try { ws?.close(); } catch { /* ignore */ }
    for (const p of this.pending.values()) p.reject(new Error("IDE bridge closed"));
    this.pending.clear();
    this.setState("disconnected");
  }

  /** Manual reconnect (/ide reconnect): drop the current socket and re-open immediately. */
  reconnect(): void {
    if (this.closed) return;
    if (this.reconnectTimer) { clearTimeout(this.reconnectTimer); this.reconnectTimer = null; }
    const ws = this.ws;
    this.ws = null;
    try { ws?.close(); } catch { /* ignore */ }
    for (const p of this.pending.values()) p.reject(new Error("IDE bridge reconnecting"));
    this.pending.clear();
    this.backoff = this.baseBackoff;
    this.setState("disconnected");
    this.open();
  }

  private setState(s: BridgeState): void {
    if (this._state === s) return;
    this._state = s;
    for (const h of this.stateHandlers) h(s);
  }

  private open(): void {
    this.setState("connecting");
    const url = `ws://127.0.0.1:${this.info.port}/pi-ide?token=${this.info.authToken}`;
    let ws: WebSocket;
    try {
      ws = new WebSocket(url);
    } catch {
      this.setState("disconnected");
      this.scheduleReconnect();
      return;
    }
    this.ws = ws;
    ws.addEventListener("open", () => {
      if (this.ws !== ws) return;
      this.backoff = this.baseBackoff;
      this.setState("connected");
      try {
        ws.send(JSON.stringify({ jsonrpc: "2.0", method: "ide_connected", params: { pid: process.pid } }));
      } catch { /* ignore */ }
    });
    ws.addEventListener("message", (ev) => {
      if (this.ws === ws) this.onMessage(String((ev as MessageEvent).data));
    });
    ws.addEventListener("close", () => {
      if (this.ws === ws) this.onClose();
    });
    ws.addEventListener("error", () => { /* a close event follows */ });
  }

  private onMessage(text: string): void {
    let msg: any;
    try { msg = JSON.parse(text); } catch { return; }
    if (msg.id !== undefined && this.pending.has(msg.id)) {
      const p = this.pending.get(msg.id)!;
      this.pending.delete(msg.id);
      if (msg.error) p.reject(new Error(msg.error.message ?? "RPC error"));
      else p.resolve(msg.result);
    } else if (msg.method) {
      for (const h of this.notifHandlers) h(msg.method, msg.params);
    }
  }

  private onClose(): void {
    this.ws = null;
    for (const p of this.pending.values()) p.reject(new Error("IDE bridge disconnected"));
    this.pending.clear();
    this.setState("disconnected");
    if (!this.closed) this.scheduleReconnect();
  }

  private scheduleReconnect(): void {
    const delay = this.backoff;
    this.backoff = Math.min(this.backoff * 2, 30000);
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      if (!this.closed && this._state === "disconnected") this.open();
    }, delay);
  }
}