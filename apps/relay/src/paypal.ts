// PayPal REST client: the only module that knows PayPal's addresses and message shapes. What a subscription means for
// the user is in subscriptions.ts. Also run by scripts/paypal-setup.mjs in Node, hence the `.ts` import.
import type { Env } from "./env";
import { now } from "./util.ts";

const ENVIRONMENTS = {
  sandbox: { api: "https://api-m.sandbox.paypal.com", site: "https://www.sandbox.paypal.com" },
  live: { api: "https://api-m.paypal.com", site: "https://www.paypal.com" },
};
const TIMEOUT_MS = 10_000;

type Config = Pick<Env, "PAYPAL_ENV" | "PAYPAL_CLIENT_ID" | "PAYPAL_CLIENT_SECRET" | "PAYPAL_WEBHOOK_ID">;

/** Any failure to get an answer we can use. The message is safe to log: no secrets, no personal data. */
export class PayPalError extends Error {
  /** PayPal's HTTP status; 0 = no usable answer (not configured, network, timeout). */
  status: number;
  constructor(message: string, status = 0) {
    super(`PayPal: ${message}`);
    this.status = status;
  }
}

function account(env: Config) {
  const { PAYPAL_ENV: name, PAYPAL_CLIENT_ID: id, PAYPAL_CLIENT_SECRET: secret } = env;
  return (name === "sandbox" || name === "live") && id && secret ? { ...ENVIRONMENTS[name], id, secret } : null;
}

export const paypalConfigured = (env: Config): boolean => account(env) !== null;

/** One request and its JSON answer (null when empty). `what` names it in errors. */
async function exchange(what: string, url: string, init: RequestInit): Promise<unknown> {
  let status = 0;
  let text: string;
  try {
    const res = await fetch(url, { ...init, redirect: "manual", signal: AbortSignal.timeout(TIMEOUT_MS) });
    status = res.status;
    text = await res.text();
  } catch (e) {
    throw new PayPalError(`${what}: ${e instanceof Error ? e.name : "failed"}`);
  }
  let body: any = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    if (status < 300) throw new PayPalError(`${what}: not JSON`);
  }
  if (status >= 200 && status < 300) return body;
  // Codes only: PayPal's descriptions may repeat what was sent.
  const codes = [body?.name, body?.details?.[0]?.issue, body?.debug_id].filter((c) => /^\w{1,80}$/.test(String(c ?? "")));
  throw new PayPalError([`${what}: HTTP ${status}`, ...codes].join(" "), status);
}

let token: { key: string; value: string; until: number } | null = null;

async function accessToken(api: string, id: string, secret: string): Promise<string> {
  const key = `${api} ${id}`;
  if (token?.key === key && token.until > now()) return token.value;
  const body = (await exchange("token", `${api}/v1/oauth2/token`, {
    method: "POST",
    headers: { Authorization: `Basic ${btoa(`${id}:${secret}`)}`, "Content-Type": "application/x-www-form-urlencoded" },
    body: "grant_type=client_credentials",
  })) as { access_token?: unknown; expires_in?: unknown } | null;
  if (typeof body?.access_token !== "string") throw new PayPalError("token: none in the answer");
  token = { key, value: body.access_token, until: now() + (Number(body.expires_in) || 0) * 1000 - 60_000 };
  return token.value;
}

/** An authorized API call. `body`: an object, or JSON text to send as it is. */
export async function paypalApi(env: Config, method: string, path: string, body?: object | string, headers: Record<string, string> = {}): Promise<any> {
  const to = account(env);
  if (!to) throw new PayPalError("not configured");
  const authorization = `Bearer ${await accessToken(to.api, to.id, to.secret)}`;
  try {
    return await exchange(`${method} ${path.replace(/I-\w+/, "{id}")}`, to.api + path, {
      method,
      headers: { ...headers, Authorization: authorization, ...(body ? { "Content-Type": "application/json" } : {}) },
      body: typeof body === "object" ? JSON.stringify(body) : body,
    });
  } catch (e) {
    if (e instanceof PayPalError && e.status === 401) token = null; // revoked early: the next call gets a new one
    throw e;
  }
}

export interface PayPalSubscription {
  planId: string;
  /** What we sent as custom_id: the user id. */
  customId: string;
  status: string;
  /** Epoch ms; null = no payment yet. */
  lastPaymentAt: number | null;
}

export const isSubscriptionId = (v: unknown): v is string => typeof v === "string" && /^I-[A-Z0-9]{1,48}$/.test(v);

/** Null = PayPal does not know the id. */
export async function getSubscription(env: Config, id: string): Promise<PayPalSubscription | null> {
  let s: any;
  try {
    s = await paypalApi(env, "GET", `/v1/billing/subscriptions/${id}`);
  } catch (e) {
    if (e instanceof PayPalError && e.status === 404) return null;
    throw e;
  }
  const paidAt = Date.parse(s?.billing_info?.last_payment?.time);
  return {
    planId: String(s?.plan_id ?? ""),
    customId: String(s?.custom_id ?? ""),
    status: String(s?.status ?? ""),
    lastPaymentAt: Number.isNaN(paidAt) ? null : paidAt,
  };
}

/** Creates a subscription for the person to approve; returns PayPal's page for that, checked to be PayPal's. */
export async function createSubscription(env: Config, s: { planId: string; customId: string; brand: string; returnUrl: string; cancelUrl: string }): Promise<string> {
  const created = await paypalApi(
    env,
    "POST",
    "/v1/billing/subscriptions",
    {
      plan_id: s.planId,
      custom_id: s.customId,
      application_context: {
        brand_name: s.brand,
        shipping_preference: "NO_SHIPPING",
        user_action: "SUBSCRIBE_NOW",
        return_url: s.returnUrl,
        cancel_url: s.cancelUrl,
      },
    },
    { "PayPal-Request-Id": crypto.randomUUID() },
  );
  const links: unknown = created?.links;
  const href = Array.isArray(links) ? links.find((l) => l?.rel === "approve")?.href : null;
  const url = typeof href === "string" && URL.canParse(href) ? new URL(href) : null;
  if (url?.origin !== account(env)!.site) throw new PayPalError("create subscription: no approval link on PayPal's site");
  return url.href;
}

/** False = PayPal refuses because the subscription is not active (for example, already cancelled). */
export async function cancelSubscription(env: Config, id: string): Promise<boolean> {
  try {
    await paypalApi(env, "POST", `/v1/billing/subscriptions/${id}/cancel`, { reason: "Cancelled on our site" });
    return true;
  } catch (e) {
    if (e instanceof PayPalError && e.status === 422) return false;
    throw e;
  }
}

const SIGNATURE_FIELDS = ["auth_algo", "cert_url", "transmission_id", "transmission_sig", "transmission_time"];

/** Asks PayPal whether it signed this webhook message. `event` = the message exactly as received, already valid JSON. */
export async function webhookVerified(env: Config, headers: Headers, event: string): Promise<boolean> {
  const fields: Record<string, string | undefined> = { webhook_id: env.PAYPAL_WEBHOOK_ID };
  for (const name of SIGNATURE_FIELDS) {
    const value = headers.get(`PAYPAL-${name.replace("_", "-")}`);
    if (!value) return false;
    fields[name] = value;
  }
  try {
    // Spliced in, not parsed and written again: the signature covers the exact bytes.
    const body = `${JSON.stringify(fields).slice(0, -1)},"webhook_event":${event}}`;
    return (await paypalApi(env, "POST", "/v1/notifications/verify-webhook-signature", body))?.verification_status === "SUCCESS";
  } catch (e) {
    if (e instanceof PayPalError && (e.status === 400 || e.status === 422)) return false; // malformed signature headers
    throw e;
  }
}
