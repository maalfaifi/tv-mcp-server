import { describe, expect, it } from "vitest";
import { runSandboxed, ScriptError, type HostCall } from "../src/sandbox";

const echo: HostCall = async (_name, args) => args;
const run = (code: string, call: HostCall = echo, signal = new AbortController().signal) => runSandboxed(code, ["snapshot"], call, signal);

describe("runSandboxed", () => {
  it("calls the given functions in loops and in parallel and returns the script's value", async () => {
    const calls: unknown[] = [];
    const code = "for (let i = 0; i < 25; i++) await tv.snapshot({ i }); return Promise.all([tv.snapshot({ a: 1 }), tv.snapshot()]);";
    const out = await run(code, async (name, args) => (calls.push([name, args]), args));
    expect(out).toEqual({ status: "done", value: [{ a: 1 }, {}] });
    expect(calls).toHaveLength(27);
    expect(calls[24]).toEqual(["snapshot", { i: 24 }]);
    expect(await run("console.log(1)")).toEqual({ status: "done", value: null });
  });

  it("lets the script catch a ScriptError, and hides any other error's text", async () => {
    const call: HostCall = async (_n, args) => {
      throw (args as { own?: boolean }).own ? new ScriptError("target-stale", "Gone.") : new Error("secret");
    };
    const caught = await run("try { await tv.snapshot({ own: true }) } catch (e) { return [e.code, e.message] }", call);
    expect(caught).toEqual({ status: "done", value: ["target-stale", "Gone."] });
    expect(await run("await tv.snapshot({ own: true })", call)).toEqual({ status: "failed", code: "target-stale", message: "Gone." });
    expect(JSON.stringify(await run("await tv.snapshot()", call))).not.toContain("secret");
  });

  it("gives the script nothing of the Worker", async () => {
    const code = `
      const seen = ["fetch", "process", "env", "self", "WebSocket", "caches", "crypto", "setTimeout", "call"].filter((k) => k in globalThis);
      let module = "loaded"; try { await import("cloudflare:workers") } catch { module = "refused" }
      return { seen, module, fetch: typeof tv.snapshot.constructor("return this")().fetch }`;
    expect(await run(code)).toEqual({ status: "done", value: { seen: [], module: "refused", fetch: "undefined" } });
  });

  it("has room for a full run of large snapshots", async () => {
    const snapshot = { elements: Array.from({ length: 200 }, (_, ref) => ({ ref, label: `Item ${ref}`, bounds: [1, 2, 3, 4] })) };
    const code = "const kept = []; for (let i = 0; i < 25; i++) kept.push(await tv.snapshot()); return kept.length;";
    expect(await run(code, async () => snapshot)).toEqual({ status: "done", value: 25 });
  });

  it.each([
    ["an endless loop", "while (true) {}", /interrupted/],
    ["one that catches its own interruption", "while (true) { try { while (true) {} } catch {} }", /interrupted/],
    ["an endless promise loop", "for (;;) await 0", /interrupted/],
    ["a slow regular expression", "return /^(a+)+$/.test('a'.repeat(40) + 'b')", /interrupted/],
    ["code after a closed wrapper", "})(); while (true) {} (() => {", /interrupted/],
    ["memory freed but kept by the engine", "const a = []; for (;;) a.push('x'.repeat(1e5) + a.length)", /out of memory/],
    ["too much memory", "return new ArrayBuffer(1e9).byteLength", /out of memory/],
    ["endless recursion", "const f = () => f(); f()", /stack overflow/],
    ["a syntax error", "\nreturn (", /SyntaxError.*line/],
    ["a promise that never settles", "await new Promise(() => {})", /never happens/],
    ["a wait after a call whose arguments are not JSON", "try { await tv.snapshot(() => 1) } catch {} await new Promise(() => {})", /never happens/],
    ["a thrown string", "throw 'x'", /threw: x/],
  ])("ends %s", async (_what, code, message) => {
    expect(await run(code)).toMatchObject({ status: "failed", code: "script-error", message: expect.stringMatching(message) });
  });

  it("stops at once when aborted, though a call still runs", async () => {
    const stop = new AbortController();
    const never: HostCall = () => (setTimeout(() => stop.abort(), 5), new Promise(() => {}));
    expect(await run("try { await tv.snapshot() } catch {} return 1", never, stop.signal)).toEqual({ status: "stopped" });
  });

  it("keeps runs apart", async () => {
    await run("globalThis.left = 1; Object.prototype.left = 1");
    expect(await run("return typeof left")).toEqual({ status: "done", value: "undefined" });
  });
});
