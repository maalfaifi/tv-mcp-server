import { createExecutionContext, createScheduledController } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
// @ts-expect-error: the owner's Node script has no types
import { mint } from "../scripts/coupons.mjs";
// @ts-expect-error: the owner's Node script has no types
import { planBody, planName, relayOrigin, setUp } from "../scripts/paypal-setup.mjs";
import { getUser } from "../src/db";
import type { Env } from "../src/env";
import worker from "../src/index";
import { BRAND, PRO_PRICE, SALES, YEARLY_SAVING } from "../src/pages/brand";
import { PayPalError } from "../src/paypal";
import { isPro } from "../src/plans";
import { paidUntil, salesOpen } from "../src/subscriptions";
import { createUser, fetchRelay, ORIGIN, postForm } from "./helpers";

type TestUser = Awaited<ReturnType<typeof createUser>>;

const DAY = 86_400_000;
const SANDBOX = {
  PAYPAL_ENV: "sandbox",
  PAYPAL_PLAN_MONTHLY: "P-MONTHLY",
  PAYPAL_PLAN_YEARLY: "P-YEARLY",
  PAYPAL_CLIENT_ID: "client",
  PAYPAL_CLIENT_SECRET: "s3cret",
  PAYPAL_WEBHOOK_ID: "WH1",
};
const LIVE = { ...SANDBOX, PAYPAL_ENV: "live" };

// ---- A fake PayPal behind `fetch` ----

interface Remote {
  plan_id: string;
  custom_id: string;
  status: string;
  billing_info?: { last_payment?: { time: string }; next_billing_time?: string };
}
let remotes: Map<string, Remote>;
let requests: { method: string; url: string; headers: Headers; body: string }[];
/** Answers instead of the fake: a status, or "down" for no connection. Keyed by a part of the URL. */
let broken: Record<string, number | "down">;
let approveUrl: string;
let signed: boolean;
let logged: string[];

beforeEach(() => {
  remotes = new Map();
  requests = [];
  broken = {};
  approveUrl = "https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=BA-1";
  signed = true;
  logged = [];
  vi.spyOn(console, "error").mockImplementation((line) => void logged.push(String(line)));
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    const method = init?.method ?? "GET";
    requests.push({ method, url, headers: new Headers(init?.headers), body: String(init?.body ?? "") });
    const fault = Object.entries(broken).find(([part]) => url.includes(part))?.[1];
    if (fault === "down") throw new TypeError("network");
    if (fault) return Response.json({ name: "FAULT", debug_id: "d1", message: "client s3cret" }, { status: fault });
    const path = new URL(url).pathname;
    if (path === "/v1/oauth2/token") return Response.json({ access_token: "tok", expires_in: 32400 });
    if (path === "/v1/notifications/verify-webhook-signature") return Response.json({ verification_status: signed ? "SUCCESS" : "FAILURE" });
    if (path === "/v1/billing/subscriptions") {
      return Response.json({ id: "I-NEW", status: "APPROVAL_PENDING", links: [{ rel: "self", href: "x" }, { rel: "approve", href: approveUrl }] }, { status: 201 });
    }
    const [, id, cancel] = /^\/v1\/billing\/subscriptions\/([^/]+)(\/cancel)?$/.exec(path) ?? [];
    const remote = remotes.get(id ?? "");
    if (!remote) return Response.json({ name: "RESOURCE_NOT_FOUND" }, { status: 404 });
    if (!cancel) return Response.json({ id, ...remote });
    if (remote.status !== "ACTIVE" && remote.status !== "SUSPENDED") {
      return Response.json({ name: "UNPROCESSABLE_ENTITY", details: [{ issue: "SUBSCRIPTION_STATUS_INVALID" }] }, { status: 422 });
    }
    remote.status = "CANCELLED";
    return new Response(null, { status: 204 });
  });
});
afterEach(() => {
  vi.restoreAllMocks();
  SALES.supportEmail = SALES.refundRule = null;
});

const sent = (part: string) => requests.filter((r) => r.url.includes(part));
const iso = (t: number) => new Date(t).toISOString();

let ids = 0;
/** A subscription as PayPal has it. `paidAgo`: ms since the last payment; null = none yet. */
function remote(user: { id: string }, { paidAgo = 0 as number | null, ...fields }: Partial<Remote> & { paidAgo?: number | null } = {}): string {
  const id = `I-TEST${++ids}`;
  const billing_info = paidAgo === null ? {} : { last_payment: { time: iso(Date.now() - paidAgo) } };
  remotes.set(id, { plan_id: "P-MONTHLY", custom_id: user.id, status: "ACTIVE", billing_info, ...fields });
  return id;
}

// ---- The relay, with PayPal configured ----

const relay = (path: string, init: RequestInit = {}, config: object = SANDBOX) =>
  worker.fetch(new Request(ORIGIN + path, { redirect: "manual", ...init }) as Request<unknown, IncomingRequestCfProperties>, { ...env, ...config } as Env, createExecutionContext());

const get = (path: string, user?: TestUser, config?: object) => relay(path, { headers: user ? { Cookie: user.cookie } : {} }, config);
const post = (path: string, user: TestUser | null, fields: Record<string, string> = {}, config?: object, origin = ORIGIN) =>
  relay(path, { method: "POST", headers: { Origin: origin, ...(user ? { Cookie: user.cookie } : {}) }, body: new URLSearchParams(fields) }, config);

const SIGNATURE = { "PAYPAL-AUTH-ALGO": "SHA256withRSA", "PAYPAL-CERT-URL": "https://c", "PAYPAL-TRANSMISSION-ID": "t1", "PAYPAL-TRANSMISSION-SIG": "sig", "PAYPAL-TRANSMISSION-TIME": "2026-12-12T00:00:00Z" };
const webhookRaw = (body: string, headers: Record<string, string> = SIGNATURE, config?: object) => relay("/paypal/webhook", { method: "POST", headers, body }, config);
const webhook = (type: string, resource: object) => webhookRaw(JSON.stringify({ event_type: type, resource }));
const changed = (id: string) => webhook("BILLING.SUBSCRIPTION.UPDATED", { id });

const plan = async (user: TestUser, config?: object) => /<section id="plan">.*?<\/section>/s.exec(await (await get("/", user, config)).text())![0];
const stored = async (user: TestUser) => (await getUser(env.DB, user.id))!.subscriptions;
const pro = async (user: TestUser) => isPro((await getUser(env.DB, user.id))!);
/** A user with one stored subscription. */
async function subscriber(fields?: Parameters<typeof remote>[1]): Promise<{ user: TestUser; id: string }> {
  const user = await createUser();
  const id = remote(user, fields);
  expect((await changed(id)).status).toBe(200);
  return { user, id };
}
const setPaidUntil = (id: string, t: number) => env.DB.prepare("UPDATE subscriptions SET paid_until = ? WHERE id = ?").bind(t, id).run();

describe("not configured", () => {
  it("looks and works as without PayPal", async () => {
    const user = await createUser();
    const html = await (await fetchRelay("/", { headers: { Cookie: user.cookie } })).text();
    expect(html).toContain('action="/plan/redeem"');
    expect(html).not.toMatch(/plan\/subscribe|PayPal/);
    const pricing = await (await fetchRelay("/pricing")).text();
    expect(pricing).toContain(PRO_PRICE);
    expect(pricing).not.toMatch(/PayPal|\$/);
    expect((await postForm("/plan/subscribe", { plan: "yearly" }, { Cookie: user.cookie })).status).toBe(404);
    expect((await fetchRelay("/paypal/webhook", { method: "POST", headers: SIGNATURE, body: "{}" })).status).toBe(404);
    await worker.scheduled(createScheduledController(), env);
    expect((await postForm("/account/delete", {}, { Cookie: user.cookie })).status).toBe(200);
    expect(requests).toEqual([]);
  });

  it("needs every setting, and for live sales a support address and a refund rule", async () => {
    const open = (config: object) => salesOpen({ ...env, ...config } as Env);
    expect(open(SANDBOX)).toBe(true);
    for (const name of Object.keys(SANDBOX)) expect(open({ ...SANDBOX, [name]: "" }), name).toBe(false);
    expect(open({ ...SANDBOX, PAYPAL_ENV: "production" })).toBe(false);
    expect(open(LIVE)).toBe(false);
    SALES.supportEmail = "help@example.com";
    expect(open(LIVE)).toBe(false);
    SALES.refundRule = "Refund within 14 days.";
    expect(open(LIVE)).toBe(true);
    for (const p of ["/privacy", "/terms"]) expect(await (await get(p)).text()).toContain("help@example.com");
    expect(await (await get("/terms")).text()).toContain("Refund within 14 days.");
    expect(await plan(await createUser(), LIVE)).toContain("Refund within 14 days. Questions: help@example.com");
  });

  it("closed for sale, existing subscribers still see, renew and cancel", async () => {
    const { user, id } = await subscriber();
    expect((await post("/plan/subscribe", await createUser(), { plan: "yearly" }, LIVE)).status).toBe(404);
    expect(await plan(user, LIVE)).toContain('action="/plan/cancel"');
    expect((await webhookRaw(JSON.stringify({ event_type: "BILLING.SUBSCRIPTION.UPDATED", resource: { id } }), SIGNATURE, LIVE)).status).toBe(200);
    expect((await post("/plan/cancel", user, {}, LIVE)).status).toBe(303);
    expect((await stored(user))[0]!.status).toBe("CANCELLED");
  });
});

describe("offer", () => {
  it("shows yearly first, its saving, and how it renews", async () => {
    expect(YEARLY_SAVING).toBe(39);
    const html = await plan(await createUser());
    expect(html).toMatch(/value="yearly" checked.*\$29\/year.*Save 39%.*value="monthly">.*\$3\.99\/month/s);
    expect(html.match(/class="primary"/g)).toHaveLength(1);
    for (const s of ["You pay on PayPal", "until you cancel", 'action="/plan/redeem"']) expect(html).toContain(s);
    const pricing = await (await get("/pricing")).text();
    for (const s of ["$29/year", "$3.99/month", "39%"]) expect(pricing).toContain(s);
    expect(pricing).not.toContain(PRO_PRICE);
  });
});

describe("subscribe", () => {
  it("creates the subscription and sends the person to PayPal", async () => {
    const user = await createUser();
    const res = await post("/plan/subscribe", user, { plan: "yearly" });
    expect(res.status).toBe(303);
    expect(res.headers.get("Location")).toBe(approveUrl);
    const create = sent("/v1/billing/subscriptions")[0]!;
    expect(create.url).toBe("https://api-m.sandbox.paypal.com/v1/billing/subscriptions");
    expect(create.headers.get("PayPal-Request-Id")).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(create.body)).toEqual({
      plan_id: "P-YEARLY",
      custom_id: user.id,
      application_context: { brand_name: BRAND.name, shipping_preference: "NO_SHIPPING", user_action: "SUBSCRIBE_NOW", return_url: `${ORIGIN}/plan/return`, cancel_url: `${ORIGIN}/#plan` },
    });
    expect(await stored(user)).toEqual([]);
  });

  it("refuses other plans, other sites, signed-out people, a second subscription and Pro for life", async () => {
    const user = await createUser();
    for (const p of ["", "weekly", "toString", "P-MONTHLY"]) expect((await post("/plan/subscribe", user, { plan: p })).status).toBe(400);
    expect((await post("/plan/subscribe", user, { plan: "yearly" }, SANDBOX, "https://evil.example")).status).toBe(403);
    expect((await post("/plan/subscribe", null, { plan: "yearly" })).status).toBe(401);
    await env.DB.prepare("UPDATE users SET pro_until = ? WHERE id = ?").bind(Date.now() + 36_500 * DAY, user.id).run();
    expect((await post("/plan/subscribe", user, { plan: "yearly" })).status).toBe(409);
    expect(await plan(user)).not.toContain("/plan/subscribe");
    for (const status of ["ACTIVE", "SUSPENDED"]) {
      const { user: subscribed } = await subscriber({ status });
      expect((await post("/plan/subscribe", subscribed, { plan: "yearly" })).status).toBe(409);
      expect(await plan(subscribed)).not.toContain("/plan/subscribe");
    }
    expect(requests.filter((r) => r.url.endsWith("/v1/billing/subscriptions"))).toEqual([]);
  });

  it("follows only an approval link on PayPal's own site of the same environment", async () => {
    const bad = ["https://www.paypal.com/x", "http://www.sandbox.paypal.com/x", "https://www.sandbox.paypal.com.evil.example/", "https://www.sandbox.paypal.com:8443/", "nonsense"];
    for (approveUrl of bad) {
      const res = await post("/plan/subscribe", await createUser(), { plan: "monthly" });
      expect(res.status, approveUrl).toBe(503);
      expect(res.headers.get("Location")).toBeNull();
    }
  });

  it("stays calm when PayPal is down, and logs no secrets", async () => {
    for (const fault of [500, 401, "down"] as const) {
      broken = { "/v1/billing": fault };
      const res = await post("/plan/subscribe", await createUser(), { plan: "monthly" });
      expect(res.status).toBe(503);
      expect(await res.text()).toContain("Nothing was charged");
    }
    expect(logged.join("\n")).toContain("POST /v1/billing/subscriptions: HTTP 500 FAULT d1");
    expect(logged.join("\n")).not.toMatch(/s3cret|usr_/);
  });

  it("is limited per user", async () => {
    const user = await createUser();
    await env.DB.prepare("INSERT INTO rate_limits (key, window_start, count) VALUES (?, ?, 20)").bind(`paypal:${user.id}`, Date.now()).run();
    expect((await post("/plan/subscribe", user, { plan: "yearly" })).status).toBe(429);
  });
});

describe("return from PayPal", () => {
  const back = (user: TestUser | undefined, id: string) => get(`/plan/return?subscription_id=${id}&ba_token=BA-1&token=1`, user);

  it("stores the subscription and shows Pro", async () => {
    const user = await createUser();
    const res = await back(user, remote(user, { plan_id: "P-YEARLY" }));
    expect(res.status).toBe(303);
    expect(res.headers.get("Location")).toBe("/#plan");
    expect(await stored(user)).toMatchObject([{ plan: "yearly", status: "ACTIVE" }]);
    expect(await plan(user)).toMatch(/<strong>Pro<\/strong>.*Yearly subscription, renews on/s);
  });

  it("refuses another user's subscription, bad ids and signed-out people", async () => {
    const [user, other] = [await createUser(), await createUser()];
    const id = remote(other);
    expect((await back(user, id)).status).toBe(404);
    expect((await back(undefined, id)).status).toBe(401);
    expect([await stored(user), await stored(other)]).toEqual([[], []]);
    expect((await back(user, "I-UNKNOWN")).status).toBe(404);
    const before = requests.length;
    for (const bad of ["", "../plans", "I-a%2Fcancel", "I-" + "A".repeat(60)]) expect((await back(user, bad)).status).toBe(400);
    expect(requests.length).toBe(before);
  });

  it("gives no Pro before approval or payment, and says so", async () => {
    const user = await createUser();
    for (const status of ["APPROVAL_PENDING", "APPROVED"]) expect(await (await back(user, remote(user, { status, paidAgo: null }))).text()).toContain("Almost done");
    expect(await stored(user)).toEqual([]);
    await back(user, remote(user, { paidAgo: null }));
    expect(await stored(user)).toMatchObject([{ status: "ACTIVE", paid_until: null }]);
    expect(await pro(user)).toBe(false);
    expect(await plan(user)).toContain("still confirming your payment");
  });

  it("stays calm when PayPal is down", async () => {
    const user = await createUser();
    broken = { "/v1/billing": "down" };
    const res = await back(user, remote(user));
    expect(res.status).toBe(503);
    expect(await res.text()).toContain("Your plan updates by itself");
  });
});

describe("webhook", () => {
  it("passes the exact message to PayPal's check", async () => {
    const { id } = await subscriber();
    const body = `{ "event_type":"PAYMENT.SALE.COMPLETED",  "resource": {"billing_agreement_id":"${id}", "n": 1.00, "t": "caf\\u00e9 é"} }`;
    expect((await webhookRaw(body)).status).toBe(200);
    const check = sent("verify-webhook-signature").at(-1)!.body;
    expect(check.endsWith(`,"webhook_event":${body}}`)).toBe(true);
    expect(JSON.parse(check)).toMatchObject({ webhook_id: "WH1", auth_algo: "SHA256withRSA", cert_url: "https://c", transmission_id: "t1", transmission_sig: "sig", transmission_time: "2026-12-12T00:00:00Z" });
  });

  it("refuses unsigned, malformed and oversized messages without looking anything up", async () => {
    const user = await createUser();
    const body = JSON.stringify({ event_type: "BILLING.SUBSCRIPTION.ACTIVATED", resource: { id: remote(user) } });
    expect((await webhookRaw(body, {})).status).toBe(400);
    expect((await webhookRaw(`{},"webhook_id":"x"`)).status).toBe(400);
    expect((await webhookRaw(`"${"x".repeat(70_000)}"`)).status).toBe(413);
    expect(requests).toEqual([]);
    signed = false;
    expect((await webhookRaw(body)).status).toBe(400);
    broken = { "verify-webhook": 422 };
    expect((await webhookRaw(body)).status).toBe(400);
    expect(sent("/v1/billing")).toEqual([]);
    expect(await stored(user)).toEqual([]);
  });

  it("asks PayPal to send it again when PayPal is down", async () => {
    const user = await createUser();
    const id = remote(user);
    for (const part of ["verify-webhook", "/v1/billing"]) {
      broken = { [part]: "down" };
      expect((await changed(id)).status).toBe(503);
    }
    broken = {};
    expect((await changed(id)).status).toBe(200);
    expect(await pro(user)).toBe(true);
  });

  it("ignores other events, unknown subscriptions and foreign plans", async () => {
    const user = await createUser();
    expect((await webhook("CUSTOMER.DISPUTE.CREATED", { id: remote(user) })).status).toBe(200);
    expect((await webhook("PAYMENT.SALE.COMPLETED", { id: "SALE1" })).status).toBe(200);
    expect(sent("/v1/billing")).toEqual([]);
    expect((await changed("I-UNKNOWN")).status).toBe(200);
    expect((await changed(remote(user, { plan_id: "P-OTHER" }))).status).toBe(200);
    expect((await changed(remote({ id: "invoice 7" }))).status).toBe(200);
    expect(await stored(user)).toEqual([]);
  });

  it("gives the same result for repeated and late messages", async () => {
    const { user, id } = await subscriber();
    const first = await stored(user);
    await webhook("PAYMENT.SALE.COMPLETED", { billing_agreement_id: id });
    await changed(id);
    expect(await stored(user)).toEqual(first);
    remotes.get(id)!.status = "CANCELLED";
    await webhook("BILLING.SUBSCRIPTION.ACTIVATED", { id }); // late: PayPal's current state counts, not the event's
    expect(await stored(user)).toEqual([{ ...first[0], status: "CANCELLED" }]);
    // An answer read before the cancellation and stored after it changes nothing either.
    remotes.set(id, { ...remotes.get(id)!, status: "ACTIVE", billing_info: { last_payment: { time: iso(Date.now() - 60 * DAY) } } });
    await changed(id);
    expect(await stored(user)).toEqual([{ ...first[0], status: "CANCELLED" }]);
  });

  it("keeps a stored subscription ours after its PayPal plan was replaced", async () => {
    const { user, id } = await subscriber({ paidAgo: 40 * DAY });
    expect(await pro(user)).toBe(false);
    Object.assign(remotes.get(id)!, { plan_id: "P-OLDPRICE", billing_info: { last_payment: { time: iso(Date.now()) } } });
    await changed(id);
    expect(await pro(user)).toBe(true);
  });
});

describe("paid time", () => {
  it("is one calendar month or year", () => {
    const until = (from: string, p: "monthly" | "yearly") => iso(paidUntil(Date.parse(from), p)).slice(0, 16);
    expect(until("2027-01-31T10:20:00Z", "monthly")).toBe("2027-02-28T10:20");
    expect(until("2028-01-31T10:20:00Z", "monthly")).toBe("2028-02-29T10:20");
    expect(until("2027-03-31T00:00:00Z", "monthly")).toBe("2027-04-30T00:00");
    expect(until("2026-12-12T23:59:00Z", "monthly")).toBe("2027-01-12T23:59");
    expect(until("2028-02-29T10:20:00Z", "yearly")).toBe("2029-02-28T10:20");
    expect(until("2026-12-12T10:20:00Z", "yearly")).toBe("2027-12-12T10:20");
  });

  it("does not grow when a renewal fails, whatever the next billing date says", async () => {
    const { user, id } = await subscriber({ paidAgo: 40 * DAY });
    const before = await stored(user);
    remotes.get(id)!.billing_info!.next_billing_time = iso(Date.now() + 20 * DAY);
    await webhook("BILLING.SUBSCRIPTION.PAYMENT.FAILED", { id });
    expect(await stored(user)).toEqual(before);
    expect(await pro(user)).toBe(false);
    expect(await plan(user)).toContain("your renewal is not paid");
  });

  it("has 3 days' grace, only while active", async () => {
    const { user, id } = await subscriber();
    await setPaidUntil(id, Date.now() - 2 * DAY);
    expect(await pro(user)).toBe(true);
    expect(await plan(user)).toContain("still confirming your renewal");
    await setPaidUntil(id, Date.now() - 3 * DAY - 1000);
    expect(await pro(user)).toBe(false);
    for (const status of ["SUSPENDED", "CANCELLED", "EXPIRED"]) {
      const { user: other, id: otherId } = await subscriber({ status });
      expect(await pro(other), status).toBe(true);
      await setPaidUntil(otherId, Date.now() - 1000);
      expect(await pro(other), status).toBe(false);
    }
  });

  it("is checked again daily once it is over, in case a webhook was missed", async () => {
    const { user, id } = await subscriber();
    await setPaidUntil(id, Date.now() - 4 * DAY);
    requests = [];
    const daily = () => worker.scheduled(createScheduledController(), { ...env, ...SANDBOX } as Env);
    broken = { "/v1/billing": 500 };
    await daily();
    expect(await pro(user)).toBe(false);
    broken = {};
    await daily();
    expect(await pro(user)).toBe(true);
  });
});

describe("cancel", () => {
  it("keeps the paid time and says it will not renew", async () => {
    const { user, id } = await subscriber();
    const { paid_until } = (await stored(user))[0]!;
    expect((await post("/plan/cancel", user, {}, SANDBOX, "https://evil.example")).status).toBe(403);
    expect((await post("/plan/cancel", null)).status).toBe(401);
    expect(remotes.get(id)!.status).toBe("ACTIVE");
    expect((await post("/plan/cancel", user)).status).toBe(303);
    expect(await stored(user)).toMatchObject([{ status: "CANCELLED", paid_until }]);
    const html = await plan(user);
    expect(html).toMatch(/Pro until \d+ \w+ \d+, will not renew/);
    expect(html).not.toContain("/plan/cancel");
    expect(html).toContain("is charged today and does not add to that time");
  });

  it("works when it was already cancelled on PayPal, and reports an outage", async () => {
    const { user, id } = await subscriber();
    broken = { "/cancel": 500 };
    const res = await post("/plan/cancel", user);
    expect(res.status).toBe(503);
    expect(await res.text()).toContain("Not confirmed");
    broken = { "/cancel": 422 }; // refused although still active
    expect((await post("/plan/cancel", user)).status).toBe(503);
    broken = {};
    remotes.get(id)!.status = "CANCELLED";
    expect((await post("/plan/cancel", user)).status).toBe(303);
    expect((await stored(user))[0]!.status).toBe("CANCELLED");
  });
});

describe("coupons with a subscription", () => {
  const coupon = async () => {
    const { codes, sql } = (await mint({ days: "60" })) as { codes: string[]; sql: string };
    await env.DB.prepare(sql).run();
    return codes[0]!;
  };

  it("refuses a code while the subscription covers the user, without using it up", async () => {
    const { user, id } = await subscriber();
    const code = await coupon();
    for (const status of ["ACTIVE", "CANCELLED"]) {
      remotes.get(id)!.status = status;
      await changed(id);
      const res = await post("/plan/redeem", user, { code });
      expect(res.status).toBe(409);
      expect(await res.text()).toContain("The code was not used");
      expect(await plan(user)).not.toContain("/plan/redeem");
    }
    await setPaidUntil(id, Date.now() - 1000);
    expect((await post("/plan/redeem", user, { code })).status).toBe(303);
    expect(await pro(user)).toBe(true);
  });

  it("gives Pro until the later of the two", async () => {
    const user = await createUser();
    await post("/plan/redeem", user, { code: await coupon() });
    const id = remote(user);
    await changed(id);
    await setPaidUntil(id, Date.now() - 30 * DAY);
    expect(await pro(user)).toBe(true);
    await env.DB.prepare("UPDATE users SET pro_until = 1 WHERE id = ?").bind(user.id).run();
    expect(await pro(user)).toBe(false);
    await setPaidUntil(id, Date.now() + DAY);
    expect(await pro(user)).toBe(true);
  });
});

describe("deleting the account", () => {
  it("cancels the subscription first", async () => {
    const { user, id } = await subscriber();
    expect((await post("/account/delete", user)).status).toBe(200);
    expect(remotes.get(id)!.status).toBe("CANCELLED");
    expect(await getUser(env.DB, user.id)).toBeNull();
    expect(await env.DB.prepare("SELECT 1 FROM subscriptions WHERE id = ?").bind(id).first()).toBeNull();
  });

  it("deletes nothing when PayPal does not confirm", async () => {
    const { user } = await subscriber();
    broken = { "/cancel": "down" };
    const res = await post("/account/delete", user);
    expect(res.status).toBe(503);
    expect(await res.text()).toContain("nothing was deleted");
    expect(await stored(user)).toMatchObject([{ status: "ACTIVE" }]);
    expect((await get("/", user)).status).toBe(200);
  });

  it("cancels a subscription that becomes active afterwards, and logs it for a refund", async () => {
    const id = remote({ id: "usr_gone" });
    broken = { "/cancel": 500 };
    expect((await changed(id)).status).toBe(503);
    broken = {};
    expect((await changed(id)).status).toBe(200);
    expect(remotes.get(id)!.status).toBe("CANCELLED");
    expect(logged.at(-1)).toContain(`"subscription":"${id}"`);
    expect((await changed(id)).status).toBe(200);
    expect(sent("/cancel")).toHaveLength(2);
  });
});

describe("scripts/paypal-setup.mjs", () => {
  it("creates everything once, with endless plans at the prices of brand.ts", async () => {
    const made: Record<string, any[]> = { products: [], plans: [], webhooks: [] };
    const api = async (method: string, path: string, body?: any) => {
      const kind = /products|plans|webhooks/.exec(path)![0];
      if (method === "POST") {
        const item = { status: "ACTIVE", ...body, id: body.id ?? `${kind}${made[kind]!.length}` };
        made[kind]!.push(item);
        return item;
      }
      if (kind !== "products") return { [kind]: made[kind] };
      if (!made.products!.length) throw new PayPalError("none", 404);
      return made.products![0];
    };
    const first = await setUp(api, "https://relay.example");
    expect(first).toEqual({ PAYPAL_PLAN_MONTHLY: "plans1", PAYPAL_PLAN_YEARLY: "plans0", PAYPAL_WEBHOOK_ID: "webhooks0" });
    expect(await setUp(api, "https://relay.example")).toEqual(first);
    expect([made.products!.length, made.plans!.length, made.webhooks!.length]).toEqual([1, 2, 1]);
    expect(made.webhooks![0].url).toBe("https://relay.example/paypal/webhook");
    expect(await setUp(api, null)).not.toHaveProperty("PAYPAL_WEBHOOK_ID");
  });

  it("describes the plans, and takes only a public https address", () => {
    expect(planName("monthly")).toContain("$3.99");
    expect(planBody("yearly").billing_cycles).toMatchObject([{ frequency: { interval_unit: "YEAR" }, total_cycles: 0, pricing_scheme: { fixed_price: { value: "29.00", currency_code: "USD" } } }]);
    expect(relayOrigin("https://relay.example/x")).toBe("https://relay.example");
    for (const bad of ["http://relay.example", "https://localhost:8787", "relay"]) expect(() => relayOrigin(bad)).toThrow();
  });
});
