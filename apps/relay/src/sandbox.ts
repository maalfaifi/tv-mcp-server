// Runs JavaScript written by an AI app in QuickJS (WebAssembly): the script gets only the functions passed in, no
// network, no bindings, nothing of the Worker. Knows nothing about TVs.
import baseVariant from "@jitl/quickjs-wasmfile-release-sync";
import { newQuickJSWASMModuleFromVariant, newVariant, type QuickJSContext, type QuickJSHandle } from "quickjs-emscripten-core";
// By path: wrangler bundles WebAssembly only from a specifier that ends in .wasm, which the package does not export.
import wasmModule from "../node_modules/@jitl/quickjs-wasmfile-release-sync/dist/emscripten-module.wasm";

const WASM_PAGE = 64 * 1024;
/**
 * All the memory a run has, fixed when it starts (16 MB, the engine's minimum). QuickJS's own limit is not enough: it
 * does not count what the allocator keeps after a free, so a script could grow the instance to 2 GB, and Cloudflare
 * then resets the isolate with every Durable Object in it.
 */
const INSTANCE_PAGES = 256;
/** What the script's values may take of it: below the instance's size, so that it fails with a clean error. */
const MEMORY_BYTES = (INSTANCE_PAGES * WASM_PAGE) / 2;
const STACK_BYTES = 256 * 1024;
/**
 * QuickJS asks about every 10,000 steps whether to go on. Counted, not timed: a Worker's clock stands still while code
 * runs. Slow built-ins count as one step, so the hard stop is the Durable Object's own CPU limit.
 */
const MAX_INTERRUPTS = 200;

/** A function's failure that the script can catch: it sees `message` and `code`. */
export class ScriptError extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

/** Runs one of the functions the script may call. Arguments and result are plain JSON. */
export type HostCall = (name: string, args: unknown) => Promise<unknown>;

export type SandboxOutcome =
  | { status: "done"; value: unknown }
  | { status: "failed"; code: string; message: string }
  | { status: "stopped" };

function newEngine() {
  const wasmMemory = new WebAssembly.Memory({ initial: INSTANCE_PAGES, maximum: INSTANCE_PAGES });
  return newQuickJSWASMModuleFromVariant(newVariant(baseVariant, { wasmModule, wasmMemory }));
}

/**
 * Runs `code` as the body of an async function in which `tv.<name>(args)` calls `call(name, args)`. Aborting `signal`
 * stops it at its next wait. Each run gets its own WebAssembly instance, dropped whole afterwards, so handles are not freed.
 */
export async function runSandboxed(code: string, names: Iterable<string>, call: HostCall, signal: AbortSignal): Promise<SandboxOutcome> {
  const ctx = (await newEngine()).newContext();
  let interrupts = 0;
  ctx.runtime.setMemoryLimit(MEMORY_BYTES);
  ctx.runtime.setMaxStackSize(STACK_BYTES);
  ctx.runtime.setInterruptHandler(() => ++interrupts > MAX_INTERRUPTS);

  let running = 0;
  let wake = () => {};
  signal.addEventListener("abort", () => wake(), { once: true });
  const host = ctx.newFunction("call", (nameHandle, argsHandle) => {
    // Read first: what is not JSON (a function, say) throws into the script before the call counts as running.
    const [name, args] = [ctx.getString(nameHandle), JSON.parse(ctx.getString(argsHandle)) as unknown];
    const answer = ctx.newPromise();
    running++;
    void call(name, args)
      .then(
        (value) => !signal.aborted && answer.resolve(ctx.newString(JSON.stringify(value ?? null))),
        (error: unknown) => !signal.aborted && answer.reject(errorHandle(ctx, error)),
      )
      .finally(() => {
        running--;
        wake();
      });
    return answer.handle;
  });
  ctx.setProp(ctx.global, "call", host);
  const setup = ctx.evalCode(`{
    const { call } = globalThis, { parse, stringify } = JSON;
    delete globalThis.call;
    globalThis.tv = Object.freeze(Object.fromEntries(${JSON.stringify([...names])}.map(
      (name) => [name, async (args = {}) => parse(await call(name, stringify(args)))])));
    globalThis.console = { log() {}, info() {}, warn() {}, error() {} };
  }`);
  if (setup.error) return failure(ctx, setup.error);

  const script = ctx.evalCode(`(async () => {${code}\n})().then((value) => JSON.stringify(value) ?? "null")`, "script");
  if (script.error) return failure(ctx, script.error);
  for (;;) {
    if (signal.aborted) return { status: "stopped" };
    const jobs = ctx.runtime.executePendingJobs();
    if (jobs.error) return failure(ctx, jobs.error);
    const state = ctx.getPromiseState(script.value);
    if (state.type === "fulfilled") return { status: "done", value: JSON.parse(ctx.getString(state.value)) };
    if (state.type === "rejected") return failure(ctx, state.error);
    if (running === 0) return { status: "failed", code: "script-error", message: "The script waits for something that never happens." };
    await new Promise<void>((resolve) => (wake = resolve));
  }
}

function errorHandle(ctx: QuickJSContext, error: unknown): QuickJSHandle {
  const known = error instanceof ScriptError;
  const handle = ctx.newError(known ? error.message : "The call failed.");
  ctx.setProp(handle, "code", ctx.newString(known ? error.code : "internal"));
  return handle;
}

function failure(ctx: QuickJSContext, handle: QuickJSHandle): SandboxOutcome {
  const error: unknown = ctx.dump(handle);
  if (!error || typeof error !== "object") return { status: "failed", code: "script-error", message: `The script threw: ${String(error)}` };
  const { code, name, message, stack } = error as Record<string, unknown>;
  if (typeof code === "string") return { status: "failed", code, message: String(message) };
  const line = /script:(\d+)/.exec(String(stack))?.[1];
  return { status: "failed", code: "script-error", message: `${name}: ${message}${line ? ` (line ${line})` : ""}` };
}
