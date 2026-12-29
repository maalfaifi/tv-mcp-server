// One run of a script an AI app wrote (protocol/relay.md, `run_script`): what it may call, when the run ends, the
// limits. No person sees each call, so it never confirms, never presses blind and sends only harmless IR keys.
import { TV_TOOL_NAMES } from "./contract";
import type { Env } from "./env";
import { IR_TOOL_NAMES } from "./ir";
import { runSandboxed, ScriptError, type SandboxOutcome } from "./sandbox";
import { scriptResult, type ScriptEnd, type Step } from "./script-result";
import { callTool, sendToTv, tvLink, type ToolAnswer } from "./tool-call";
import { toolError, type Json } from "./tool-result";
import { getTuyaLink, irConfigured } from "./tuya-link";

/** Times are from the run's start. Not constant so that tests need not wait for them. */
export const SCRIPT_LIMITS = {
  calls: 25,
  /** No new call from here. */
  callByMs: 35_000,
  /** The script is stopped; no call waits for the TV beyond this. */
  stopMs: 40_000,
  /** The answer is sent by here: AI apps give up on a call (ChatGPT at about 60 s). */
  answerMs: 45_000,
  /** Between looks of `wait_online`. */
  pollMs: 500,
};

export interface ScriptJob {
  userId: string;
  origin: string;
  tv: { tv_id: string; slug: string };
  code: string;
  /** The `run_script` request's JSON-RPC id, which `notifications/cancelled` names. */
  requestId: string | number | null;
}

/** `screenshot` returns an image a script cannot look at; `guide` is for the model. */
export const TV_FUNCTIONS = [...TV_TOOL_NAMES].filter((name) => name !== "screenshot" && name !== "guide");
const WAIT_ONLINE = "wait_online";

/** The relay's failures a script must not go on after: whether calls arrive or count is no longer sure. */
const RELAY_ENDS = new Set(["plan-limit", "tv-offline", "timeout", "contract-mismatch"]);
const IR_KEYS = new Set(["power", "volume_up", "volume_down", "mute", "channel_up", "channel_down", ..."0123456789"]);

/** A press the TV classifies by what is on screen, which it can only do on a screen it can read. */
function isPress(tool: string, args: Json): boolean {
  if (tool === "select") return true;
  if (tool === "key") return args.key === "CENTER" || (Array.isArray(args.keys) && args.keys.includes("CENTER"));
  return tool === "type" && !!args.submit;
}

const treeOf = (data: Json | undefined): unknown => (data?.snapshot as { perception?: { tree?: unknown } } | undefined)?.perception?.tree;

interface TvResult {
  content?: (Json & { type?: string; text?: string })[];
  structuredContent?: Json;
  isError?: boolean;
}

const resultOf = (answer: ToolAnswer): TvResult | undefined =>
  answer.from === "relay" ? (answer.result as TvResult) : (answer.rpc as { result?: TvResult } | null)?.result;

const errorOf = (result: TvResult | undefined) =>
  result?.structuredContent?.error as { code: string; message: string; details?: { confirmation?: { summary?: string } } } | undefined;

const textOf = (result: TvResult): string => (result.content ?? []).flatMap((c) => (c.type === "text" ? [c.text] : [])).join("\n");

/** One run per TV at a time. */
export class ScriptSlot {
  private current: ScriptRun | null = null;

  async run(env: Env, job: ScriptJob): Promise<Json> {
    // Taken before the first await: two requests cannot both find it free.
    if (this.current) return toolError("script-busy", "Another script is running on this TV. Wait for it to finish, or make single calls.", undefined, { retryable: true });
    const run = (this.current = new ScriptRun(env, job));
    try {
      return await run.run();
    } finally {
      this.current = null;
    }
  }

  cancel(requestId: unknown): void {
    const run = this.current;
    if (run && run.job.requestId === requestId) run.cancel();
  }
}

class ScriptRun {
  private readonly started = Date.now();
  private readonly stopping = new AbortController();
  private readonly stopped = new Promise<void>((resolve) => this.stopping.signal.addEventListener("abort", () => resolve()));
  /** Why the relay ended the run. The script never learns it: nothing is answered once `stopping` aborted. */
  private end: ScriptEnd | null = null;
  private readonly steps: Step[] = [];
  private calls = 0;
  /** The calls so far, one after another: a press is judged by the screen the call before it left. */
  private queue: Promise<unknown> = Promise.resolve();
  /** The data of the call before, if it succeeded on the TV. */
  private previous: Json | undefined;
  /** Error codes the calls threw: any other code on a failed run is the script's own invention. */
  private readonly thrown = new Set<string>();

  constructor(
    private readonly env: Env,
    readonly job: ScriptJob,
  ) {}

  cancel(): void {
    this.stop("cancelled", "The request was cancelled.");
  }

  async run(): Promise<Json> {
    const timer = setTimeout(
      () => this.stop("script-limit", `The run reached its time limit (${SCRIPT_LIMITS.stopMs / 1000} s). A call still running then has an unknown outcome.`),
      SCRIPT_LIMITS.stopMs,
    );
    let outcome: SandboxOutcome;
    try {
      outcome = await runSandboxed(this.job.code, await this.functions(), (name, args) => this.enqueue(name, args), this.stopping.signal);
    } catch {
      outcome = { status: "failed", code: "script-error", message: "The script could not run." };
    }
    // Calls the script did not await are still made, unless it failed.
    if (outcome.status === "done" && !this.stopping.signal.aborted) await Promise.race([this.queue, this.stopped]);
    const end = this.end ?? this.endOf(outcome);
    this.stopping.abort(); // no call starts from here on
    clearTimeout(timer);
    const state = await this.state();
    console.log(
      JSON.stringify({ event: "script_run", tv_id: this.job.tv.tv_id, ms: Date.now() - this.started, calls: this.calls, outcome: end.status === "done" ? "done" : end.code }),
    );
    return scriptResult(end, this.steps, state);
  }

  private async functions(): Promise<string[]> {
    const ir = irConfigured(this.env) && (await getTuyaLink(this.env.DB, this.job.userId));
    return [...TV_FUNCTIONS, ...(ir ? IR_TOOL_NAMES : []), WAIT_ONLINE];
  }

  private endOf(outcome: SandboxOutcome): ScriptEnd {
    if (outcome.status === "done") return { status: "done", value: outcome.value };
    if (outcome.status === "stopped") throw new Error("stopped without a reason");
    const own = !this.thrown.has(outcome.code);
    const why = own ? "The script itself failed: fix it, or make single calls." : "A call failed and the script did not catch it.";
    return { status: "failed", code: own ? "script-error" : outcome.code, why, screen: outcome.message };
  }

  private stop(code: string, why: string, screen?: string): void {
    if (this.stopping.signal.aborted) return;
    this.end = { status: "stopped", code, why, screen };
    this.stopping.abort();
  }

  /** Ends the run from inside a call. */
  private halt(code: string, why: string, screen?: string): never {
    this.stop(code, why, screen);
    throw new ScriptError(code, why);
  }

  private enqueue(name: string, args: unknown): Promise<unknown> {
    const answer = this.queue.then(() => this.call(name, args));
    this.queue = answer.catch(() => {});
    return answer;
  }

  private async call(name: string, args: unknown): Promise<unknown> {
    this.stopping.signal.throwIfAborted();
    if (Date.now() - this.started >= SCRIPT_LIMITS.callByMs) {
      this.halt("script-limit", `No new call is started after ${SCRIPT_LIMITS.callByMs / 1000} s.`);
    }
    if (name !== WAIT_ONLINE) {
      if (this.calls >= SCRIPT_LIMITS.calls) this.halt("script-limit", `A script makes at most ${SCRIPT_LIMITS.calls} calls.`);
      this.calls++;
    }
    const step: Step = { name, outcome: "no answer" };
    this.steps.push(step);
    const previous = this.previous;
    this.previous = undefined;
    try {
      if (!args || typeof args !== "object" || Array.isArray(args)) throw new ScriptError("bad-args", "Pass the arguments as one object.");
      const value = name === WAIT_ONLINE ? await this.waitOnline(args as Json) : await this.tool(name, args as Json, previous);
      step.outcome = "ok";
      return value;
    } catch (e) {
      // A run that stopped has its reason: what fails after that is not the call's outcome.
      if (!(e instanceof ScriptError) && this.stopping.signal.aborted) throw e;
      const error = e instanceof ScriptError ? e : new ScriptError("internal", "The relay could not run the call; its outcome is unknown.");
      step.outcome = error.code;
      this.thrown.add(error.code);
      throw error;
    }
  }

  private async tool(name: string, args: Json, previous: Json | undefined): Promise<unknown> {
    if ("confirmed" in args) this.halt("policy-blocked", "A script cannot confirm anything. Ask the user, then make that one call yourself.");
    if ("screenshot" in args || "tv" in args) throw new ScriptError("bad-args", "screenshot and tv are not arguments of a call in a script.");
    if (isPress(name, args) && !(await this.readable(previous))) {
      this.halt("blind-press", "The TV cannot read this screen, so a script may not press on it. Use single calls and look at screenshots.");
    }
    const msg = this.request(name, { ...args, tv: this.job.tv.slug }, this.job.requestId);
    const answer = await callTool(this.env, this.job.userId, this.job.origin, msg, {
      deadline: this.started + SCRIPT_LIMITS.stopMs,
      signal: this.stopping.signal,
      mayPress: (key) => IR_KEYS.has(key),
    });
    return this.value(name, args, answer);
  }

  /** What the call gives the script, or its error: thrown to the script, or the end of the run. */
  private value(name: string, args: Json, answer: ToolAnswer): unknown {
    const result = resultOf(answer);
    if (!result) throw new ScriptError("internal", "The TV sent no answer.");
    if (!result.isError) {
      if (answer.from === "tv") this.previous = result.structuredContent;
      return result.structuredContent ?? { text: textOf(result) };
    }
    const error = errorOf(result);
    const code = error?.code ?? "internal";
    const message = error?.message ?? textOf(result);
    // A relay's "timeout" means the outcome is unknown; the TV's own (wait_for) is an ordinary failure.
    if (answer.from === "relay" && RELAY_ENDS.has(code)) this.halt(code, message);
    if (code === "needs-confirmation") {
      this.halt(
        code,
        `${message} A script cannot confirm: after the user's yes, make that one call yourself, as a normal tool call.`,
        `Call: ${name} ${JSON.stringify(args)}\nSummary: ${error?.details?.confirmation?.summary ?? "none"}`,
      );
    }
    throw new ScriptError(code, message);
  }

  private request(name: string, args: Json, id: ScriptJob["requestId"]): Json {
    // Old TVs ignore _meta and always send the data.
    return { jsonrpc: "2.0", id, method: "tools/call", params: { name, arguments: args, _meta: { "tvmcp/structured": true } } };
  }

  /** A snapshot the relay takes for itself: not the script's call, not counted. */
  private snapshot(args: Json, deadline: number): Promise<ToolAnswer> {
    return sendToTv(this.env, this.job.tv, this.request("snapshot", args, "relay-snapshot"), deadline);
  }

  private async readable(previous: Json | undefined): Promise<boolean> {
    let data = previous;
    if (!data?.snapshot) {
      const answer = await this.snapshot({}, this.started + SCRIPT_LIMITS.stopMs);
      const error = answer.from === "relay" ? errorOf(resultOf(answer)) : undefined;
      if (error) this.halt(error.code, error.message);
      data = resultOf(answer)?.structuredContent;
      this.stopping.signal.throwIfAborted();
    }
    const tree = treeOf(data);
    return tree === "good" || tree === "partial";
  }

  private async waitOnline(args: Json): Promise<Json> {
    const seconds = args.timeout_s ?? 30;
    if (typeof seconds !== "number" || !(seconds > 0)) throw new ScriptError("bad-args", "timeout_s is a number of seconds.");
    const until = Math.min(Date.now() + seconds * 1000, this.started + SCRIPT_LIMITS.stopMs);
    for (;;) {
      const { online } = await tvLink(this.env, this.job.tv.tv_id).status();
      if (online || this.stopping.signal.aborted || Date.now() >= until) return { online };
      await new Promise((resolve) => setTimeout(resolve, Math.min(SCRIPT_LIMITS.pollMs, until - Date.now())));
    }
  }

  /** The TV's state after the run, as content blocks: the TV's snapshot, with an image where its text says little. */
  private async state(): Promise<Json[]> {
    const deadline = this.started + SCRIPT_LIMITS.answerMs;
    const note = (text: string): Json[] => [{ type: "text", text }];
    const unknown = "The TV's state after the run is unknown: call tv_snapshot.";
    if (Date.now() >= deadline) return note(unknown);
    let answer = await this.snapshot({}, deadline);
    const tree = treeOf(resultOf(answer)?.structuredContent);
    if ((tree === "opaque" || tree === "none") && Date.now() < deadline) {
      const seen = await this.snapshot({ screenshot: true }, deadline);
      if (seen.from === "tv") answer = seen;
    }
    if (answer.from === "tv") return resultOf(answer)?.content ?? note(unknown);
    return note(errorOf(resultOf(answer))?.code === "tv-offline" ? "The TV is offline, so its screen is unknown." : unknown);
  }
}
