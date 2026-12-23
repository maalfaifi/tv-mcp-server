import { env } from "cloudflare:workers";
import { afterEach, describe, expect, it, vi } from "vitest";
import { compatLine, servesTv, SILENT_MS } from "../src/tvlink";
import { connectTv, createUser, fetchRelay, linkStub, pairTv, postForm, waitFor, type FakeTv } from "./helpers";

const CALL = { jsonrpc: "2.0", id: 7, method: "tools/call", params: { name: "info", arguments: {} } };

/** Sets the relay's clock `ms` away from real time. Ping timestamps come from the runtime and stay real. */
function shiftClock(ms: number): void {
  const shifted = Date.now() + ms;
  vi.spyOn(Date, "now").mockReturnValue(shifted);
}

async function ping(fake: FakeTv): Promise<void> {
  const pong = new Promise<void>((resolve) => fake.ws.addEventListener("message", (e) => e.data === "pong" && resolve()));
  fake.ws.send("ping");
  await pong;
}

describe("TvLink", () => {
  it("is offline with no socket: answers at once", async () => {
    const tv = await pairTv(await createUser());
    const started = Date.now();
    const out = await linkStub(tv.tvId).call(CALL, 30_000, "0.3.0");
    expect(out).toMatchObject({ ok: false, code: "tv-offline" });
    expect(Date.now() - started).toBeLessThan(1000);
    expect(await linkStub(tv.tvId).status()).toEqual({ online: false, hello: null });
  });

  it("records hello (contract, model) and updates the TV row", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv, { contract: "0.3.1" });
    const st = await linkStub(tv.tvId).status();
    expect(st).toEqual({ online: true, hello: { relay_version: 1, contract: "0.3.1", server: "0.3.0", model: "MiTV-MOOQ0" } });
    const row = await env.DB.prepare("SELECT contract, last_seen FROM tvs WHERE tv_id = ?").bind(tv.tvId).first<{ contract: string; last_seen: number }>();
    expect(row?.contract).toBe("0.3.1");
    expect(row?.last_seen).toBeGreaterThan(Date.now() - 10_000);
  });

  it("forwards rpc frames and matches rpc_result by id", async () => {
    const tv = await pairTv(await createUser());
    const fake = await connectTv(tv, { handler: (rpc) => ({ jsonrpc: "2.0", id: rpc.id, result: { ok: rpc.params } }) });
    const out = await linkStub(tv.tvId).call(CALL, 5000, "0.3.0");
    expect(out).toEqual({ ok: true, rpc: { jsonrpc: "2.0", id: 7, result: { ok: CALL.params } } });
    const frame = fake.received.find((m) => m.type === "rpc")!;
    expect(frame.id).toMatch(/^req_[A-Za-z0-9_-]+$/);
    expect(frame.rpc).toEqual(CALL);
  });

  it("answers concurrent calls in any order", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv, {
      handler: async (rpc) => {
        const delay = rpc.id === 1 ? 50 : 0;
        await new Promise((r) => setTimeout(r, delay));
        return { jsonrpc: "2.0", id: rpc.id, result: {} };
      },
    });
    const [a, b] = await Promise.all([
      linkStub(tv.tvId).call({ ...CALL, id: 1 }, 5000, "0.3.0"),
      linkStub(tv.tvId).call({ ...CALL, id: 2 }, 5000, "0.3.0"),
    ]);
    expect(a).toEqual({ ok: true, rpc: { jsonrpc: "2.0", id: 1, result: {} } });
    expect(b).toEqual({ ok: true, rpc: { jsonrpc: "2.0", id: 2, result: {} } });
  });

  it("times out when the TV does not answer", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv); // no handler: never answers
    const out = await linkStub(tv.tvId).call(CALL, 150, "0.3.0");
    expect(out).toMatchObject({ ok: false, code: "timeout" });
  });

  it("refuses a TV on another contract line", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv, { contract: "0.2.0" });
    const out = await linkStub(tv.tvId).call(CALL, 5000, "0.3.0");
    expect(out).toMatchObject({ ok: false, code: "contract-mismatch" });
    expect(compatLine("0.3.9")).toBe("0.3");
    expect(compatLine("1.4.0")).toBe("1");
    expect(servesTv("0.4.0", "0.3.2")).toBe(true);
    expect(servesTv("0.4.0", "0.4.7")).toBe(true);
    expect(servesTv("0.4.0", "0.5.0")).toBe(false);
    expect(servesTv("0.5.0", "0.3.2")).toBe(false);
  });

  it("is still connecting until hello", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv, { hello: false });
    expect(await linkStub(tv.tvId).call(CALL, 5000, "0.3.0")).toMatchObject({ ok: false, code: "tv-offline" });
  });

  it("a new connection replaces the old one (close 4000)", async () => {
    const tv = await pairTv(await createUser());
    const first = await connectTv(tv, { handler: () => ({ jsonrpc: "2.0", id: 7, result: { from: "first" } }) });
    const second = await connectTv(tv, { handler: () => ({ jsonrpc: "2.0", id: 7, result: { from: "second" } }) });
    expect((await first.closed).code).toBe(4000);
    expect(await linkStub(tv.tvId).call(CALL, 5000, "0.3.0")).toEqual({ ok: true, rpc: { jsonrpc: "2.0", id: 7, result: { from: "second" } } });
    expect(second.received.filter((m) => m.type === "rpc")).toHaveLength(1);
  });

  it("fails a pending call when the TV disconnects", async () => {
    const tv = await pairTv(await createUser());
    const fake = await connectTv(tv);
    const pending = linkStub(tv.tvId).call(CALL, 5000, "0.3.0");
    await waitFor(() => fake.received.some((m) => m.type === "rpc"));
    fake.ws.close(1000, "bye");
    expect(await pending).toMatchObject({ ok: false, code: "tv-offline" });
  });

  it("answers the ping keepalive with pong", async () => {
    const tv = await pairTv(await createUser());
    const fake = await connectTv(tv);
    await ping(fake);
  });

  it("unpair on the account page closes the socket with 4401", async () => {
    const user = await createUser();
    const tv = await pairTv(user);
    const fake = await connectTv(tv);
    const res = await fetchRelay("/tvs/unpair", {
      method: "POST",
      headers: { Origin: "https://relay.example", Cookie: user.cookie, "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ tv_id: tv.tvId }).toString(),
      redirect: "manual",
    });
    expect(res.status).toBe(303);
    const closed = await fake.closed;
    expect(closed.code).toBe(4401);
    expect(fake.received).toContainEqual({ type: "unpaired" });
    expect(await env.DB.prepare("SELECT 1 FROM user_tvs WHERE tv_id = ?").bind(tv.tvId).first()).toBeNull();
  });

  it("another user cannot unpair my TV", async () => {
    const owner = await createUser();
    const tv = await pairTv(owner);
    const other = await createUser("Mallory");
    const res = await fetchRelay("/tvs/unpair", {
      method: "POST",
      headers: { Origin: "https://relay.example", Cookie: other.cookie, "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ tv_id: tv.tvId }).toString(),
      redirect: "manual",
    });
    expect(res.status).toBe(404);
    expect(await env.DB.prepare("SELECT 1 FROM tvs WHERE tv_id = ?").bind(tv.tvId).first()).not.toBeNull();
  });
});

describe("The TV's name", () => {
  const names = (fake: FakeTv) => fake.received.filter((m) => m.type === "name").map((m) => m.name);
  const rename = (user: { cookie: string }, tvId: string, name: string) => postForm("/tvs/rename", { tv_id: tvId, name }, { Cookie: user.cookie });

  it("reaches a connected TV at once, on the same connection", async () => {
    const user = await createUser();
    const tv = await pairTv(user, "Kiosk");
    const fake = await connectTv(tv, { handler: (rpc) => ({ jsonrpc: "2.0", id: rpc.id, result: {} }) });
    await waitFor(() => names(fake).length === 1);
    expect((await rename(user, tv.tvId, "Skyworth")).status).toBe(303);
    await waitFor(() => names(fake).length === 2);
    expect(names(fake)).toEqual(["Kiosk", "Skyworth"]);
    expect(await linkStub(tv.tvId).call(CALL, 5000, "0.3.0")).toMatchObject({ ok: true });
  });

  it("reaches a TV renamed while offline when it connects, with its old credentials", async () => {
    const user = await createUser();
    const tv = await pairTv(user, "Kiosk");
    expect((await rename(user, tv.tvId, "Skyworth")).status).toBe(303);
    const fake = await connectTv(tv);
    await waitFor(() => names(fake).length === 1);
    expect(names(fake)).toEqual(["Skyworth"]);
  });

  it("ends on the last of several quick renames", async () => {
    const user = await createUser();
    const tv = await pairTv(user, "Kiosk");
    const fake = await connectTv(tv);
    await Promise.all(["One", "Two", "Three"].map((n) => rename(user, tv.tvId, n)));
    await waitFor(() => names(fake).length === 4);
    const row = await env.DB.prepare("SELECT name FROM tvs WHERE tv_id = ?").bind(tv.tvId).first<{ name: string }>();
    expect(names(fake).at(-1)).toBe(row?.name);
  });

  it("does not change for another user's rename", async () => {
    const tv = await pairTv(await createUser(), "Kiosk");
    const fake = await connectTv(tv);
    await waitFor(() => names(fake).length === 1);
    expect((await rename(await createUser("Mallory"), tv.tvId, "Hacked")).status).toBe(404);
    await linkStub(tv.tvId).sendName();
    await waitFor(() => names(fake).length === 2);
    expect(names(fake)).toEqual(["Kiosk", "Kiosk"]);
  });
});

describe("TvLink with a TV that vanished without closing its socket", () => {
  afterEach(() => vi.restoreAllMocks());

  it("is offline once silent for too long: status, and calls at once", async () => {
    const tv = await pairTv(await createUser());
    const fake = await connectTv(tv);
    shiftClock(SILENT_MS + 1000);
    const out = await linkStub(tv.tvId).call(CALL, 1000, "0.3.0");
    expect(out).toMatchObject({ ok: false, code: "tv-offline" });
    expect(fake.received.filter((m) => m.type === "rpc")).toEqual([]);
    expect(await linkStub(tv.tvId).status()).toEqual({ online: false, hello: null });
    expect((await fake.closed).code).toBe(4001);
  });

  it("is offline when its pings stopped", async () => {
    const tv = await pairTv(await createUser());
    await ping(await connectTv(tv));
    shiftClock(SILENT_MS + 1000);
    expect((await linkStub(tv.tvId).status()).online).toBe(false);
  });

  it("is online before its first ping is due", async () => {
    const tv = await pairTv(await createUser());
    await connectTv(tv);
    shiftClock(SILENT_MS - 5000);
    expect((await linkStub(tv.tvId).status()).online).toBe(true);
  });

  it("stays online while it pings", async () => {
    const tv = await pairTv(await createUser());
    shiftClock(-SILENT_MS - 1000);
    const fake = await connectTv(tv);
    await ping(fake);
    vi.restoreAllMocks();
    expect((await linkStub(tv.tvId).status()).online).toBe(true);
  });

  it("stays online after any message", async () => {
    const tv = await pairTv(await createUser());
    shiftClock(-SILENT_MS - 1000);
    await connectTv(tv, {
      handler: (rpc) => {
        vi.restoreAllMocks();
        return { jsonrpc: "2.0", id: rpc.id, result: {} };
      },
    });
    expect(await linkStub(tv.tvId).call(CALL, 5000, "0.3.0")).toMatchObject({ ok: true });
    expect((await linkStub(tv.tvId).status()).online).toBe(true);
  });

  it("fails the calls still waiting for it", async () => {
    const tv = await pairTv(await createUser());
    const fake = await connectTv(tv);
    const pending = linkStub(tv.tvId).call(CALL, 5000, "0.3.0");
    await waitFor(() => fake.received.some((m) => m.type === "rpc"));
    shiftClock(SILENT_MS + 1000);
    await linkStub(tv.tvId).status();
    expect(await pending).toMatchObject({ ok: false, code: "tv-offline" });
  });

  it("works again after reconnecting", async () => {
    const tv = await pairTv(await createUser());
    const first = await connectTv(tv);
    shiftClock(SILENT_MS + 1000);
    expect((await linkStub(tv.tvId).status()).online).toBe(false);
    await connectTv(tv, { handler: (rpc) => ({ jsonrpc: "2.0", id: rpc.id, result: {} }) });
    const call = linkStub(tv.tvId).call(CALL, 5000, "0.3.0");
    await first.closed;
    expect(await call).toMatchObject({ ok: true });
    expect((await linkStub(tv.tvId).status()).online).toBe(true);
  });
});
