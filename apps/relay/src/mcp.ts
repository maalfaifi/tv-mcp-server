// The relay's MCP endpoint: stateless Streamable HTTP with JSON responses (protocol/README.md section 3),
// serving the TV contract's tools plus `list_tvs`, `run_script` and `show_details`; accounts with a linked Tuya IR hub
// also get the IR tools. Calls run in tool-call.ts, scripts from script-tool.ts, cards from details-tool.ts and
// resources.ts.
import { bundle, CONTRACT_VERSION } from "./contract";
import { listUserTvs } from "./db";
import { SHOW_DETAILS_TOOL, showDetails } from "./details-tool";
import type { AuthProps, Env } from "./env";
import { INSTRUCTIONS } from "./guide";
import { IR_TOOLS } from "./ir";
import { readResource, RESOURCES } from "./resources";
import { cancelScript, runScript, RUN_SCRIPT_TOOL } from "./script-tool";
import { callTool, isTool, toolRequest, tvLink } from "./tool-call";
import { toolError, type Json } from "./tool-result";
import { getTuyaLink, irConfigured } from "./tuya-link";
import type { LinkStatus } from "./tvlink";
import { json } from "./util";

export const RELAY_VERSION = "0.1.0";
const PROTOCOL_VERSIONS = ["2025-06-18", "2025-03-26"];
const MAX_BODY = 1024 * 1024;

type RpcId = string | number | null;

const TV_PROPERTY = {
  type: "string",
  description: "Target TV: its tv identifier from list_tvs. Omit it with a single paired TV.",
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

const withTv = (tool: Json & { inputSchema: Json }): Json => {
  const schema = tool.inputSchema;
  return { ...tool, inputSchema: { ...schema, properties: { ...((schema.properties as Json) ?? {}), tv: TV_PROPERTY } } };
};

/** The bundled tools and the relay's own; those that act on a TV take the optional `tv` property. */
export const TOOLS: Json[] = [...bundle.tools.map(withTv), LIST_TVS_TOOL, withTv(RUN_SCRIPT_TOOL), SHOW_DETAILS_TOOL];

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

async function listTvs(env: Env, userId: string): Promise<Json> {
  const tvs = await listUserTvs(env.DB, userId);
  const rows = await Promise.all(
    tvs.map(async (t) => {
      let status: LinkStatus = { online: false, hello: null };
      try {
        status = await tvLink(env, t.tv_id).status();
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

async function toolsCall(env: Env, userId: string, origin: string, msg: Json, id: RpcId): Promise<Response> {
  const { params, name, args } = toolRequest(msg);
  if (typeof name !== "string") return rpcError(id, -32602, "params.name is required");
  if (name === "list_tvs") return rpcResult(id, await listTvs(env, userId));
  // The guide belongs to this MCP endpoint, even when the paired APK has older instructions.
  if (name === "guide") {
    if ((params.arguments !== undefined && (!params.arguments || typeof params.arguments !== "object" || Array.isArray(params.arguments))) ||
        Object.keys(args).some((key) => key !== "tv") ||
        (args.tv !== undefined && (typeof args.tv !== "string" || args.tv.length > 60))) {
      return rpcResult(id, toolError("bad-args", "guide accepts only an optional TV name (tv)."));
    }
    return rpcResult(id, {
      content: [{ type: "text", text: INSTRUCTIONS }],
    });
  }
  if (name === SHOW_DETAILS_TOOL.name) return rpcResult(id, showDetails(params.arguments));
  if (name === RUN_SCRIPT_TOOL.name) return rpcResult(id, await runScript(env, userId, origin, id, params.arguments));
  if (!isTool(env, name)) return rpcError(id, -32602, `Unknown tool: ${name.slice(0, 60)}`);
  const answer = await callTool(env, userId, origin, msg);
  if (answer.from === "relay") return rpcResult(id, answer.result);
  if (!answer.rpc || typeof answer.rpc !== "object") return rpcError(id, -32603, "The TV sent no answer.");
  // The TV's JSON-RPC response, with the client's original id.
  return json({ ...(answer.rpc as Json), jsonrpc: "2.0", id });
}

/** notifications/cancelled: the Worker keeps no call state, so it passes the notice to the user's TVs and scripts. */
async function forwardNotification(env: Env, userId: string, msg: Json): Promise<void> {
  const tvs = await listUserTvs(env.DB, userId);
  const requestId = ((msg.params ?? {}) as Json).requestId;
  await Promise.allSettled(tvs.flatMap((t) => [tvLink(env, t.tv_id).call(msg, 5000, CONTRACT_VERSION), cancelScript(env, t.tv_id, requestId)]));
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
        capabilities: { tools: { listChanged: false }, resources: { listChanged: false } },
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
    case "resources/list":
      return rpcResult(id, { resources: RESOURCES });
    case "resources/templates/list":
      return rpcResult(id, { resourceTemplates: [] });
    case "resources/read": {
      const contents = readResource(((msg.params ?? {}) as Json).uri);
      return contents ? rpcResult(id, { contents }) : rpcError(id, -32002, "Resource not found");
    }
    default:
      return rpcError(id, -32601, `Method not found: ${String(msg.method).slice(0, 60)}`);
  }
}
