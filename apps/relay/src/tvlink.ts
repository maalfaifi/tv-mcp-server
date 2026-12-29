// TvLink Durable Object, one per tv_id: holds the TV's WebSocket (hibernation API) and forwards JSON-RPC
// messages to it, matching answers by request id. Wire format: protocol/relay.md section 2. A second instance per TV,
// named `script:<tv_id>`, holds no socket: it runs that TV's scripts (script-run.ts).
import { DurableObject } from "cloudflare:workers";
import type { Env } from "./env";
import { ScriptSlot, type ScriptJob } from "./script-run";
import type { Json } from "./tool-result";
import { now, randomToken } from "./util";

export const MAX_FRAME = 8 * 1024 * 1024;

/** A TV silent for this long is gone: three missed pings (it sends one every 30 s, contract 0.3 included). */
export const SILENT_MS = 90_000;

export interface Hello {
  relay_version: number;
  contract: string;
  server: string | null;
  model: string | null;
}

const CONNECTION_LOST = "The connection to the TV dropped while this call ran; its outcome is unknown. Call snapshot before anything else.";

interface Attachment {
  tvId: string;
  conn: string;
  /** ms: when it connected or last sent a message. Pings are not in here, see `lastHeard`. */
  heardAt: number;
  hello: Hello | null;
}

export type CallOutcome =
  | { ok: true; rpc: unknown }
  | { ok: false; code: "tv-offline" | "timeout" | "contract-mismatch"; message: string; hello?: Hello | null };

export interface LinkStatus {
  online: boolean;
  hello: Hello | null;
}

interface Pending {
  conn: string;
  timer: ReturnType<typeof setTimeout>;
  resolve: (o: CallOutcome) => void;
}

/** "0.3.1" → "0.3" (major 0: the minor is the compatibility line); "1.2.0" → "1". */
export function compatLine(version: string): string {
  const [major = "", minor = ""] = version.split(".");
  return major === "0" ? `0.${minor}` : major;
}

/**
 * Whether a relay with contract `relay` can drive a TV with contract `tv`: same line, or 0.4 with a 0.3 TV, since 0.4
 * only removed tools. Delete that exception once no 0.3 TV is left: `SELECT contract, COUNT(*) FROM tvs GROUP BY contract`.
 */
export function servesTv(relay: string, tv: string): boolean {
  const [relayLine, tvLine] = [compatLine(relay), compatLine(tv)];
  return tvLine === relayLine || (relayLine === "0.4" && tvLine === "0.3");
}

export class TvLink extends DurableObject<Env> {
  /** In memory only: lost on hibernation, but a pending call keeps the object awake. */
  private pending = new Map<string, Pending>();
  /** The last `sendName`: they run one at a time, so the newest name is the last one sent. */
  private naming: Promise<void> = Promise.resolve();
  private scripts = new ScriptSlot();

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  /** The Worker forwards an authenticated `GET /tv/connect` upgrade here, with `X-Tv-Id` set. */
  override async fetch(request: Request): Promise<Response> {
    const tvId = request.headers.get("X-Tv-Id");
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket" || !tvId) {
      return new Response("expected a WebSocket upgrade", { status: 426 });
    }
    for (const old of this.ctx.getWebSockets()) {
      this.drop(old, 4000, "replaced", "The TV reconnected while this call ran; its outcome is unknown. Call snapshot before anything else.");
    }
    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.ctx.acceptWebSocket(server);
    const att: Attachment = { tvId, conn: randomToken(9), heardAt: now(), hello: null };
    server.serializeAttachment(att);
    return new Response(null, { status: 101, webSocket: client });
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    const att = this.attachment(ws);
    if (!att) return;
    att.heardAt = now();
    ws.serializeAttachment(att);
    if (typeof message !== "string") {
      ws.close(1003, "text frames only");
      return;
    }
    if (message.length > MAX_FRAME) {
      ws.close(1009, "frame too large");
      return;
    }
    let msg: Record<string, unknown>;
    try {
      const v: unknown = JSON.parse(message);
      if (!v || typeof v !== "object" || Array.isArray(v)) return;
      msg = v as Record<string, unknown>;
    } catch {
      return;
    }
    if (msg.type === "hello") {
      if (typeof msg.contract !== "string") {
        ws.close(1008, "hello needs contract");
        return;
      }
      att.hello = {
        relay_version: typeof msg.relay_version === "number" ? msg.relay_version : 0,
        contract: msg.contract.slice(0, 20),
        server: typeof msg.server === "string" ? msg.server.slice(0, 40) : null,
        model: typeof msg.model === "string" ? msg.model.slice(0, 60) : null,
      };
      ws.serializeAttachment(att);
      await this.env.DB.prepare("UPDATE tvs SET last_seen = ?, contract = ?, server = ?, model = COALESCE(?, model) WHERE tv_id = ?")
        .bind(now(), att.hello.contract, att.hello.server, att.hello.model, att.tvId)
        .run();
      await this.sendName();
      return;
    }
    if (msg.type === "rpc_result" && typeof msg.id === "string") {
      const p = this.pending.get(msg.id);
      if (!p || p.conn !== att.conn) return;
      this.pending.delete(msg.id);
      clearTimeout(p.timer);
      p.resolve({ ok: true, rpc: msg.rpc ?? null });
    }
  }

  override async webSocketClose(ws: WebSocket, code: number, reason: string): Promise<void> {
    this.drop(ws, code === 1005 ? 1000 : code, reason, CONNECTION_LOST);
  }

  override async webSocketError(ws: WebSocket): Promise<void> {
    await this.webSocketClose(ws, 1011, "error");
  }

  /**
   * The TV's open socket, if any. A TV that lost power or network never closes its socket, so one that has been silent
   * too long is dropped here; a TV that is alive after all reconnects.
   */
  private current(): { ws: WebSocket; att: Attachment } | null {
    for (const ws of this.ctx.getWebSockets()) {
      const att = this.attachment(ws);
      if (!att || ws.readyState !== WebSocket.OPEN) continue;
      if (now() - this.lastHeard(ws, att) <= SILENT_MS) return { ws, att };
      this.drop(ws, 4001, "silent", CONNECTION_LOST);
    }
    return null;
  }

  /** The runtime answers pings without waking this object and keeps the time of the last one (null before the first). */
  private lastHeard(ws: WebSocket, att: Attachment): number {
    return Math.max(att.heardAt, this.ctx.getWebSocketAutoResponseTimestamp(ws)?.getTime() ?? 0);
  }

  /** Closes one connection and fails the calls that wait for it with `message`. */
  private drop(ws: WebSocket, code: number, reason: string, message: string): void {
    this.failPending(this.attachment(ws)?.conn, "tv-offline", message);
    try {
      ws.close(code, reason);
    } catch {
      // already closed
    }
  }

  private attachment(ws: WebSocket): Attachment | null {
    return (ws.deserializeAttachment() as Attachment | null) ?? null;
  }

  private failPending(conn: string | undefined, code: "tv-offline", message: string): void {
    for (const [id, p] of this.pending) {
      if (conn && p.conn !== conn) continue;
      this.pending.delete(id);
      clearTimeout(p.timer);
      p.resolve({ ok: false, code, message });
    }
  }

  async status(): Promise<LinkStatus> {
    const cur = this.current();
    return { online: !!cur?.att.hello, hello: cur?.att.hello ?? null };
  }

  /**
   * Sends one JSON-RPC message to the TV and waits for its answer (`rpc: null` for a notification).
   * `contract`: the relay's bundled contract version; a TV it cannot serve (`servesTv`) is refused.
   */
  async call(rpc: unknown, timeoutMs: number, contract: string): Promise<CallOutcome> {
    const cur = this.current();
    if (!cur) return { ok: false, code: "tv-offline", message: "The TV is off, asleep or not connected to the relay." };
    const hello = cur.att.hello;
    if (!hello) return { ok: false, code: "tv-offline", message: "The TV is still connecting to the relay. Try again in a few seconds." };
    if (!servesTv(contract, hello.contract)) {
      return {
        ok: false,
        code: "contract-mismatch",
        message: `The TV speaks contract ${hello.contract}; this relay speaks ${contract}. Update the TV app or the relay.`,
        hello,
      };
    }
    const id = "req_" + randomToken(12);
    return new Promise<CallOutcome>((resolve) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        resolve({ ok: false, code: "timeout", message: "The TV did not answer in time; the outcome is unknown. Call snapshot before anything else." });
      }, timeoutMs);
      this.pending.set(id, { conn: cur.att.conn, timer, resolve });
      try {
        cur.ws.send(JSON.stringify({ type: "rpc", id, rpc }));
      } catch {
        this.pending.delete(id);
        clearTimeout(timer);
        resolve({ ok: false, code: "tv-offline", message: "The TV is off, asleep or not connected to the relay." });
      }
    });
  }

  runScript(job: ScriptJob): Promise<Json> {
    return this.scripts.run(this.env, job);
  }

  async cancelScript(requestId: unknown): Promise<void> {
    this.scripts.cancel(requestId);
  }

  /**
   * Tells the connected TV its name as stored now: after each hello (it may have been renamed while away) and after a
   * rename. Never fails: a TV that misses it gets the name at its next hello.
   */
  sendName(): Promise<void> {
    this.naming = this.naming.then(async () => {
      try {
        const cur = this.current();
        if (!cur) return;
        const tv = await this.env.DB.prepare("SELECT name FROM tvs WHERE tv_id = ?").bind(cur.att.tvId).first<{ name: string }>();
        if (tv) cur.ws.send(JSON.stringify({ type: "name", name: tv.name }));
      } catch (e) {
        console.warn("could not send the TV its name", e);
      }
    });
    return this.naming;
  }

  /** The TV was unpaired: tell it, then close with 4401. */
  async unpair(): Promise<void> {
    this.failPending(undefined, "tv-offline", "The TV was unpaired.");
    for (const ws of this.ctx.getWebSockets()) {
      try {
        ws.send(JSON.stringify({ type: "unpaired" }));
        ws.close(4401, "unpaired");
      } catch {
        // already closed
      }
    }
  }
}
