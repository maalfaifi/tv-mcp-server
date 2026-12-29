// The `run_script` tool as /mcp offers it: what the model reads, checking the arguments, and handing the run to the
// TV's script instance. What a script may do: script-run.ts.
import type { Env } from "./env";
import { SCRIPT_LIMITS, TV_FUNCTIONS, type ScriptJob } from "./script-run";
import { tvLink, userTv } from "./tool-call";
import { toolError, type Json } from "./tool-result";

const MAX_CODE = 10_000;

export const RUN_SCRIPT_TOOL = {
  name: "run_script",
  title: "Run a script on a TV",
  description: `Runs JavaScript that operates one TV, so several predictable steps cost one call. Use it for 3 or more steps you can foresee in an app the TV can read (launch, wait, find an element by its label, select, check). Do not use it for one call, for a screen you have to judge yourself, for opaque apps (YouTube, Netflix, Prime Video: a script cannot press CENTER there) or for anything that needs the user's yes (buying, sign-in, settings): the run stops there.
\`code\` is the body of an async function. Call \`await tv.<tool>(args)\` with the arguments of the tool here, without tv, confirmed or screenshot: ${TV_FUNCTIONS.join(", ")}. With IR remotes linked also ir_remotes, ir_channel, ir_ac and ir_send (power, volume, mute, channel and digit keys only). \`await tv.wait_online({timeout_s})\` waits for the TV and returns {online}.
A call returns the tool's structured data: tv.snapshot() gives {snapshot: {epoch: {id}, elements: [{ref, label}], ...}}, an action gives {change, snapshot (only on a new screen)}. A failure such as target-stale throws an Error with \`code\`: catch it to adapt. At most ${SCRIPT_LIMITS.calls} calls and ${SCRIPT_LIMITS.stopMs / 1000} s; calls run one at a time. \`return\` something small; you also get the steps and the TV's screen after the run.
Example: await tv.launch({app: "Settings"}); const {snapshot: s} = await tv.snapshot(); const e = s.elements.find((e) => e.label === "Network & Internet"); if (!e) return s.elements.map((e) => e.label); await tv.select({ref: e.ref, epoch: s.epoch.id}); return "opened";`,
  inputSchema: {
    type: "object",
    properties: { code: { type: "string", description: "JavaScript: the body of an async function.", minLength: 1, maxLength: MAX_CODE } },
    required: ["code"],
    additionalProperties: false,
  },
  annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: false, openWorldHint: true },
};

/** The instance that runs a TV's scripts: not the one with its socket, which a greedy script must not reset. */
const scriptLink = (env: Env, tvId: string) => tvLink(env, `script:${tvId}`);

export async function runScript(env: Env, userId: string, origin: string, requestId: ScriptJob["requestId"], input: unknown): Promise<Json> {
  const args = input && typeof input === "object" && !Array.isArray(input) ? (input as Json) : {};
  const { code, tv, ...rest } = args;
  if (typeof code !== "string" || !code || code.length > MAX_CODE || (tv !== undefined && (typeof tv !== "string" || tv.length > 60)) || Object.keys(rest).length) {
    return toolError("bad-args", `run_script takes code (1 to ${MAX_CODE} characters) and an optional TV name (tv).`);
  }
  const target = await userTv(env, userId, tv);
  if (!target.ok) return target.result;
  const job: ScriptJob = { userId, origin, tv: { tv_id: target.tv.tv_id, slug: target.tv.slug }, code, requestId };
  try {
    return (await scriptLink(env, job.tv.tv_id).runScript(job)) as Json;
  } catch {
    return toolError("script-error", "The run was cut off, perhaps by a script that used too much CPU or memory. What it did is unknown: call tv_snapshot.", undefined, { committed: true });
  }
}

/** Stops the TV's running script if `requestId` started it. */
export function cancelScript(env: Env, tvId: string, requestId: unknown): Promise<unknown> {
  return scriptLink(env, tvId).cancelScript(requestId);
}
