import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
// @ts-expect-error: the owner's Node script has no types
import { grantSql, mint, revokeSql } from "../scripts/coupons.mjs";
import { getUser } from "../src/db";
import { FREE_CALLS_PER_DAY, redeem, REDEEM_FAILURE_LIMIT, resetsIn } from "../src/plans";
import { connectTv, createUser, fetchRelay, getAccessToken, mcp, ORIGIN, pairTv, postForm } from "./helpers";

type TestUser = Awaited<ReturnType<typeof createUser>>;

const DAY = 86_400_000;
const WRONG = "PRO-BBBB-BBBB-BBBB";

/** A coupon made by the owner script's own logic and SQL; returns its code. */
async function coupon(opts: Record<string, string> = {}): Promise<string> {
  const { codes, sql } = (await mint({ days: "30", ...opts })) as { codes: string[]; sql: string };
  await env.DB.prepare(sql).run();
  return codes[0]!;
}
const lastCoupon = () => env.DB.prepare("SELECT * FROM coupons ORDER BY rowid DESC LIMIT 1").first<Record<string, unknown>>();

const proUntil = async (user: TestUser) => (await getUser(env.DB, user.id))!.pro_until;
const setPro = (user: TestUser, until: number | null) => env.DB.prepare("UPDATE users SET pro_until = ? WHERE id = ?").bind(until, user.id).run();
const days = (until: number | null) => Math.round(((until ?? 0) - Date.now()) / DAY);

const setCalls = (user: TestUser, count: number, startedAgo = 0) =>
  env.DB.prepare("INSERT OR REPLACE INTO rate_limits (key, window_start, count) VALUES (?, ?, ?)").bind(`calls:${user.id}`, Date.now() - startedAgo, count).run();
const calls = async (user: TestUser) =>
  (await env.DB.prepare("SELECT count FROM rate_limits WHERE key = ?").bind(`calls:${user.id}`).first<number>("count")) ?? 0;

const home = async (user: TestUser) => (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
const post = (user: TestUser, code: string, headers = {}) => postForm("/plan/redeem", { code }, { Cookie: user.cookie, ...headers });

/** A user with an online TV; `call` runs a tool, `forwarded` = calls the TV got. */
async function setup() {
  const user = await createUser();
  const fake = await connectTv(await pairTv(user), { handler: (m) => ({ jsonrpc: "2.0", id: m.id, result: { content: [] } }) });
  const { access_token } = await getAccessToken(user);
  return {
    user,
    call: async (name = "info", args = {}) => (await (await mcp(access_token, "tools/call", { name, arguments: args })).json()) as any,
    forwarded: () => fake.received.filter((m) => m.type === "rpc").length,
    instructions: async () => ((await (await mcp(access_token, "initialize", {})).json()) as any).result.instructions as string,
  };
}

describe("the Free limit", () => {
  it("refuses the call after the last one, without forwarding it", async () => {
    const { user, call, forwarded, instructions } = await setup();
    await setCalls(user, FREE_CALLS_PER_DAY - 1, 19.5 * 3600_000);
    expect((await call()).result.isError).toBeUndefined();
    const { result } = await call();
    expect(result).toMatchObject({ isError: true, structuredContent: { error: { code: "plan-limit", retryable: false, committed: false, details: { limit: 100 } } } });
    expect(result.content[0].text).toContain("Resets in 5 h. Do not retry");
    expect(result.content[0].text).toContain(`${ORIGIN}/#plan`);
    expect(forwarded()).toBe(1);
    expect(await calls(user)).toBe(FREE_CALLS_PER_DAY);
    expect(await instructions()).toContain("plan-limit");
  });

  it("counts only calls sent on to a TV; list_tvs works at the limit", async () => {
    const { user, call } = await setup();
    await call("list_tvs");
    await call("no_such_tool");
    await call("info", { tv: "kitchen" });
    expect(await calls(user)).toBe(0);
    await call();
    expect(await calls(user)).toBe(1);
    await setCalls(user, FREE_CALLS_PER_DAY);
    expect((await call("list_tvs")).result.structuredContent.tvs).toHaveLength(1);
  });

  it("resets 24 h after the first call", async () => {
    const { user, call } = await setup();
    await setCalls(user, FREE_CALLS_PER_DAY, DAY - 60_000);
    expect((await call()).result.isError).toBe(true);
    await setCalls(user, FREE_CALLS_PER_DAY, DAY);
    expect((await call()).result.isError).toBeUndefined();
    expect(await calls(user)).toBe(1);
  });

  it("does not apply to Pro, whose calls are not counted; expired Pro is Free", async () => {
    const { user, call } = await setup();
    await setCalls(user, FREE_CALLS_PER_DAY);
    await setPro(user, Date.now() + DAY);
    expect((await call()).result.isError).toBeUndefined();
    expect(await calls(user)).toBe(FREE_CALLS_PER_DAY);
    await setPro(user, Date.now() - 1);
    expect((await call()).result.structuredContent.error.code).toBe("plan-limit");
  });

  it("says when it resets, rounded up", () => {
    const at = (min: number) => resetsIn(Date.now() + min * 60_000);
    expect([at(24 * 60), at(61), at(60), at(0.5), at(-1)]).toEqual(["24 h", "2 h", "60 min", "1 min", "1 min"]);
  });
});

describe("redeem", () => {
  it("adds the coupon's days once per user", async () => {
    const user = await createUser();
    const code = await coupon({ uses: "5" });
    const until = await redeem(env.DB, user.id, code);
    expect(days(until)).toBe(30);
    expect(await proUntil(user)).toBe(until);
    expect(await redeem(env.DB, user.id, code)).toBeNull();
    expect(await proUntil(user)).toBe(until);
    expect(days(await redeem(env.DB, (await createUser()).id, code))).toBe(30);
  });

  it("reads codes in any case, without dashes, spaces or the prefix", async () => {
    const code = await coupon({ uses: "9" });
    const bare = code.replaceAll("-", "").slice(3);
    for (const typed of [code.toLowerCase(), ` ${code.replaceAll("-", " ")} `, bare, `pro${bare}`]) {
      expect(await redeem(env.DB, (await createUser()).id, typed)).not.toBeNull();
    }
  });

  it("stacks on remaining time, and starts now when Pro has expired", async () => {
    const user = await createUser();
    const end = Date.now() + 10 * DAY;
    await setPro(user, end);
    expect(await redeem(env.DB, user.id, await coupon())).toBe(end + 30 * DAY);
    await setPro(user, Date.now() - 100 * DAY);
    expect(days(await redeem(env.DB, user.id, await coupon()))).toBe(30);
  });

  it("refuses used up, revoked, expired and unknown codes", async () => {
    const usedUp = await coupon();
    await redeem(env.DB, (await createUser()).id, usedUp);
    const revoked = await coupon();
    await env.DB.prepare(revokeSql((await lastCoupon())!.id)).run();
    const expired = await coupon({ "redeem-by": "2999-01-01" });
    await env.DB.prepare("UPDATE coupons SET redeem_by = ? WHERE id = ?").bind(Date.now() - 1, (await lastCoupon())!.id).run();
    const user = await createUser();
    for (const code of [usedUp, revoked, expired, WRONG, "", "PRO", null]) expect(await redeem(env.DB, user.id, code)).toBeNull();
    expect(await proUntil(user)).toBeNull();
  });

  it("gives the last use to one of several users at the same moment", async () => {
    const users = await Promise.all(Array.from({ length: 8 }, () => createUser()));
    const code = await coupon({ uses: "2" });
    const results = await Promise.all(users.map((u) => redeem(env.DB, u.id, code)));
    expect(results.filter((r) => r !== null)).toHaveLength(2);
    expect((await Promise.all(users.map(proUntil))).filter((p) => p !== null)).toHaveLength(2);
  });

  it("gives one user one use of a code sent twice at the same moment", async () => {
    const user = await createUser();
    const code = await coupon({ uses: "5" });
    const results = await Promise.all([1, 2, 3].map(() => redeem(env.DB, user.id, code)));
    expect(results.filter((r) => r !== null)).toHaveLength(1);
    expect(days(await proUntil(user))).toBe(30);
  });
});

describe("account page", () => {
  it("shows the plan", async () => {
    const user = await createUser();
    expect(await home(user)).toContain("Free: 0 of 100 relay calls today<");
    await setCalls(user, 37, 60_000);
    expect(await home(user)).toContain("Free: 37 of 100 relay calls today, resets in 24 h");
    await setPro(user, Date.UTC(2046, 11, 12));
    expect(await home(user)).toContain("Pro until 12 Dec 2046");
    await env.DB.prepare(grantSql(user.id, "lifetime")).run();
    expect(await home(user)).toContain("Pro for life");
  });

  it("redeems a code and goes back home; a bad one changes nothing", async () => {
    const user = await createUser();
    const bad = await post(user, WRONG);
    expect(bad.status).toBe(400);
    expect(await bad.text()).toContain("Not redeemed");
    const res = await post(user, await coupon());
    expect(res.status).toBe(303);
    expect(res.headers.get("Location")).toBe("/");
    expect(await home(user)).toContain("Pro until");
  });

  it("limits wrong codes per user, with the same answer", async () => {
    const user = await createUser();
    const code = await coupon();
    const answers = new Set<string>();
    for (let i = 0; i < REDEEM_FAILURE_LIMIT.count; i++) answers.add(await (await post(user, WRONG)).text());
    answers.add(await (await post(user, code)).text());
    expect(answers.size).toBe(1);
    expect(await proUntil(user)).toBeNull();
    expect((await post(await createUser(), code)).status).toBe(303);
  });

  it("refuses cross-site and signed-out requests", async () => {
    const user = await createUser();
    const code = await coupon();
    expect((await post(user, code, { Origin: "https://evil.example" })).status).toBe(403);
    expect((await postForm("/plan/redeem", { code })).status).toBe(401);
    expect(await proUntil(user)).toBeNull();
  });

  it("deletes an account that redeemed; its use still counts", async () => {
    const user = await createUser();
    const code = await coupon();
    await post(user, code);
    expect((await postForm("/account/delete", {}, { Cookie: user.cookie })).status).toBe(200);
    expect(await getUser(env.DB, user.id)).toBeNull();
    const { id } = (await lastCoupon())!;
    expect(await env.DB.prepare("SELECT user_id FROM coupon_redemptions WHERE coupon_id = ?").bind(id).all()).toMatchObject({ results: [{ user_id: null }] });
    expect(await redeem(env.DB, (await createUser()).id, code)).toBeNull();
  });
});

describe("scripts/coupons.mjs", () => {
  it("mints distinct codes with the given terms, and stores no code", async () => {
    const label = "it's '); DROP TABLE users;--";
    const { codes, sql } = await mint({ days: "lifetime", uses: "3", count: "5", "redeem-by": "2999-12-31", label });
    expect(new Set(codes).size).toBe(5);
    for (const code of codes) {
      expect(code).toMatch(/^PRO(-[BCDFGHJKLMNPQRSTVWXZ]{4}){3}$/);
      expect(sql).not.toContain(code.slice(4));
    }
    await env.DB.prepare(sql).run();
    expect(await lastCoupon()).toMatchObject({ label, days: 36500, max_uses: 3, redeem_by: Date.parse("2999-12-31T23:59:59.999Z"), revoked_at: null });
  });

  it("refuses bad values", async () => {
    const bad = [{}, { days: "0" }, { days: "1.5" }, { days: "1; DROP" }, { days: "1", uses: "-1" }, { days: "1", count: "101" }, { days: "1", label: "a\nb" }];
    const badDates = ["2999-02-31", "2020-01-01", "tomorrow"].map((d) => ({ days: "1", "redeem-by": d }));
    for (const opts of [...bad, ...badDates]) await expect(mint(opts), JSON.stringify(opts)).rejects.toThrow();
    expect(() => revokeSql("cpn_x' OR 1=1")).toThrow();
    expect(() => grantSql("usr_a'b", "1")).toThrow();
    expect(() => grantSql("usr_a", "forever")).toThrow();
  });

  it("grants like a coupon: after the current end", async () => {
    const user = await createUser();
    await env.DB.prepare(grantSql(user.id, "10")).run();
    await env.DB.prepare(grantSql(user.id, "5")).run();
    expect(days(await proUntil(user))).toBe(15);
  });
});
