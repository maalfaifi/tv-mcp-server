// The relay's MCP endpoint: stateless Streamable HTTP with JSON responses (protocol/README.md section 3),
// serving the TV contract's tools plus `list_tvs`, and forwarding tool calls to the chosen TV's TvLink. Accounts with a
// linked Tuya IR hub also get the IR tools (ir.ts), which the relay runs itself.
import rawBundle from "./generated/tools.json";
import { getUser, listUserTvs, type UserTv } from "./db";
import type { AuthProps, Env } from "./env";
import { IR_SENDING, IR_TOOL_NAMES, IR_TOOLS, irKeys, irToolCall } from "./ir";
import { callsToday, FREE_CALLS_PER_DAY, resetsIn, takeCall } from "./plans";
import { getTuyaLink, irConfigured } from "./tuya-link";
import type { CallOutcome, LinkStatus } from "./tvlink";
import { json } from "./util";

export const RELAY_VERSION = "0.1.0";
const PROTOCOL_VERSIONS = ["2025-06-18", "2025-03-26"];
const MAX_BODY = 1024 * 1024;
const DEFAULT_TIMEOUT_MS = 30_000;

type Json = Record<string, unknown>;
type RpcId = string | number | null;

const bundle = rawBundle as unknown as {
  contract_version: string;
  instructions: string;
  tools: (Json & { name: string; inputSchema: Json })[];
};

export const CONTRACT_VERSION: string = bundle.contract_version;

const RELAY_INSTRUCTIONS = `

## Through the relay

You reach the TV through a relay, from outside the home. Every tool takes an optional \`tv\` argument: the TV's
name from \`list_tvs\`. Omit it when the account has one TV. When a call fails with \`tv-offline\`, the TV is off,
asleep or offline: tell the user, do not retry in a loop. \`contract-mismatch\` means the TV app and the relay
need updating to the same version. A dropped connection or \`timeout\` leaves the outcome unknown: call
\`snapshot\` before anything else. \`plan-limit\` means the account used up its free calls for the day: stop calling
TV tools and pass the message on to the user.
`;

export const INSTRUCTIONS = bundle.instructions + RELAY_INSTRUCTIONS;

const TV_PROPERTY = {
  type: "string",
  description: "Use the tv identifier from list_tvs for the target TV. Keep it the same throughout a request. Omit it for a single paired TV.",
  maxLength: 60,
};

const LIST_TVS_TOOL = {
  name: "list_tvs",
  title: "List TVs",
  description:
    "List paired TVs with their tv identifier, display name, online status, model, contract version and last_seen time. Use tv to choose among multiple TVs or check which are online. Skip this lookup when your only TV is already known and online.",
  inputSchema: { type: "object", properties: {}, additionalProperties: false },
  annotations: { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false },
};

const TV_TOOL_NAMES = new Set(bundle.tools.map((t) => t.name));

/** The bundled tools with the optional `tv` property, plus `list_tvs`. */
export const TOOLS: Json[] = [
  ...bundle.tools.map((t) => {
    const schema = t.inputSchema;
    return { ...t, inputSchema: { ...schema, properties: { ...((schema.properties as Json) ?? {}), tv: TV_PROPERTY } } };
  }),
  LIST_TVS_TOOL,
];

/** TOOLS, plus the IR tools when this relay offers them and the account linked a Tuya project. */
export async function toolsFor(env: Env, userId: string): Promise<Json[]> {
  return irConfigured(env) && (await getTuyaLink(env.DB, userId)) ? [...TOOLS, ...IR_TOOLS] : TOOLS;
}

function rpcResult(id: RpcId, result: unknown): Response {
  return json({ jsonrpc: "2.0", id, result });
}

function rpcError(id: RpcId, code: number, message: string, status = 200): Response {
  return json({ jsonrpc: "2.0", id, error: { code, message } }, status);
}

/** A tool error result in the contract's ErrorResult shape (protocol/README.md section 10.1). */
export function toolError(code: string, message: string, details?: Json, retryable = false): Json {
  const error: Json = { code, message, retryable, committed: false };
  if (details) error.details = details;
  return { content: [{ type: "text", text: message }], structuredContent: { error }, isError: true };
}

function timeoutFor(tool: string, args: Json): number {
  if (tool === "wait_for") {
    const t = typeof args.timeout_s === "number" && args.timeout_s > 0 ? Math.min(args.timeout_s, 30) : 10;
    return (t + 5) * 1000;
  }
  return DEFAULT_TIMEOUT_MS;
}

function stub(env: Env, tvId: string) {
  return env.TV_LINK.get(env.TV_LINK.idFromName(tvId));
}

type Resolved = { ok: true; tv: UserTv } | { ok: false; result: Json };

/** `tv` absent + exactly one TV → it; otherwise match by slug or name (case-insensitive). */
export function resolveTv(tvs: UserTv[], requested: unknown): Resolved {
  const names = tvs.map((t) => t.slug);
  if (tvs.length === 0) {
    return { ok: false, result: toolError("unknown-tv", "No TV is paired with this account. Pair one from the TV app's Remote control screen.", { tvs: [] }) };
  }
  if (requested === undefined || requested === null || requested === "") {
    if (tvs.length === 1) return { ok: true, tv: tvs[0]! };
    return { ok: false, result: toolError("unknown-tv", `This account has several TVs; pass tv as one of: ${names.join(", ")}.`, { tvs: names }) };
  }
  const want = String(requested).trim().toLowerCase();
  const tv = tvs.find((t) => t.slug === want || t.name.toLowerCase() === want);
  if (tv) return { ok: true, tv };
  return { ok: false, result: toolError("unknown-tv", `No TV named "${String(requested).slice(0, 60)}". Use one of: ${names.join(", ")}.`, { tvs: names }) };
}

async function listTvs(env: Env, userId: string): Promise<Json> {
  const tvs = await listUserTvs(env.DB, userId);
  const rows = await Promise.all(
    tvs.map(async (t) => {
      let status: LinkStatus = { online: false, hello: null };
      try {
        status = await stub(env, t.tv_id).status();
      } catch {
        // treat as offline
      }
      return {
        tv: t.slug,
        name: t.name,
        online: status.online,
        model: status.hello?.model ?? t.model,
        contract: status.hello?.contract ?? t.contract,
        last_seen: t.last_seen ? new Date(t.last_seen).toISOString() : null,
      };
    }),
  );
  const text = rows.length
    ? rows.map((r) => `${r.tv} ("${r.name}"): ${r.online ? "online" : "offline"}, ${r.model ?? "unknown model"}, contract ${r.contract ?? "?"}`).join("\n")
    : "No TV is paired with this account.";
  return { content: [{ type: "text", text }], structuredContent: { tvs: rows } };
}

function log(entry: Json): void {
  console.log(JSON.stringify({ event: "tool_call", ...entry }));
}

/** The tool error at the Free limit: `origin` is the relay's own address, where the user can get Pro. */
async function planLimit(env: Env, userId: string, origin: string): Promise<Json> {
  const { resetsAt } = await callsToday(env.DB, userId);
  return toolError(
    "plan-limit",
    `Daily limit reached: ${FREE_CALLS_PER_DAY} relay calls on Free. Resets in ${resetsIn(resetsAt)}. Do not retry before then. Tell the user they can get Pro, which has no daily limit, at ${origin}/#plan.`,
    { limit: FREE_CALLS_PER_DAY, resets_at: new Date(resetsAt).toISOString() },
  );
}

/** An IR tool: the relay calls Tuya itself. Sending ones count against the Free limit like TV tools. */
async function irCall(env: Env, userId: string, origin: string, name: string, args: Json): Promise<Json> {
  const linked = await irKeys(env, userId, origin);
  if (!linked.ok) return linked.result;
  if (IR_SENDING.has(name)) {
    const user = await getUser(env.DB, userId);
    if (!user) return toolError("ir-not-linked", "This account no longer exists.");
    if (!(await takeCall(env.DB, user))) {
      log({ tool: name, ms: 0, outcome: "plan-limit" });
      return planLimit(env, userId, origin);
    }
  }
  const started = Date.now();
  const result = await irToolCall(linked.keys, userId, origin, name, args);
  const error = (result.structuredContent as Json | undefined)?.error as Json | undefined;
  log({ tool: name, ms: Date.now() - started, outcome: error ? error.code : "ok" });
  return result;
}

async function toolsCall(env: Env, userId: string, origin: string, msg: Json, id: RpcId): Promise<Response> {
  const params = (msg.params ?? {}) as Json;
  const name = params.name;
  if (typeof name !== "string") return rpcError(id, -32602, "params.name is required");
  if (name === "list_tvs") return rpcResult(id, await listTvs(env, userId));
  const args = params.arguments && typeof params.arguments === "object" && !Array.isArray(params.arguments) ? { ...(params.arguments as Json) } : {};
  // The guide belongs to this MCP endpoint, even when the paired APK has older instructions.
  if (name === "guide") {
    if ((params.arguments !== undefined && (!params.arguments || typeof params.arguments !== "object" || Array.isArray(params.arguments))) ||
        Object.keys(args).some((key) => key !== "tv") ||
        (args.tv !== undefined && (typeof args.tv !== "string" || args.tv.length > 60))) {
      return rpcResult(id, toolError("bad-args", "guide accepts only an optional TV name (tv)."));
    }
    return rpcResult(id, {
      content: [{ type: "text", text: INSTRUCTIONS }],
      structuredContent: { guide: INSTRUCTIONS, contract_version: CONTRACT_VERSION },
    });
  }
  if (IR_TOOL_NAMES.has(name) && irConfigured(env)) return rpcResult(id, await irCall(env, userId, origin, name, args));
  if (!TV_TOOL_NAMES.has(name)) return rpcError(id, -32602, `Unknown tool: ${name.slice(0, 60)}`);
  // Older TVs only understand cmd. Updated TVs accept it as a legacy alias.
  if ((name === "media" || name === "volume") && "action" in args) {
    if ("cmd" in args) return rpcResult(id, toolError("bad-args", "Provide action or legacy cmd, never both."));
    args.cmd = args.action;
    delete args.action;
  }
  const [user, tvs] = await Promise.all([getUser(env.DB, userId), listUserTvs(env.DB, userId)]);
  const resolved = resolveTv(user ? tvs : [], args.tv); // no user = just deleted, its TVs are gone too
  if (!resolved.ok) return rpcResult(id, resolved.result);
  if (!(await takeCall(env.DB, user!))) {
    log({ tool: name, tv_id: resolved.tv.tv_id, ms: 0, outcome: "plan-limit" });
    return rpcResult(id, await planLimit(env, userId, origin));
  }
  delete args.tv;
  const forwarded = { ...msg, params: { ...params, arguments: args } };
  const started = Date.now();
  let outcome: CallOutcome;
  try {
    outcome = (await stub(env, resolved.tv.tv_id).call(forwarded, timeoutFor(name, args), CONTRACT_VERSION)) as CallOutcome;
  } catch {
    outcome = { ok: false, code: "tv-offline", message: "The relay could not reach the TV's link. Try again." };
  }
  log({ tool: name, tv_id: resolved.tv.tv_id, ms: Date.now() - started, outcome: outcome.ok ? "ok" : outcome.code });
  if (!outcome.ok) {
    const details: Json = { tv: resolved.tv.slug };
    if (outcome.code === "contract-mismatch") Object.assign(details, { tv_contract: outcome.hello?.contract, relay_contract: CONTRACT_VERSION });
    return rpcResult(id, toolError(outcome.code, outcome.message, details, outcome.code !== "contract-mismatch"));
  }
  const answer = outcome.rpc as Json | null;
  if (!answer || typeof answer !== "object") return rpcError(id, -32603, "The TV sent no answer.");
  // The TV's JSON-RPC response, with the client's original id.
  return json({ ...answer, jsonrpc: "2.0", id });
}

/** notifications/cancelled: the relay keeps no call state, so it passes the notice to the user's online TVs. */
async function forwardNotification(env: Env, userId: string, msg: Json): Promise<void> {
  const tvs = await listUserTvs(env.DB, userId);
  await Promise.allSettled(tvs.map((t) => stub(env, t.tv_id).call(msg, 5000, CONTRACT_VERSION)));
}

export async function handleMcp(request: Request, env: Env, ctx: ExecutionContext, props: AuthProps): Promise<Response> {
  if (request.method !== "POST") return new Response(null, { status: 405, headers: { Allow: "POST" } });
  const length = Number(request.headers.get("Content-Length") ?? "0");
  if (length > MAX_BODY) return rpcError(null, -32600, "Body too large", 413);
  const text = await request.text();
  if (text.length > MAX_BODY) return rpcError(null, -32600, "Body too large", 413);
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return rpcError(null, -32700, "Parse error", 400);
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return rpcError(null, -32700, "Batches and non-object messages are not supported", 400);
  const msg = parsed as Json;
  // The header is checked after initialize only: initialize negotiates the version in its body, and some clients
  // (Gemini) send their own newest version in the header there.
  const pv = request.headers.get("MCP-Protocol-Version");
  if (pv !== null && msg.method !== "initialize" && !PROTOCOL_VERSIONS.includes(pv)) {
    console.warn("unsupported MCP-Protocol-Version", pv.slice(0, 40));
    return rpcError(null, -32600, `Unsupported MCP-Protocol-Version: ${pv.slice(0, 40)}`, 400);
  }
  const hasId = "id" in msg && msg.id !== undefined;
  if (!hasId || typeof msg.method !== "string") {
    // A notification or a response: nothing to answer.
    if (msg.method === "notifications/cancelled") ctx.waitUntil(forwardNotification(env, props.userId, msg));
    return new Response(null, { status: 202 });
  }
  const id = msg.id as RpcId;
  switch (msg.method) {
    case "initialize": {
      const asked = ((msg.params ?? {}) as Json).protocolVersion;
      return rpcResult(id, {
        protocolVersion: typeof asked === "string" && PROTOCOL_VERSIONS.includes(asked) ? asked : PROTOCOL_VERSIONS[0],
        capabilities: { tools: { listChanged: false } },
        serverInfo: { name: "tvmcp-relay", title: "Android TV MCP relay", version: RELAY_VERSION },
        instructions: INSTRUCTIONS,
        _meta: { "tvmcp/contract_version": CONTRACT_VERSION },
      });
    }
    case "ping":
      return rpcResult(id, {});
    case "tools/list":
      return rpcResult(id, { tools: await toolsFor(env, props.userId) });
    case "tools/call":
      return toolsCall(env, props.userId, new URL(request.url).origin, msg, id);
    default:
      return rpcError(id, -32601, `Method not found: ${String(msg.method).slice(0, 60)}`);
  }
}
