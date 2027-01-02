import { describe, expect, it } from "vitest";
import bundle from "../src/generated/tools.json";
import { resolveTv } from "../src/tool-call";
import { connectTv, createUser, fetchRelay, getAccessToken, mcp, notify, pairTv, waitFor } from "./helpers";

type Rpc = { jsonrpc: string; id: unknown; result?: any; error?: { code: number; message: string } };

async function rpc(res: Response): Promise<Rpc> {
  expect(res.status).toBe(200);
  return res.json<Rpc>();
}

describe("/mcp auth", () => {
  it("401 with a resource-metadata challenge without a token", async () => {
    const res = await fetchRelay("/mcp", { method: "POST", body: "{}" });
    expect(res.status).toBe(401);
    expect(res.headers.get("WWW-Authenticate")).toContain("resource_metadata=");
    const meta = await fetchRelay("/.well-known/oauth-protected-resource/mcp");
    expect(meta.status).toBe(200);
    expect(await meta.json()).toMatchObject({ resource: "https://relay.example/mcp" });
    const as = await fetchRelay("/.well-known/oauth-authorization-server");
    expect(await as.json()).toMatchObject({
      authorization_endpoint: "https://relay.example/authorize",
      token_endpoint: "https://relay.example/token",
      registration_endpoint: "https://relay.example/register",
      code_challenge_methods_supported: ["S256"],
    });
  });

  it("refresh tokens work", async () => {
    const user = await createUser();
    const t = await getAccessToken(user);
    const res = await fetchRelay("/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: t.refresh_token, client_id: t.client_id }).toString(),
    });
    expect(res.status).toBe(200);
    const fresh = await res.json<{ access_token: string }>();
    expect((await rpc(await mcp(fresh.access_token, "ping"))).result).toEqual({});
  });
});

describe("/mcp protocol", () => {
  it("initialize negotiates the protocol version and serves guide + relay instructions", async () => {
    const { access_token } = await getAccessToken(await createUser());
    const a = await rpc(await mcp(access_token, "initialize", { protocolVersion: "2025-03-26", capabilities: {}, clientInfo: { name: "t", version: "1" } }));
    expect(a.result.protocolVersion).toBe("2025-03-26");
    const b = await rpc(await mcp(access_token, "initialize", { protocolVersion: "2099-01-01" }));
    expect(b.result.protocolVersion).toBe("2025-06-18");
    expect(b.result.capabilities).toEqual({ tools: { listChanged: false }, resources: { listChanged: false } });
    expect(b.result.serverInfo.name).toBe("tvmcp-relay");
    expect(b.result._meta["tvmcp/contract_version"]).toBe(bundle.contract_version);
    // The TV's guide, whole, with the relay's sections between its essentials and its details.
    const instructions = b.result.instructions as string;
    const relay = instructions.slice(instructions.indexOf("## Scripts"), instructions.indexOf("## Seeing"));
    expect(instructions.replace(relay, "")).toBe(bundle.instructions);
    for (const topic of ["tv_run_script", "tv_guide", "tv_list_tvs", "tv-offline", "plan-limit"]) expect(relay).toContain(topic);
    expect(bundle.instructions).not.toContain("run_script");
    // Claude Code cuts a claude.ai connector's instructions at 2,048 characters: the essentials must survive.
    for (const heading of ["## Safety", "## Each step"]) expect(instructions.slice(0, instructions.indexOf(relay))).toContain(heading);
    expect(instructions.indexOf("## Seeing")).toBeLessThanOrEqual(2048);
  });

  it("notifications get 202, GET/DELETE 405, bad JSON 400, unknown method -32601, bad protocol header 400", async () => {
    const { access_token } = await getAccessToken(await createUser());
    expect((await notify(access_token, "notifications/initialized", {})).status).toBe(202);
    const auth = { Authorization: `Bearer ${access_token}` };
    expect((await fetchRelay("/mcp", { method: "GET", headers: auth })).status).toBe(405);
    expect((await fetchRelay("/mcp", { method: "DELETE", headers: auth })).status).toBe(405);
    const bad = await fetchRelay("/mcp", { method: "POST", headers: auth, body: "{nope" });
    expect(bad.status).toBe(400);
    expect(await bad.json()).toMatchObject({ id: null, error: { code: -32700 } });
    const batch = await fetchRelay("/mcp", { method: "POST", headers: auth, body: "[]" });
    expect(batch.status).toBe(400);
    expect((await rpc(await mcp(access_token, "prompts/list"))).error?.code).toBe(-32601);
    const pv = await fetchRelay("/mcp", { method: "POST", headers: { ...auth, "MCP-Protocol-Version": "1999-01-01" }, body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "ping" }) });
    expect(pv.status).toBe(400);
  });

  it("initialize ignores an unknown MCP-Protocol-Version header (Gemini sends its newest)", async () => {
    const { access_token } = await getAccessToken(await createUser());
    const res = await fetchRelay("/mcp", {
      method: "POST",
      headers: { Authorization: `Bearer ${access_token}`, "Content-Type": "application/json", "MCP-Protocol-Version": "2025-11-25" },
      body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "initialize", params: { protocolVersion: "2025-11-25", capabilities: {}, clientInfo: { name: "g", version: "1" } } }),
    });
    expect(res.status).toBe(200);
    expect(((await res.json()) as { result: { protocolVersion: string } }).result.protocolVersion).toBe("2025-06-18");
  });

  it("tools/list = the bundled tools with an optional tv property, plus the relay's own", async () => {
    const { access_token } = await getAccessToken(await createUser());
    const { result } = await rpc(await mcp(access_token, "tools/list"));
    const names = result.tools.map((t: { name: string }) => t.name);
    expect(names).toEqual([...bundle.tools.map((t) => t.name), "list_tvs", "run_script", "show_details"]);
    for (const tool of result.tools) {
      if (["list_tvs", "run_script", "show_details"].includes(tool.name)) continue;
      expect(tool.inputSchema.properties.tv).toMatchObject({ type: "string" });
      expect(tool.inputSchema.required ?? []).not.toContain("tv");
      const original = bundle.tools.find((t) => t.name === tool.name)!;
      const { tv: _tv, ...rest } = tool.inputSchema.properties;
      expect(rest).toEqual((original.inputSchema as { properties?: object }).properties ?? {});
    }
  });
});

describe("/mcp tools/call", () => {
  it("serves the initialize guide even when the paired TV is offline", async () => {
    const user = await createUser();
    await pairTv(user);
    const { access_token } = await getAccessToken(user);
    const { instructions } = (await rpc(await mcp(access_token, "initialize", { protocolVersion: "2025-06-18" }))).result;
    expect(instructions.length).toBeLessThanOrEqual(4096); // Claude Code cuts the rest
    for (const args of [{}, { tv: "living_room" }]) {
      const { result } = await rpc(await mcp(access_token, "tools/call", { name: "guide", arguments: args }));
      expect(result.content).toEqual([{ type: "text", text: instructions }]);
      expect(result.structuredContent).toBeUndefined(); // sent once
    }
    const bad = await rpc(await mcp(access_token, "tools/call", { name: "guide", arguments: { extra: true } }));
    expect(bad.result).toMatchObject({ isError: true, structuredContent: { error: { code: "bad-args" } } });
  });

  it("routes to the only TV, strips tv, keeps the client's id", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const seen: Record<string, unknown>[] = [];
    await connectTv(tv, {
      handler: (m) => {
        seen.push(m);
        return { jsonrpc: "2.0", id: m.id, result: { content: [{ type: "text", text: "ok" }], structuredContent: { ok: true } } };
      },
    });
    const { access_token } = await getAccessToken(user);
    const res = await rpc(await mcp(access_token, "tools/call", { name: "key", arguments: { key: "DOWN", tv: "living_room" } }, "abc-1"));
    expect(res).toEqual({ jsonrpc: "2.0", id: "abc-1", result: { content: [{ type: "text", text: "ok" }], structuredContent: { ok: true } } });
    expect(seen[0]).toEqual({ jsonrpc: "2.0", id: "abc-1", method: "tools/call", params: { name: "key", arguments: { key: "DOWN" } } });
    // No tv argument with one TV works too.
    const res2 = await rpc(await mcp(access_token, "tools/call", { name: "snapshot", arguments: {}, _meta: { "tvmcp/structured": true } }, 42));
    expect(res2.id).toBe(42);
    expect(seen[1]).toMatchObject({ id: 42, params: { name: "snapshot", arguments: {}, _meta: { "tvmcp/structured": true } } });
  });

  it("forwards media and volume as cmd for older TVs and rejects ambiguous arguments", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const seen: unknown[] = [];
    await connectTv(tv, {
      handler: (m) => {
        seen.push(m.params);
        return { jsonrpc: "2.0", id: m.id, result: { content: [] } };
      },
    });
    const { access_token } = await getAccessToken(user);
    const call = async (name: string, args: object) => rpc(await mcp(access_token, "tools/call", { name, arguments: args }));
    await call("media", { action: "seek_to", seconds: 42 });
    await call("volume", { action: "set", level: 10 });
    await call("media", { cmd: "play" });
    await call("volume", { cmd: "mute" });
    for (const cmd of ["play", "pause"]) {
      const bad = await call("media", { action: "play", cmd });
      expect(bad.result.structuredContent.error.code).toBe("bad-args");
    }
    expect(seen).toEqual([
      { name: "media", arguments: { cmd: "seek_to", seconds: 42 } },
      { name: "volume", arguments: { cmd: "set", level: 10 } },
      { name: "media", arguments: { cmd: "play" } },
      { name: "volume", arguments: { cmd: "mute" } },
    ]);
  });

  it("returns the TV's JSON-RPC error with the client's id", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    await connectTv(tv, { handler: (m) => ({ jsonrpc: "2.0", id: m.id, error: { code: -32602, message: "nope" } }) });
    const { access_token } = await getAccessToken(user);
    const res = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }, 9));
    expect(res).toEqual({ jsonrpc: "2.0", id: 9, error: { code: -32602, message: "nope" } });
  });

  it("picks among several TVs by tv name; errors list the names", async () => {
    const user = await createUser();
    const living = await pairTv(user, "Living Room");
    const bedroom = await pairTv(user, "Bedroom");
    await connectTv(living, { handler: (m) => ({ jsonrpc: "2.0", id: m.id, result: { content: [], structuredContent: { tv: "living" } } }) });
    await connectTv(bedroom, { handler: (m) => ({ jsonrpc: "2.0", id: m.id, result: { content: [], structuredContent: { tv: "bedroom" } } }) });
    const { access_token } = await getAccessToken(user);
    const pick = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: { tv: "Bedroom" } }));
    expect(pick.result.structuredContent).toEqual({ tv: "bedroom" });
    const none = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }));
    expect(none.result.isError).toBe(true);
    expect(none.result.structuredContent.error).toMatchObject({ code: "unknown-tv", details: { tvs: ["living_room", "bedroom"] } });
    const wrong = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: { tv: "kitchen" } }));
    expect(wrong.result.structuredContent.error.code).toBe("unknown-tv");
    expect(wrong.result.content[0].text).toContain("living_room, bedroom");
  });

  it("tv-offline at once; contract-mismatch; unknown tool -32602; no TV at all", async () => {
    const user = await createUser();
    const { access_token } = await getAccessToken(user);
    const empty = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }));
    expect(empty.result.structuredContent.error.code).toBe("unknown-tv");
    const tv = await pairTv(user);
    const offline = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }));
    expect(offline.result).toMatchObject({ isError: true, structuredContent: { error: { code: "tv-offline", retryable: true, committed: false } } });
    await connectTv(tv, { contract: "0.2.0", handler: (m) => ({ jsonrpc: "2.0", id: m.id, result: {} }) });
    const mismatch = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }));
    expect(mismatch.result.structuredContent.error).toMatchObject({ code: "contract-mismatch", details: { tv_contract: "0.2.0", relay_contract: "0.4.6" } });
    const unknown = await rpc(await mcp(access_token, "tools/call", { name: "tv_info", arguments: {} }));
    expect(unknown.error?.code).toBe(-32602);
  });

  it("answers the task tools contract 0.4.0 removed itself, though a 0.3 TV still has them", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const { access_token } = await getAccessToken(user);
    const names: unknown[] = [];
    await connectTv(tv, { contract: "0.3.5", handler: (m) => (names.push((m.params as { name: string }).name), { jsonrpc: "2.0", id: m.id, result: {} }) });
    for (const name of ["task_start", "task_heartbeat", "task_end"]) {
      const res = await rpc(await mcp(access_token, "tools/call", { name, arguments: {} }));
      expect(res.error).toMatchObject({ code: -32602, message: `Unknown tool: ${name}` });
    }
    expect((await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: {} }))).error).toBeUndefined();
    expect(names).toEqual(["info"]);
  });

  it("list_tvs shows names, online state and contract", async () => {
    const user = await createUser();
    const a = await pairTv(user, "Living Room");
    await pairTv(user, "Bedroom");
    await connectTv(a);
    const { access_token } = await getAccessToken(user);
    const res = await rpc(await mcp(access_token, "tools/call", { name: "list_tvs", arguments: {} }));
    expect(res.result.structuredContent.tvs).toMatchObject([
      { tv: "living_room", name: "Living Room", online: true, contract: "0.3.0", model: "MiTV-MOOQ0" },
      { tv: "bedroom", name: "Bedroom", online: false },
    ]);
  });

  it("a user only sees their own TVs", async () => {
    const owner = await createUser("Owner");
    const tv = await pairTv(owner, "Living Room");
    await connectTv(tv, { handler: (m) => ({ jsonrpc: "2.0", id: m.id, result: {} }) });
    const { access_token } = await getAccessToken(await createUser("Other"));
    const res = await rpc(await mcp(access_token, "tools/call", { name: "info", arguments: { tv: "living_room" } }));
    expect(res.result.structuredContent.error.code).toBe("unknown-tv");
  });

  it("forwards notifications/cancelled to the user's TVs", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const fake = await connectTv(tv, { handler: () => null });
    const { access_token } = await getAccessToken(user);
    const res = await notify(access_token, "notifications/cancelled", { requestId: 5 });
    expect(res.status).toBe(202);
    await waitFor(() => fake.received.some((m) => m.type === "rpc"));
    expect(fake.received.find((m) => m.type === "rpc")!.rpc).toEqual({ jsonrpc: "2.0", method: "notifications/cancelled", params: { requestId: 5 } });
  });
});

describe("resolveTv", () => {
  const tvs = [
    { tv_id: "tv_a", slug: "living_room", name: "Living Room", model: null, contract: null, last_seen: null },
    { tv_id: "tv_b", slug: "bedroom", name: "Bedroom", model: null, contract: null, last_seen: null },
  ];
  it("matches slug or name, case-insensitively", () => {
    expect(resolveTv(tvs, "LIVING_ROOM")).toMatchObject({ ok: true, tv: { tv_id: "tv_a" } });
    expect(resolveTv(tvs, "bedroom")).toMatchObject({ ok: true, tv: { tv_id: "tv_b" } });
    expect(resolveTv(tvs.slice(0, 1), undefined)).toMatchObject({ ok: true, tv: { tv_id: "tv_a" } });
    expect(resolveTv(tvs, undefined)).toMatchObject({ ok: false });
  });
});
