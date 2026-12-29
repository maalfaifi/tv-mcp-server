// Calling one tool for a user: which TV, the Free limit, forwarding it to the TV (IR tools: the relay runs them
// itself, ir.ts), logging. The only way a tool call reaches a TV or Tuya.
import { CONTRACT_VERSION, TV_TOOL_NAMES } from "./contract";
import { getUser, listUserTvs, type User, type UserTv } from "./db";
import type { Env } from "./env";
import { IR_SENDING, IR_TOOL_NAMES, irKeys, irToolCall } from "./ir";
import { callsToday, FREE_CALLS_PER_DAY, resetsIn, takeCall } from "./plans";
import { toolError, type Json } from "./tool-result";
import type { CallOutcome } from "./tvlink";
import { irConfigured } from "./tuya-link";

const DEFAULT_TIMEOUT_MS = 30_000;

/** Who answers a call: the relay (it refused, failed or ran it itself) or the TV, with its JSON-RPC response. */
export type ToolAnswer = { from: "relay"; result: Json } | { from: "tv"; rpc: unknown };

/** What a caller may add: a script's calls are made under its run's limits. */
export interface CallLimits {
  /** ms since the epoch: the TV is not waited for beyond it. */
  deadline?: number;
  /** Aborted before the call was sent: it is not sent. */
  signal?: AbortSignal;
  /** Which IR keys `ir_send` may press; absent = all. */
  mayPress?: (key: string) => boolean;
}

type Target = Pick<UserTv, "tv_id" | "slug">;

export function tvLink(env: Env, tvId: string) {
  return env.TV_LINK.get(env.TV_LINK.idFromName(tvId));
}

const isIrTool = (env: Env, name: string) => IR_TOOL_NAMES.has(name) && irConfigured(env);

/** Whether `callTool` knows the tool. */
export const isTool = (env: Env, name: string): boolean => isIrTool(env, name) || TV_TOOL_NAMES.has(name);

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

/** The user and the TV their `tv` argument names. */
export async function userTv(env: Env, userId: string, requested: unknown): Promise<{ ok: true; user: User; tv: UserTv } | { ok: false; result: Json }> {
  const [user, tvs] = await Promise.all([getUser(env.DB, userId), listUserTvs(env.DB, userId)]);
  const resolved = resolveTv(user ? tvs : [], requested); // no user = just deleted, its TVs are gone too
  return resolved.ok ? { ok: true, user: user!, tv: resolved.tv } : resolved;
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
async function irCall(env: Env, userId: string, origin: string, name: string, args: Json, limits: CallLimits): Promise<Json> {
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
  limits.signal?.throwIfAborted();
  const started = Date.now();
  const result = await irToolCall(linked.keys, userId, origin, name, args, limits.mayPress);
  const error = (result.structuredContent as Json | undefined)?.error as Json | undefined;
  log({ tool: name, ms: Date.now() - started, outcome: error ? error.code : "ok" });
  return result;
}

function timeoutFor(tool: string, args: Json): number {
  if (tool === "wait_for") {
    const t = typeof args.timeout_s === "number" && args.timeout_s > 0 ? Math.min(args.timeout_s, 30) : 10;
    return (t + 5) * 1000;
  }
  return DEFAULT_TIMEOUT_MS;
}

/** A `tools/call` request's tool name and a copy of its arguments. */
export function toolRequest(msg: Json): { params: Json; name: unknown; args: Json } {
  const params = (msg.params ?? {}) as Json;
  const raw = params.arguments;
  return { params, name: params.name, args: raw && typeof raw === "object" && !Array.isArray(raw) ? { ...(raw as Json) } : {} };
}

/** Sends a `tools/call` request to the TV as it is: no limit, no argument mapping. */
export async function sendToTv(env: Env, tv: Target, msg: Json, deadline = Infinity): Promise<ToolAnswer> {
  const { name, args } = toolRequest(msg);
  const started = Date.now();
  const timeout = Math.max(0, Math.min(timeoutFor(name as string, args), deadline - started));
  let outcome: CallOutcome;
  try {
    outcome = (await tvLink(env, tv.tv_id).call(msg, timeout, CONTRACT_VERSION)) as CallOutcome;
  } catch {
    outcome = { ok: false, code: "tv-offline", message: "The relay could not reach the TV's link. Try again." };
  }
  log({ tool: name, tv_id: tv.tv_id, ms: Date.now() - started, outcome: outcome.ok ? "ok" : outcome.code });
  if (outcome.ok) return { from: "tv", rpc: outcome.rpc };
  const details: Json = { tv: tv.slug };
  if (outcome.code === "contract-mismatch") Object.assign(details, { tv_contract: outcome.hello?.contract, relay_contract: CONTRACT_VERSION });
  return { from: "relay", result: toolError(outcome.code, outcome.message, details, { retryable: outcome.code !== "contract-mismatch" }) };
}

/** Runs one `tools/call` request of a tool `isTool` knows for the user. */
export async function callTool(env: Env, userId: string, origin: string, msg: Json, limits: CallLimits = {}): Promise<ToolAnswer> {
  const { params, name: rawName, args } = toolRequest(msg);
  const name = rawName as string;
  const relay = (result: Json): ToolAnswer => ({ from: "relay", result });
  if (isIrTool(env, name)) return relay(await irCall(env, userId, origin, name, args, limits));
  // Older TVs only understand cmd. Updated TVs accept it as a legacy alias.
  if ((name === "media" || name === "volume") && "action" in args) {
    if ("cmd" in args) return relay(toolError("bad-args", "Provide action or legacy cmd, never both."));
    args.cmd = args.action;
    delete args.action;
  }
  const target = await userTv(env, userId, args.tv);
  if (!target.ok) return relay(target.result);
  if (!(await takeCall(env.DB, target.user))) {
    log({ tool: name, tv_id: target.tv.tv_id, ms: 0, outcome: "plan-limit" });
    return relay(await planLimit(env, userId, origin));
  }
  delete args.tv;
  limits.signal?.throwIfAborted();
  return sendToTv(env, target.tv, { ...msg, params: { ...params, arguments: args } }, limits.deadline);
}
